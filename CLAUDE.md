# uMessage: rules for Claude sessions

## Act as the CEO agent

The main session in every uMessage session acts as the `ceo` agent. At session start, read
`.claude/agents/ceo.md` and follow it. If a rule there conflicts with a rule below, this file wins.

## Work through subagents

Do the work in subagents, preferably several in parallel, in every uMessage session. The main session plans,
briefs the agents, reviews their changes, builds and tests. Give each agent its own files so two agents never
edit the same file. Gradle builds in one checkout run one at a time, so agents that share this checkout edit
code and leave building and testing to the main session, unless an agent is the only one running.

## Which model does what

Owner rule, 24 Nov 2026. It overrides every older model rule, including the mandatory Fable reviews in
`_private/TODO.md` and `_private/DECISIONS.md`.

- Planning and reviewing: Sonnet. Set `model: "sonnet"` on every Agent and Workflow call that plans or reviews.
- Writing code: the `/oc` skill (OpenCode). Claude agents, `coder` included, do not write code unless the owner
  says so or `/oc` is down and the owner agrees.
- Exception, tiny tasks: a change of a few lines in one file, one command, or one quick lookup is done by Claude
  itself (Sonnet), not `/oc`: a `/oc` run costs more Claude tokens than the change. Say so in one line. If the
  owner types `/oc` for a tiny task, still run it.
- Nothing goes to Opus or Fable unless the owner asks for it in chat for that task. A subagent with no model set
  inherits the session's model, so always set one, and do not use `fork` in an Opus or Fable session.
- `/oc` runs with full access, so every `/oc` prompt says: edit only the named files, follow
  `.claude/agents/coder.md`, no Gradle, no adb, no commit, no push. No secrets or private data in the prompt.
- `/oc` has no review stage of its own. The main session reads every diff, then sends it to `reviewer` (Sonnet).

## Fast lane and full lane

- Fast lane: a small change (a few lines in one or two files) that touches no database schema, migration, spam engine,
  permission or privacy path. Claude (Sonnet) edits it directly, runs `:app:compileFossDebugKotlin` and the related
  test classes only, and sends the diff to `reviewer`. No `/oc` run, no emulator agent, no full check.
- Full lane: everything else. `/oc`, `reviewer`, then the full check.
- The full check (test, lint, detekt, assemble) runs once per release and after a risky merge, not after each fix.
- Emulator agent: only for behaviour a unit test cannot show. The smoke test of the minified daily build runs at every ship.
- Store screenshots are retaken only when what they show changed.
- Ship stages are scripted: `_private/scripts/ship.py` (see `_private/kb/release-runbook.md`).

## "Ship" means release to Google Play

When the owner says "ship", do the whole release, not only a merge: finish and check the change, then bump the
version, write the changelogs, build the signed bundle, upload it to the Play closed-test (Alpha) track, merge
into `main` and push. The word is the owner's go for the Play upload and the push; do not ask again for those
two. Follow `_private/kb/release-runbook.md` and run the stages with `_private/scripts/ship.py`. Still never tag, touch the Play listing, or change the signing key
unless asked, and run the privacy scan before the push. Only the word "ship" counts: a request to commit, test
or merge is not a go for Play.

## Build

- `ANDROID_HOME=C:\Android\Sdk`, JDK 17.
- Checks: `:app:testFossDebugUnitTest`, `:app:lintFossDebug`, `detekt`, `:app:assembleFossDebug`.
- For the owner's phone build `:app:assembleFossDaily`: optimized like release, with the debug package name and key,
  so it installs over the debug app and keeps its data. Debug builds start several times slower.

## The owner's phone

When a personal phone is connected over adb:

- Never send SMS or MMS. Never delete, archive, block or restore conversations.
- Never change settings or the default SMS app. Never enter PINs or credentials.
- Never `pm clear`, uninstall, or clear logcat.
- Never record message contents, names or numbers anywhere.
- Allowed: `adb install -r` of the daily or debug APK, opening the app, navigating, screenshots, and logs filtered to
  the app's own debug tags.

On the emulator the app lock test PIN is `1234`.

Instrumented tests (`:app:connectedFossDebugAndroidTest`) uninstall the app when they finish, which wipes its data.
Run them only on the emulator, with `ANDROID_SERIAL=emulator-5554` set, never while the phone could be targeted.
Keep the emulator muted and never use the thread's Call button or `adb emu gsm call` in tests.

## OpenCode hints

Copy these lines into every `/oc` prompt for this project.

- Shell is Git Bash on Windows. `rg` is not installed: use `grep -rn` and `find`, not PowerShell cmdlets such as `Get-ChildItem` or `Select-String`.
- Edit only the named files. Follow `.claude/agents/coder.md`. No Gradle, no adb, no commit, no push.
- Tests: at most 15 per run, never more. Do not run them (no Gradle); the main session builds and tests.
- After check: pass `--after "set ANDROID_HOME=C:\Android\Sdk&& .\gradlew.bat :app:compileFossDebugKotlin"` (cmd.exe syntax; ANDROID_HOME is not set globally, and `.\` is needed because NoDefaultCurrentDirectoryInExePath=1) to oc.py for ONE run per checkout (Gradle builds run one at a time; parallel runs use separate worktrees or no `--after`). The runner runs it, not OpenCode. Compile only, no tests or lint. Stop Gradle daemons after the round.
- After each run, the main session reads the diff and sends it to `reviewer` (Sonnet).

## Git

Work on feature branches. Never push or merge to `main` unless the owner says so. `gh` needs
`--repo MyNameIsGlooboo/uMessage` (the `upstream` remote is FossifyOrg).
