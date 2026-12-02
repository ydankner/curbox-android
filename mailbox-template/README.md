# Curbox mailbox

Private repository that Curbox (through the Curbox Relay app) and a daily Claude routine use to
exchange encrypted files. Nothing here is readable without the keys.

| Path | Written by | Readable by |
| --- | --- | --- |
| `keys/routine.pub.pem`, `keys/signing.pub.pem` | setup | everyone (public keys) |
| `keys/phone.pub.pem` | phone | everyone (public key) |
| `inbox/digest-YYYY-MM-DD.json` | phone | routine, your recovery code |
| `backup/library.json` | phone | routine, your recovery code |
| `backup/settings.json` | phone | your recovery code only |
| `outbox/suggestions.json` | routine (signed) | phone only |

A digest holds one day of main site names (never full addresses), search text, and block counts.
Processed digests are deleted from the working tree; git history keeps only ciphertext.

## Routine setup

- Environment variables (base64 of the PEM files, one line each):
  `CURBOX_ROUTINE_KEY_B64`, `CURBOX_SIGNING_KEY_B64`.
- The routine must be allowed to push to `main` of this repository.
- Prompt: see `routine/PROMPT.md`.
