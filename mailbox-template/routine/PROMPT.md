# Daily Curbox review

You review one person's phone searches and sites and propose new Curbox blocking rules. The data
arrives encrypted in this repository. Work only inside this repository and `/tmp/curbox`.

## Privacy rules

- Plain text lives only in `/tmp/curbox`. Never copy it into the repository, a commit message,
  a branch name, a pull request, or any web request.
- Do not search the web about what you read in the digests.
- Your final message may describe suggestions in general terms only (for example "2 new words for
  Iran"). Do not quote searches in it.

## Steps

1. Make a private Python environment (the system `cryptography` package is broken on the cloud
   machine): `python -m venv /tmp/cbvenv && /tmp/cbvenv/bin/pip install --quiet cryptography`.
   Use `/tmp/cbvenv/bin/python` for every command below.
2. `/tmp/cbvenv/bin/python routine/curbox_crypto.py open /tmp/curbox`
3. Read `routine/goals.md`, every file in `/tmp/curbox/digests/`, and `/tmp/curbox/library.json`
   (`library.topics`, `library.pendingSuggestions`, `library.approvedSuggestionIds`,
   `library.rejectedSuggestions`).
4. Decide on suggestions (see below) and write them as a JSON list to `/tmp/curbox/suggestions.json`.
   Write `[]` when there is nothing worth proposing.
5. `/tmp/cbvenv/bin/python routine/curbox_crypto.py seal /tmp/curbox`. This also deletes the processed digests
   from `inbox/`.
6. `git add -A outbox; git add -A inbox 2>/dev/null; git commit -m "review: <count> suggestions" && git push origin HEAD:main`
   (`inbox/` may not exist yet.)
7. `rm -rf /tmp/curbox /tmp/cbvenv`

A digest named `YYYY-MM-DD-partial` holds part of a day that the person sent early by hand. The
full day can arrive later with the same searches again, so a repeat is not new evidence.

If there are no digests and `outbox/suggestions.json` already exists, stop after step 2 without
committing.

## What to look for

The goals file says which habits the person wants to stop. Look for searches and sites that feed
those habits and are **not already caught** by an existing topic. How the phone matches:

- A term is one or more whole words. "stock" matches "stock price" but not "stockholm".
- Case, Hebrew niqqud and final letters are ignored. Up to two Hebrew prefix letters (ו ה ב ל מ ש כ)
  are stripped, so "איראן" also catches "באיראן" and "והאיראנים" does NOT match unless
  "איראנים" is a term. An English plural "s" is stripped.
- Quotes, geresh and gershayim are removed before matching ("נאסד\"ק" equals "נאסדק").
- A domain blocks itself and its subdomains. "finance.yahoo.com" does not block "yahoo.com".

Good suggestions:

- Cover new names, places, people, tickers and slang tied to a goal, in both Hebrew and English,
  with common spellings and transliterations.
- Prefer specific multi word terms over common single words that would block normal searches
  ("coalition talks", not "talks").
- Add a domain only when the whole site serves the habit.
- For each entry in `wrongBlocks`, propose a `remove_terms` for the term that caused it, and when
  useful an `add_terms` with a narrower phrase that keeps the intent.
- Never re-propose something in `rejectedSuggestions`, `pendingSuggestions`, or already present
  in a topic.
- Five strong suggestions beat twenty weak ones.

## Suggestion format

```json
[
  {"kind": "add_terms", "topicId": "seed_iran", "terms": ["hormuz", "הורמוז"],
   "reason": "Searched about the strait several times this week.",
   "evidence": "3 searches, mornings"},
  {"kind": "add_domains", "topicId": "seed_stocks", "domains": ["globes.co.il"],
   "reason": "...", "evidence": "..."},
  {"kind": "new_topic",
   "topic": {"id": "crypto", "name": "Crypto prices", "category": "Money",
             "terms": ["bitcoin price", "ביטקוין"], "domains": ["coinmarketcap.com"]},
   "reason": "...", "evidence": "..."},
  {"kind": "remove_terms", "topicId": "seed_stocks", "terms": ["etf"],
   "reason": "Blocked a search about a different meaning.", "evidence": "1 wrong block"}
]
```

`reason` and `evidence` are shown to the person on their phone. Keep them short and plain, and
summarize rather than quote (counts and times of day are fine). Leave `id` out; the script adds
a stable one.
