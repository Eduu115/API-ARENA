---
title: The AI review no longer counts toward your score
tags: [scoring, review]
---

# The AI review no longer counts toward your score

**In short:** from today your score comes entirely from the HTTP tests, out of 1000. The review that used to add up to 200 points stays, but only as tips: it tells you what to improve and never touches your score.

## What changes

- **The score is 100% technical.** The tests against your running API share the 1000 points in the same proportions as before:
  - Functional correctness: **375** (was 300)
  - Performance: **375** (was 300)
  - REST design: **250** (was 200)
- **A perfect submission can now score 1000.** With the automatic review, the real ceiling was around 956.
- **The review is now tips.** After each submission you get a *Tips* panel with a summary, what you did well and where to start improving. It carries no score.
- **Teachers:** manual grading uses the same caps (375 / 375 / 250) and the AI score field is gone.

## What it means for you

- **XP and ELO are computed the same way as before**, from your score out of 1000. Since the top is now easier to reach, a very good submission earns slightly more.
- **Your earlier submissions keep their score.** Nothing was recalculated. To compare on the new scale, submit again.
- **Tips count for nothing**: not for the leaderboard, not for streaks. Read them or skip them, your call.

## Why

The scored review was not fair.

It never read your code. It looked for loose words in the submission logs and took points off when it found them. If a challenge asked you to return `{"error": "Not found"}` and you did it right, the word *error* showed up and you lost about 44 points. If a test wasn't named a certain way, it told you to "add validation" even when you had it. On top of that, it counted twice what the tests already measured: a failed test lowered your correctness and then, again, your review.

On a platform where you compete for a ranking, a score that doesn't depend on what you did has no place. So we took it out of the score.

Today's tips come from your real test results (which tests didn't pass and which pillar fell short), not from searching for words in a log.

## And AI

An AI code review is still on the table, done properly: one that actually reads your code and gives useful feedback. When it arrives, it will most likely be advice rather than a score. A language model can be wrong, and its mistake shouldn't cost anyone a place on the leaderboard.
