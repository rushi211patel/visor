@AGENTS.md

# How a request is done

Say the level in one line when starting. Choose it by risk; if unsure, take the higher one.

| Level | Examples | Required |
|---|---|---|
| Small | text, a colour, spacing, docs | a focused check; for app changes, a quick look on the phone before commit |
| Normal | feature, bug fix, new screen | acceptance criteria, tests, phone test, final review |
| High risk | downloads, storage, database, private browsing, cookies, encryption, permissions, intents, web content, dependencies | everything in Normal, a short plan the owner approves first, an abuse and data-loss review, and an upgrade test over existing test data |

**When to run what.** While working, run only the affected tests. Run everything (the full checks and the phone test) once, when the work is done and before a commit or push, not after each step. Until then, report those checks as not run.

## Working rules

- Normal and High risk: write 2 to 6 observable acceptance criteria before coding.
- Look for an existing component or utility before creating one.
- Bugs: reproduce and find the root cause before editing. Where practical, first add a test that fails, then make it pass.
- Fix all the bugs a test run found in one go, then build once.
- Do not remove anything a person can use without asking.
- Ask only when different answers would lead to different results. Otherwise take the simplest option and say which.
- Suggest at most 2 improvements outside the request, and do not build them.
- Never weaken a test, suppress a warning or bypass a check to get a pass.
- Search `.claude/lessons.md` for matching entries before starting.

## Files to read

- `.claude/skills/verify-oriel/SKILL.md`: before testing anything, on the laptop or the phone.
- `.claude/rules/ui.md` and `.claude/rules/security.md`: they load by themselves when a matching file is opened. Read them before planning such a change.
- `.claude/lessons.md`: add an entry only after a real bug or a correction from the owner, once the cause is proven. Problem, cause, rule, and the test that covers it. At most 30; merge duplicates, drop outdated ones, no private data. Prefer a test or lint rule over a note.

## Final report

- **Changed:** 1 to 3 lines.
- **Verified:** each acceptance criterion with PASS, FAIL or BLOCKED and its evidence.
- **Checks:** tests, lint, visual review, phone, regressions. N/A where one does not apply.
- **Remaining:** real limits and unverified behaviour only.

Never report a check as passed if it was not run on the final code. A build or a launch is not a feature test.
