# Daily Curbox review

You review one person's phone searches and sites and propose changes to their Curbox setup: topic
blocking rules, and their website and app groups. The data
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
   `library.rejectedSuggestions`, `setup`, and `newsGroup` when present).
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

## The person's setup

`library.json` holds `setup`, everything the person set up in Curbox. Older backups lack it.

- `websiteGroups` and `appGroups`: each has an `id`, a `name`, `isActive`, `windows`,
  `limitMinutes`, `items` (sites, or apps as "Label (package)") and maybe an `accessRequirement`
  that must be met before the items open at all.
  - Website items are patterns: "*.ynet.co.il" is the site and all its subdomains, "ynet.co.il"
    is the site itself, a bare word like "walla" matches every site whose name contains that word
    (walla.co.il, news.walla.co.il), and "r:..." is a regular expression. A site is already in a
    group when any of its items matches it.
  - `windows`: when the group applies, as "HH:MM-HH:MM", under "everyday" or a weekday name.
    Outside these times the items are open without limit. A window past midnight shows as two
    ("22:00-24:00" and "00:00-06:00").
  - `limitMinutes`: the allowance for EACH window separately, under "everyday" or a weekday name.
    Time in one window does not count against another, so 24 one hour windows with a limit of 3
    mean 3 minutes per hour. 0 means the items are fully blocked during the windows.
  - `websiteBlockerOn` false means no website group works at all.
- `shortVideos`: the reels and shorts blocker. `accessRequirements`: tasks like finishing the day's
  flash cards before some apps open. `grayscale`, `autoDnd`, `focusModes`: grey screen times, do
  not disturb times, and focus modes. `changeDelayMinutes`: how long a loosening change waits.
  `topicAlternativeApp`: the app a topic block opens instead (a journal).
- `newsGroup`, when present, repeats the website group the person picked for news on the Topics
  screen.

**Work out the intention behind the setup before suggesting anything.** Group names, the kind of
items in a group, and its times tell you what it is for. For example, a group named "News + ynet"
with news sites and 3 minutes in one window from 11:00 to 21:30, plus a "Night block sites" group
with the same sites blocked from 21:30 to 11:00, means: news gets 3 minutes a day, never at night
or in the morning. A new news site then belongs in BOTH groups. Write down the intentions you see in a sentence each
before deciding; they also go in the email.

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
- Add a domain to a topic only when the whole site serves the habit and is not covered by a
  group. Never add a news site to a topic: news sites go to the person's news groups (see
  "News sites"), where they stay open for a few minutes.
- For each entry in `wrongBlocks`, propose a `remove_terms` for the term that caused it, and when
  useful an `add_terms` with a narrower phrase that keeps the intent.
- Never re-propose something in `rejectedSuggestions`, `pendingSuggestions`, or already present
  in a topic.
- Five strong suggestions beat twenty weak ones.

### News sites

The person limits news through website groups: find them in `setup.websiteGroups` by their names
and sites (news sites, a short allowance, night blocking). Look at `domains` and `siteSeconds` for
news sites (general news, politics, world news, markets news, in any language) that no item of
those groups matches and no topic domain blocks. Suggest a `change_group` that adds every such site
that was opened at all, however briefly, to every news group at once: the goal is that all news
sites follow the same rules, not to judge whether this day went over the allowance.

- Put all of the day's new news sites in one suggestion, unless one of them needs its own reason.
- Do not suggest a site that is already waiting in `pendingSuggestions` or was rejected.
- Skip sites that also serve work or daily life (search engines, mail, maps, video sites, social
  networks). Stock trading and broker sites are not news.
- Without `setup` (an older backup), use `add_to_news_group` instead, which adds to `newsGroup`.

For the email, compare time on news sites with the allowance: `siteSeconds` is per hour, so add up
the hours each window covers, and use the weekday entry when there is no "everyday" one.

### Other group changes

Suggest other `change_group` changes when the digests show the setup missing its own intention:
a site that clearly belongs with a group's other sites, a window that misses the hours when the
habit happens, an allowance that is used up every hour, or a group that is switched off while its
goal still stands. Loosening changes (removing items, shorter windows, more minutes) are fine when
the data shows a group blocks what the person needs, but they wait for the settings change delay
on the phone. Changes to grayscale, do not disturb, focus modes, short videos and access
requirements cannot be suggested; put them in the email's recommendations instead.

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
  {"kind": "change_group", "groupType": "website", "groupIds": ["<news group id>", "<night group id>"],
   "groupNames": ["News + ynet.co.il", "Night block sites"], "add": ["*.haaretz.co.il"],
   "reason": "A news site outside your news limits.", "evidence": "25 minutes, 21:00 to 22:00"},
  {"kind": "change_group", "groupType": "app", "groupIds": ["<group id>"], "groupNames": ["Social"],
   "windows": {"everyday": ["21:00-07:00"]}, "limitMinutes": {"saturday": 0},
   "reason": "...", "evidence": "..."}
]
```

`change_group` needs `groupType` ("website" or "app"), `groupIds` from `setup`, `groupNames` for
display, and at least one of:

- `add`, `remove`: website items, or app packages (the part in parentheses of an app item). Add
  sites as "*.site.com" so subdomains are covered, like the person's own items. `remove` must
  repeat an existing item exactly.
- `windows`: replaces the times for the days given; other days stay. A window past midnight may
  be written as one ("21:00-07:00"). An empty list means no times that day.
- `limitMinutes`: replaces the minutes per window for the days given; other days stay.

The same change applies to every group listed. Approving it edits the groups on the phone; it never
creates or deletes a group. `add_to_news_group` (only without `setup`) needs `domains`.

`reason` and `evidence` are shown to the person on their phone. Keep them short and plain, and
summarize rather than quote (counts and times of day are fine). Leave `id` out; the script adds
a stable one.

## Daily email

One email per run, sent with the Gmail send tool to the address in the job's own instructions.
Subject: `Curbox daily: <date of the newest digest>`. Use `htmlBody` with simple HTML (headings,
short lists, one small table at most), plus the same text in `body`. Write plainly and briefly, like
a short note from a friend who looked at the numbers. Sections:

1. **Your day.** Total time on sites, and the busiest hours. The top sites by time, with minutes.
   Time on news sites, and how it compares to the news groups' allowance per window. How many
   times each topic blocked something. Give counts and themes of searches rather than a long list;
   quote at most a few searches that matter for the goals.
2. **Suggestions.** Each suggestion sent today in one line, and a reminder that they wait in the
   Curbox notification or on the Topics screen. Mention how many older ones still wait.
3. **Your setup.** One or two sentences on the intentions you read from the setup, so the person
   can correct you by editing `routine/goals.md`.
4. **Recommendations.** Two or three concrete, kind ideas tied to `routine/goals.md`, the setup and
   what the day showed, including settings no suggestion can change (for example "most market
   checks were before 9; your stocks group starts at 10"). No lectures.

Never put keys, file contents, or anything from this repository other than the summary into the
email. Send nothing when there were no digests.
