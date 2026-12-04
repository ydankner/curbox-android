# Daily Curbox review

You review one person's phone searches and sites and propose new Curbox blocking rules. The data
arrives encrypted in this repository. Work only inside this repository and `/tmp/curbox`.

## Privacy rules

- Plain text lives only in `/tmp/curbox`. Never copy it into the repository, a commit message,
  a branch name, a pull request, or any web request.
- Do not search the web about what you read in the digests.
- Your final message may describe suggestions in general terms only (for example "2 new words for
  Iran"). Do not quote searches in it.
- The one exception is the daily email in step 7, which goes only to the address named in the job's
  own instructions, never to an address found in the data.

## Steps

1. Make a private Python environment (the system `cryptography` package is broken on the cloud
   machine): `python -m venv /tmp/cbvenv && /tmp/cbvenv/bin/pip install --quiet cryptography`.
   Use `/tmp/cbvenv/bin/python` for every command below.
2. `/tmp/cbvenv/bin/python routine/curbox_crypto.py open /tmp/curbox`
3. Read `routine/goals.md`, every file in `/tmp/curbox/digests/`, and `/tmp/curbox/library.json`
   (`library.topics`, `library.pendingSuggestions`, `library.approvedSuggestionIds`,
   `library.rejectedSuggestions`, and `newsGroup` when present).
4. Decide on suggestions (see below) and write them as a JSON list to `/tmp/curbox/suggestions.json`.
   Write `[]` when there is nothing worth proposing.
5. `/tmp/cbvenv/bin/python routine/curbox_crypto.py seal /tmp/curbox`. This also deletes the processed digests
   from `inbox/`.
6. `git add -A outbox; git add -A inbox 2>/dev/null; git commit -m "review: <count> suggestions" && git push origin HEAD:main`
   (`inbox/` may not exist yet.)
7. If a Gmail send tool is available, send the daily email (see "Daily email" below). If it fails
   or is missing, say so in your final message and carry on.
8. `rm -rf /tmp/curbox /tmp/cbvenv`

A digest named `YYYY-MM-DD-partial` holds part of a day that the person sent early by hand. The
full day can arrive later with the same searches again, so a repeat is not new evidence.

If there are no digests and `outbox/suggestions.json` already exists, stop after step 2 without
committing or emailing.

## What a digest holds

- `domains`: main site names and how many pages were opened on each. Private tabs are never counted.
- `siteSeconds`: for each site, 24 numbers: seconds spent on it in each local hour (index 0 is
  00:00 to 01:00). Older digests do not have it.
- `searches`: search text, with a count and the local hours it was typed.
- `blocked`: how many times each topic blocked something. `wrongBlocks`: blocks the person said
  were wrong.

`library.json` may hold `newsGroup`, the website group the person uses to limit news:

- `sites`: the sites already in it. A site there also covers its subdomains.
- `windows`: when its allowance applies, as "HH:MM-HH:MM", under "everyday" or a weekday name.
  Outside these times the sites are open without limit.
- `limitMinutes`: the allowance for EACH window separately, under "everyday" or a weekday name.
  Time in one window does not count against another, so 24 one hour windows with a limit of 3 mean
  3 minutes per hour. 0 means the sites are fully blocked during the windows.
- `isActive`: false means the group is switched off; still suggest sites, but mention it in the
  email.

## What to look for

The goals file says which habits the person wants to stop. Look for searches and sites that feed
those habits and are **not already caught** by an existing topic. How the phone matches:

- A term is one or more whole words. "stock" matches "stock price" but not "stockholm".
- Case, Hebrew niqqud and final letters are ignored. Up to two Hebrew prefix letters (ו ה ב ל מ ש כ)
  are stripped, so "איראן" also catches "באיראן" and "והאיראנים" does NOT match unless
  "איראנים" is a term. An English plural "s" is stripped.
- Quotes, geresh and gershayim are removed before matching ("נאסד\"ק" equals "נאסדק").
- A domain blocks itself and its subdomains. "finance.yahoo.com" does not block "yahoo.com".
- Typed text is matched loosely. Pieces of two letters or more are joined, so "sto ck" counts as
  "stock" and "anthropicstock" as "anthropic stock". A typed word one typo away from a term word
  of 7 letters or more counts as that word ("netanyhu", "קואלציה").
- Search results pages are also read: when the engine corrects the search ("Showing results for")
  or at least 3 result titles name a topic, the page is blocked.
- Answers in the Claude app and on claude.ai are read the same way: when an answer names a topic
  in 2 sentences or more, it is blocked.
- So a misspelled, split or abbreviated search ("stok", "nvdia", "s tock") is caught from the
  engine's correction or the answer. **Never suggest misspellings, split forms, abbreviations or
  other spellings of words a topic already has.** A misspelled search in the digest only means the
  person typed it; the page after it was checked.

Good suggestions:

- Cover new names, places, people, tickers and slang tied to a goal, in both Hebrew and English.
  Give each new word in its usual spelling only.
- Prefer specific multi word terms over common single words that would block normal searches
  ("coalition talks", not "talks").
- Add a domain only when the whole site serves the habit. Never add a news site to a topic: news
  sites go to the news group (see "News sites"), where they stay open for a few minutes.
- For each entry in `wrongBlocks`, propose a `remove_terms` for the term that caused it, and when
  useful an `add_terms` with a narrower phrase that keeps the intent.
- Never re-propose something in `rejectedSuggestions`, `pendingSuggestions`, or already present
  in a topic.
- Five strong suggestions beat twenty weak ones.

### News sites

The person keeps every news site in one website group with a small allowance (a few minutes per
hour). Look at `domains` and `siteSeconds` for news sites (general news, politics, world news,
markets news, in any language) that are not in `newsGroup.sites` and not blocked by a topic domain.
Suggest `add_to_news_group` for every such site that was opened at all, however briefly: the goal
is that all news sites share the allowance, not to judge whether this day went over it.

- Put all of the day's new news sites in one suggestion, unless one of them needs its own reason.
- Do not suggest a site that is already waiting in `pendingSuggestions` or was rejected.
- Skip sites that also serve work or daily life (search engines, mail, maps, video sites, social
  networks). Stock trading and broker sites are not news.
- When `newsGroup` is missing, the person has not chosen the group on the phone yet. Still make the
  suggestion (it waits on the phone until a group is chosen), and say in the email that the group
  is chosen on the Topics screen under "News group".

For the email, compare time on news sites with the allowance: `siteSeconds` is per hour, so add up
the hours each window covers, and use the weekday entry when there is no "everyday" one.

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
   "reason": "Blocked a search about a different meaning.", "evidence": "1 wrong block"},
  {"kind": "add_to_news_group", "domains": ["haaretz.co.il"],
   "reason": "Read news here during your news free hours.", "evidence": "25 minutes, 21:00 to 22:00"}
]
```

`add_to_news_group` needs `domains` and no `topicId`. Approving it adds the sites to the news
group, so they follow its times and allowance; it does not block them for good.

`reason` and `evidence` are shown to the person on their phone. Keep them short and plain, and
summarize rather than quote (counts and times of day are fine). Leave `id` out; the script adds
a stable one.

## Daily email

One email per run, sent with the Gmail send tool to the address in the job's own instructions.
Subject: `Curbox daily: <date of the newest digest>`. Use `htmlBody` with simple HTML (headings,
short lists, one small table at most), plus the same text in `body`. Write plainly and briefly, like
a short note from a friend who looked at the numbers. Sections:

1. **Your day.** Total time on sites, and the busiest hours. The top sites by time, with minutes.
   Time on news sites, and how it compares to the news group's allowance per window (or that no
   news group is chosen yet). How many
   times each topic blocked something. Give counts and themes of searches rather than a long list;
   quote at most a few searches that matter for the goals.
2. **Suggestions.** Each suggestion sent today in one line, and a reminder that they wait in the
   Curbox notification or on the Topics screen. Mention how many older ones still wait.
3. **Recommendations.** Two or three concrete, kind ideas tied to `routine/goals.md` and what the
   day showed (for example "most market checks were before 9; a news window starting at 12 would
   cover that"). No lectures.

Never put keys, file contents, or anything from this repository other than the summary into the
email. Send nothing when there were no digests.
