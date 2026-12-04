#!/usr/bin/env python3
"""Opens what the phone sent and seals suggestions for it.

Curbox writes the same envelope format (app/src/main/java/neth/iecal/curbox/topics/exchange/
ExchangeCrypto.kt): AES-256-GCM content, the content key wrapped per recipient with RSA-OAEP
(SHA-256, MGF1 SHA-1) or AES-GCM, and the envelope purpose bound in as GCM associated data.

Keys come from environment variables holding base64 of the PEM file, so each fits on one line:
  CURBOX_ROUTINE_KEY_B64   RSA private key that opens digests and the library backup
  CURBOX_SIGNING_KEY_B64   EC P-256 private key that signs suggestions

Usage (run from the repository root):
  python routine/curbox_crypto.py open WORKDIR    decrypt inbox and backup into WORKDIR
  python routine/curbox_crypto.py seal WORKDIR    seal WORKDIR/suggestions.json into outbox/

Plain text only ever lives in WORKDIR, which must be outside the repository.
"""
import base64
import glob
import hashlib
import json
import os
import re
import sys
import time

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

OAEP = padding.OAEP(mgf=padding.MGF1(hashes.SHA1()), algorithm=hashes.SHA256(), label=None)
KINDS = {"new_topic", "add_terms", "add_domains", "remove_terms", "add_to_news_group", "change_group"}
WINDOW_KEYS = {"everyday", "sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"}
WINDOW = re.compile(r"^\d{1,2}:\d{2}-\d{1,2}:\d{2}$")


def validate_change_group(s: dict) -> None:
    if s.get("groupType") not in ("website", "app"):
        raise ValueError("change_group needs groupType website or app")
    if not s.get("groupIds"):
        raise ValueError("change_group needs groupIds")
    if not any(s.get(k) for k in ("add", "remove", "limitMinutes", "windows")):
        raise ValueError("change_group needs add, remove, limitMinutes or windows")
    for key, minutes in (s.get("limitMinutes") or {}).items():
        if key not in WINDOW_KEYS or not isinstance(minutes, int) or minutes < 0:
            raise ValueError(f"bad limitMinutes entry {key!r}: {minutes!r}")
    for key, windows in (s.get("windows") or {}).items():
        if key not in WINDOW_KEYS or not all(isinstance(w, str) and WINDOW.match(w) for w in windows):
            raise ValueError(f"bad windows entry {key!r}: {windows!r}")


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode()


def unb64(text: str) -> bytes:
    return base64.b64decode(text)


def private_key(env: str):
    value = os.environ.get(env)
    if not value:
        sys.exit(f"{env} is not set")
    return serialization.load_pem_private_key(base64.b64decode(value), password=None)


def open_envelope(text: str, rsa_key, purpose: str) -> bytes:
    env = json.loads(text)
    if env.get("v") != 1 or env.get("purpose") != purpose:
        raise ValueError(f"expected purpose {purpose}, got {env.get('purpose')}")
    wrapped = next(k for k in env["keys"] if k["kid"] == "routine" and k["alg"] == "RSA-OAEP-256")
    content_key = rsa_key.decrypt(unb64(wrapped["wk"]), OAEP)
    return AESGCM(content_key).decrypt(unb64(env["iv"]), unb64(env["ct"]), purpose.encode())


def seal_envelope(plain: bytes, purpose: str, phone_public_key) -> str:
    content_key = AESGCM.generate_key(bit_length=256)
    iv = os.urandom(12)
    ct = AESGCM(content_key).encrypt(iv, plain, purpose.encode())
    keys = [{"kid": "phone", "alg": "RSA-OAEP-256", "iv": "", "wk": b64(phone_public_key.encrypt(content_key, OAEP))}]
    return json.dumps({"v": 1, "purpose": purpose, "iv": b64(iv), "ct": b64(ct), "keys": keys}, separators=(",", ":"))


def sign(envelope: str, signing_key) -> str:
    sig = signing_key.sign(envelope.encode(), ec.ECDSA(hashes.SHA256()))
    return json.dumps({"envelope": envelope, "sig": b64(sig)}, ensure_ascii=False)


def cmd_open(workdir: str) -> None:
    key = private_key("CURBOX_ROUTINE_KEY_B64")
    os.makedirs(os.path.join(workdir, "digests"), exist_ok=True)
    processed = []
    for path in sorted(glob.glob("inbox/digest-*.json")):
        day = os.path.basename(path)[len("digest-"):-len(".json")]
        with open(path, encoding="utf-8") as f:
            plain = open_envelope(f.read(), key, f"digest:{day}")
        with open(os.path.join(workdir, "digests", f"{day}.json"), "wb") as f:
            f.write(plain)
        processed.append(path)
    if os.path.exists("backup/library.json"):
        with open("backup/library.json", encoding="utf-8") as f:
            plain = open_envelope(f.read(), key, "backup:library")
        with open(os.path.join(workdir, "library.json"), "wb") as f:
            f.write(plain)
    with open(os.path.join(workdir, "processed.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(processed))
    print(f"Opened {len(processed)} digests into {workdir}")


def validate(suggestions: list) -> list:
    clean = []
    for s in suggestions:
        kind = s.get("kind")
        if kind not in KINDS:
            raise ValueError(f"unknown kind {kind!r}")
        if kind == "new_topic":
            topic = s.get("topic") or {}
            if not topic.get("name") or not (topic.get("terms") or topic.get("domains")):
                raise ValueError("new_topic needs topic.name and terms or domains")
        elif kind == "change_group":
            validate_change_group(s)
        elif kind == "add_to_news_group":
            if not s.get("domains"):
                raise ValueError("add_to_news_group needs domains")
        elif not s.get("topicId"):
            raise ValueError(f"{kind} needs topicId")
        if not s.get("id"):
            digest = hashlib.sha256(json.dumps(s, sort_keys=True, ensure_ascii=False).encode()).hexdigest()
            s["id"] = "s_" + digest[:16]
        clean.append(s)
    return clean


def cmd_seal(workdir: str) -> None:
    signing_key = private_key("CURBOX_SIGNING_KEY_B64")
    with open("keys/phone.pub.pem", "rb") as f:
        phone_key = serialization.load_pem_public_key(f.read())
    with open(os.path.join(workdir, "suggestions.json"), encoding="utf-8") as f:
        suggestions = validate(json.load(f))
    payload = json.dumps({"issuedAtMs": int(time.time() * 1000), "suggestions": suggestions}, ensure_ascii=False)
    os.makedirs("outbox", exist_ok=True)
    with open("outbox/suggestions.json", "w", encoding="utf-8") as f:
        f.write(sign(seal_envelope(payload.encode(), "suggestions", phone_key), signing_key))
    processed_file = os.path.join(workdir, "processed.txt")
    if os.path.exists(processed_file):
        with open(processed_file, encoding="utf-8") as f:
            for path in filter(None, f.read().splitlines()):
                if os.path.exists(path):
                    os.remove(path)
    print(f"Sealed {len(suggestions)} suggestions into outbox/suggestions.json")


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("open", "seal"):
        sys.exit(__doc__)
    workdir = os.path.abspath(sys.argv[2])
    if workdir.startswith(os.path.abspath(".") + os.sep):
        sys.exit("WORKDIR must be outside the repository so plain text is never committed")
    {"open": cmd_open, "seal": cmd_seal}[sys.argv[1]](workdir)
