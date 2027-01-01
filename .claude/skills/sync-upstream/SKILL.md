---
name: sync-upstream
description: >
  Sync the Switchboard client with a newer official LibreChat server version: a stable release, a
  release candidate, or a PARTIAL sync up to an untagged upstream commit (e.g. current dev HEAD). If
  the client is ALREADY at the target commit, runs an AUDIT of the last synced delta to catch
  anything that was missed. Accounts for every changed file, UI string and commit, builds everything
  upstream offers, and asks the user only where Switchboard and upstream truly diverge. Coordinates
  three dynamic workflows (discovery, implementation, device test).
allowed-tools: Bash, Read, Glob, Grep, Write, Edit, WebFetch, WebSearch, Workflow, AskUserQuestion, Skill, ListAgents, SendMessage
argument-hint: "[target] (stable tag | rc tag | branch dev/main | commit SHA; add 'audit' or '--full' to force/ widen an audit; defaults to the newest tag, else dev HEAD)"
---

# Sync Upstream

Bring the Switchboard app to a newer version of the official LibreChat server.

You are the coordinator: you run the deterministic steps with `Bash`, launch the workflows, and own
the seams. Apart from what is left after the last device-test round, you don't read or write app code yourself.

```
[you]  0. Prereqs, target, mode, coverage inventory     (Bash; stop on a broken baseline)
[WF1]  1. sync-upstream-discovery   every changed file, string and commit gets a disposition
[you]  2. DIVERGENCE QUESTIONS      only where Switchboard and upstream differ; often none
[you]  3. WAVES                     scripts/sync-waves.py cuts the build into waves of one PR each
       then for every wave, start to finish:
[WF2]     sync-upstream-implement   build all of it → parity check → translate → gates → review
[WF3]  4. sync-upstream-devtest     emulator, a few sessions that share setup, two fix rounds at most
[you]  5. Ledger, report, PR
```

## Two rules that decide everything else

**Build everything.** The app ports all of upstream that a signed-in user of the web client can see, use
or be affected by, whatever its size, flag or role. That is settled: never ask what to include, how far a
feature should go, whether to defer something, how to split the work, or whether to translate or
reconcile mirrors. The answer is always all of it. Out of scope is only what the `SCOPE` text in
`sync-upstream-discovery.js` names: server internals no client can observe, web page looks with
unchanged behaviour, and routes no web client screen uses. Those are listed in the report, not asked about.

**Ask only about divergence.** A question is allowed when building upstream's version would change or
remove something Switchboard does differently on purpose, or when a platform or project rule rules out
upstream's way and the alternatives differ in what the user gets. WF1 returns these as `divergences`,
already challenged. Everything else you decide yourself: take the closest match to the web client
that fits the app, and say so in the report. Two things aren't questions but do stop you: a broken baseline
(Phase 0) and each wave's push gate (Phase 5).

## Modes

| Mode | Trigger | Goal | Version bookkeeping |
|------|---------|------|---------------------|
| **sync** | target commit ≠ current pin | absorb the range | advances (version.properties, UPSTREAM_VERSION, submodule, commit map) |
| **audit** | target commit **==** pin, or `audit` in `$ARGUMENTS` | find what earlier syncs missed or half built | **none, the pin does not move** |

Audit's default range is the last synced delta (previous pin → current pin), from `UPSTREAM_VERSION`'s git
history. `--full` widens it to an older pin: the one the user names, else five pins back.

| Target | Looks like | `backendTargetVersion` | UPSTREAM_VERSION | Gating |
|------|-------------------|------------------------|------------------|-----------------|
| **release** | `v0.8.8` | `0.8.8` | `tag=v0.8.8`, `commit=<tag commit>` | `isCompatibleOrNewer(version, "0.8.8-rc1")` |
| **rc** | `v0.8.8-rc1` | `0.8.8-rc1` | `tag=v0.8.8-rc1`, `commit=<tag commit>` | `isCompatibleOrNewer(version, "0.8.8-rc1")` |
| **partial** | `dev`, `main`, or a SHA | `<base>+dev.<sha8>` | `tag=<last v-tag at/before commit>`, `commit=<target SHA>` | `supportsFeature(detected, "<next-rc-line>", landedDate)` |

The **diff base is always `commit=` from `UPSTREAM_VERSION`** (never `tag=`); `BackendVersion.parse()` handles
all three forms; a later sync from a partial baseline is normal.

---

## Phase 0: Prereqs, target, inventory

Use relative paths from the repo root.

1. **Submodule.** `git submodule status`. If `upstream/` is empty: `git submodule update --init`.
2. **Working tree.** If the checkout is dirty or another session uses it, work in a new worktree off
   `origin/develop` (and init the submodule there). Don't touch or ask about someone else's changes. The sync branch
   starts from `origin/develop` unless the user names another base.
3. **Baseline consistency** (a partial or rc baseline is fine):
   - `X.Y.Z+dev.<sha8>` → `<sha8>` is a prefix of `commit=`; `X.Y.Z-rcN` / `X.Y.Z` → equals `tag=` without `v`.
   - Always: submodule HEAD equals `commit=`.
   - A mismatch means the true baseline is unknown: show the values, stop, and let the user settle it.
4. **Resolve the target.** `git -C upstream fetch origin --tags && git -C upstream fetch origin dev main`.
   - Named (tag, branch, SHA) → that. Never swap it for another.
   - None → the newest `v*` tag after the pin, release candidates included; if there is none, `dev` HEAD as a
     partial sync. Say which you took and how far `dev` is ahead of it; don't ask.
   - Partial: `{base_version}` from `git -C upstream show {sha}:package.json`, `{anchor_tag}` from
     `git -C upstream describe --tags --abbrev=0 --match "v[0-9]*" {sha}` (`--match` is required: upstream also tags Helm charts).
   - `open-gaps.json` has entries with `plannedWave` → an earlier sync has waves left. Finish those first (Phase 3, from
     `$A/waves.json` and `$A/decisions.json`), whatever the target; if `$A` is gone, run an audit of that sync's range instead.
   - Target == pin → audit mode.
5. **Artifacts.** `A=.claude/sync-upstream/artifacts; mkdir -p $A`. Move a finished earlier run into `$A/archive-<its sha8>/`. If an
   unfinished run for the same target is there, resume it.
6. **Coverage inventory.**
   `scripts/sync-coverage.py plan --from {base_commit} --to {target_commit} --out $A/coverage > $A/plan.json`
   It lists every changed source file, every new or reworded English UI string and every commit, and cuts them into
   shards. A range of 1,200 files gives about 30 agents, 2,300 files about 70: tell the user the number.
7. **Mirrored constants.** `scripts/check-mirrors.py --from {base_commit} --to {target_commit} --diff > $A/mirrors.txt`
   Exit 1 is drift, exit 2 a broken setup to fix first. Every DRIFT and `??` row is reconciled, without asking: Phase 3
   turns them into findings. Rows whose Kotlin side is `scripts/web-assets.json` are vendored JavaScript: run
   **`/update-web-assets`** on the branch of the last wave to merge after WF2.
   Bundle what web added; a package with an advisory or without maintenance gets the registry's `advisory`, so the app asks its
   user before loading it. Move the shadcn source URLs whenever the pin moves, even if the rows are `ok`.
8. **Transport contract.** `packages/chat/src/core/` is upstream's typed `ChatTransport` with its reference SSE parser and
   stream reducer. Write `git -C upstream diff {base_commit}..{target_commit} -- packages/chat/src/core/` to
   `$A/contract-diff.patch` and set `contractState`: `absent` (in neither commit), `introduced` (only in the target),
   `changed` (non-empty patch) or `unchanged`. If `types.ts` vanished, find where it moved with `git log --diff-filter=R --stat`.

---

## Phase 1: Discovery (WF1)

```
Workflow({ scriptPath: "<abs>/.claude/workflows/sync-upstream-discovery.js", args: {
  mode, baseCommit, targetCommit, targetMode, baseVersion, anchorTag,
  skillDir: "<abs>/.claude/skills/sync-upstream",
  coverageDir: "<abs>/$A/coverage",
  shards,                  // plan.json's shards array
  reportPath: "<abs>/$A/discovery-report.md",
  contractState, contractDiffPath: "<abs>/$A/contract-diff.patch",
  openGaps,                // the entries of reference/open-gaps.json
  priorRaw,                // only when continuing an unfinished sweep, see below
} })
```

Use `scriptPath`: calling by `name` runs a cached copy. Save the return to `$A/discovery.json`.

**Then check it yourself:**
- `scripts/sync-coverage.py check --dir $A/coverage` exits 0. WF1 stops before converging when entries are
  left: launch it again with `shards` = the gap shards this prints and `priorRaw` = the output of
  `scripts/sync-coverage.py raw --dir $A/coverage`. Never go on with an incomplete inventory, and never fill in dispositions by hand to get past it.
- `scripts/sync-coverage.py report --dir $A/coverage --out $A/discovery-report.md` exits 0 (it also fails when a
  raw finding got lost on the way), and `missingFromReport` is empty.
- Read the "Not ported, and why" part of the report. A user-visible feature in there is a wrong exclusion: change it to `build`.
- For every headline in the release notes, name the finding that covers it.

---

## Phase 2: Divergence questions

If `divergences` is empty, say so in one line and go straight to Phase 3.

Otherwise send them with `AskUserQuestion`, up to four per call. Each question stands on its own, in plain words: what upstream
now does, what Switchboard does today and why, and what a user would notice under each option. Upstream's way is always one of
the options; put your recommendation first. Ask nothing else, and don't add "defer" as an option. An answer to
leave something out is the only way an in-scope item isn't built: record it in the ledger (Phase 5). Save all answers to
`$A/decisions.json` as `[{id, decision}]`: every wave's WF2 needs them, and later waves often run in another session.

Show the user a summary with the counts, the headline features, the divergences with their answers, and the exclusions with
their reasons. It's information, not an approval gate: carry on with Phase 3.

---

## Phase 3: Implementation (WF2)

Items are all findings with disposition `build` or `divergence` (with its decision), plus the mirror findings.

**Cut the waves once**, after the questions are answered:

```
scripts/sync-waves.py mirrors --from {base_commit} --to {target_commit} --mirrors $A/mirrors.txt --findings $A/coverage/findings
scripts/sync-waves.py plan --findings $A/coverage/findings --out $A [--together $A/together.json]
```

`mirrors` writes one finding per Kotlin file with a drifted copy. `plan` writes `$A/waves.json`: breaking findings and the version
bump first, then whole areas, about 15 implementer groups a wave (some 11 hours of building). When a feature runs through several
areas (a new integration with agent, settings and sharing parts), list its finding ids in `together.json` so it lands in one PR.

**Each wave is its own PR, and waves overlap.** A wave still gets its own translations, device test and ledger update, but the machine
must not sit idle while one is tested or waits for the user. Keep several waves building at once, each in its own worktree:

1. **First wave** of a sync: alone until WF2 ends, because it moves the pin. `git fetch origin develop`, check out `origin/develop`,
   `git submodule update upstream`, `bumpVersion` true (never in an audit; a run of one wave works the same way).
2. **As soon as its WF2 ends**, start three more, then one at a time up to six while memory allows, without waiting for its device test or PR. Prefer waves that share no area with
   another one being built; waves that are mostly the same area go one after another. For each, from the first wave's tip (or `origin/develop` once that is merged):
   ```
   git worktree add -b <branch>-wave-<n> <abs worktree> <tip>     # not under /tmp: that is RAM
   cp local.properties <abs worktree>/
   git -C <abs worktree> submodule update --init --reference "$(git rev-parse --path-format=absolute --git-common-dir)/modules/upstream" upstream
   ```
   Launch WF2 for each in the background with `repoDir`, `waveBase` = that tip, `createBranch: false`, `bumpVersion: false`, all `locales`.
   When one ends, start the next wave in its place. Run every later command for a wave (checks, ledger, APK build) in that wave's
   worktree, with `$A` as an absolute path: it exists only in the checkout where the sync started.
3. **Memory is the limit, not tokens.** All Gradle work goes through `scripts/gradle-slot.sh`, yours too, and an implementer
   builds once per group, so most waves write code while one or two build. Start another wave only with 12 GB available and swap not
   full (`free -g`), and start none while builds queue for more than about 15 minutes.
4. **Test a wave when its WF2 ends** (Phase 4). Two waves can be tested at once, each on its own emulator with its own copy of the rig.
5. **PRs merge one at a time**, in the order they get ready. After each merge, move the other branches once no workflow runs in them:
   `git rebase --onto origin/develop <its waveBase>`, then rerun the build gates; its `waveBase` is then the
   develop commit you rebased onto. Conflicts are mostly in strings files, `VERSION_GATES.md`
   and `DISCOVERY.md`: keep both sides. For `open-gaps.json` take develop's and run the ledger command again.

```
Workflow({ scriptPath: "<abs>/.claude/workflows/sync-upstream-implement.js", args: {
  items,                   // the wave's items from $A/waves.json, unchanged
  findingsDir, decisions,  // the contents of $A/decisions.json
  mode, targetMode, targetCommit, baseVersion, anchorTag, targetTag, sha8,
  bumpVersion, createBranch,
  branchName,              // chore/sync-upstream-{tag} | -dev-{sha8} | -audit-{sha8}, plus -wave-{n} when there are several
  skillDir,
  waveBase,                // the commit the wave starts from, unless that is the merge base with origin/develop
  builtIds,                // only when a stopped run is started again: ids it committed in full, none with a blocked capability (items stays the full list)
  repoDir, gradleSlot,     // the wave's worktree; the abs path of gradle-slot.sh if the branch lacks it
  locales,                 // the values-* directory names under core/ui/.../composeResources, without "values" itself
} })
```

**Then re-assert with Bash:**
- sync: `sha8` is a prefix of `commit=`; submodule HEAD == `commit=`; `BackendCommitMap.kt` contains the 12-char prefix of
  `commit=` (the check `release.yml` runs); README upper bound matches; each `supportsFeature` row's `landedDate` ≤ the synced
  commit's UTC date.
- audit: `commit=`, `backendTargetVersion`, submodule HEAD and `BackendCommitMap.kt` are unchanged.
- `unbuilt` is empty. If not, run WF2 again with just those items and `createBranch: false`. A finding is done when every capability in its file is built.
- `notPlanned` (finding ids, with the capability ids left out) is empty. If not, add them to a session, or to `unitOnly` with the test
  that shows them.
- `blocked`: check each claim against upstream before you accept it.
- `buildGreen` is false or `unresolvedConfirmed` is true → WF2 again, scoped to the failures.

---

## Phase 4: Device test (WF3)

Do this without being asked, before reporting the sync as done.

A wave is tested in **sessions, not change by change**: WF2's `testPlan` has about 8 to 12 continuous runs through the app (a gallery of prepared
chats, journeys, a run through the failures, one pass per older version), each checking many changes and sharing one setup. Every
capability is a check in one of them, or is listed in `unitOnly` with the unit test that shows it, or in `iosOnly`. Look over both
lists before you launch: move anything to a session that Android shows too, could lose or send a user's data, or touches signing in or out.

1. A test server at the target version, plus one at an older supported version. Reuse the rig of the wave before, and name its
   `devtest-<wave>` folder in `rig` so its scripts and seeds are reused too. No key values in `rig`.
2. Lease an emulator (`device-lease` skill). One per wave: testers switch the server's settings, so two
   waves tested at once each need their own copy of the rig (other ports and container names). Boot a second only with 11 GB available.
3. Build `:app:assembleFossDebug` and launch with the whole plan (both plans as an array when WF2 ran again for leftovers):

```
Workflow({ scriptPath: "<abs>/.claude/workflows/sync-upstream-devtest.js", args: {
  plan, runDir: "<abs>/$A/devtest-<wave>", serials, avds, branchName, findingsDir, repoDir, gradleSlot, rig, apk } })
```

A tester gets one session and about 100 tool calls, then a fresh one takes over; all failures are fixed in one batch and replayed from recorded
steps, **two rounds at most**. Don't raise these limits and don't launch a third round, by workflow or by hand: a device agent's cost
grows with its history, and what survives two rounds needs a diagnosis, not another pass. For each check left in `open`,
find the cause from its evidence, then fix it and check that one with fxdev.py yourself, or list it in the report.
Rerun checks that are `not-run` only when what stopped them is gone.

Release the lease. If WF3 committed fixes, rerun the build gates.

---

## Phase 5: Ledger, report, PR (every wave)

**Ledger.** `reference/open-gaps.json` is what makes a gap survive the next sync, which only diffs from the new pin. Update it on the
branch: remove what got built; add every in-scope finding that wasn't (a divergence answered "leave it out", with
`"decidedBy": "user"` and the date; `blocked`; `unbuilt`). Update `reference/upstream-backend-gaps.md` for features without a
backend. Nothing may be left out that is in neither the app nor one of these files.

The pin moves in wave 1, so later waves must be in the ledger from then on: run
`scripts/sync-waves.py ledger --waves $A/waves.json --done {n} --since {sha8}` ({sha8}: the first 8 characters of the **target** commit, not of the base) and commit the ledger on the wave's branch. It lists the
findings of the waves after n and drops the earlier ones 
(waves often land out of order: `--done` is the last wave with no gap before it, and `--also` names the others that are merged or in
this branch. Wave 6 landing right after wave 1 is `--done 1 --also 6`; `--done 6` would lose waves 2 to 5); add what wave n left unbuilt yourself, without `plannedWave`.

**Report**, terse:

```
## Upstream sync: {baseline} → {target}   [{mode}], wave {n} of {total}
Branch `{branchName}`, local only.
Coverage: {files} files, {strings} strings, {commits} commits, all accounted for
### New in the app        {one line per feature}
### Decided with you      {divergences and answers}
### Decided by me         {design choices worth knowing}
### Not ported, and why   {exclusions, blocked}
### Tested                {pass / fail / not run; what failed; by unit test only; iOS: `iosOnly` and what else was never run}
```

**The push gate.** A wave ends at local commits. Don't push and don't open a PR until the user says so: device tests on an
emulator don't cover iOS or a real phone. Then use `create-pr`. Say which wave it is and what the remaining ones hold, and that
until the last one is merged the app names the new version without having all of it.

If the user reports bugs, launch WF2 scoped to those fixes on the same branch.

---

## Reference files

`reference/`: `open-gaps.json` (carry-over ledger), `upstream-paths.md`, `upstream-backend-gaps.md` (features with no backend),
`android-architecture.md` (implementer patterns), and `api-mapping.md`, `model-mapping.md`, `ui-mapping.md` (hints, partly out
of date; the code is the authority). Root: `DISCOVERY.md`, `VERSION_GATES.md`, `scripts/mirrors.json`.

## Error recovery

| Situation | Recovery |
|-----------|----------|
| A workflow throws "returned nothing" | Usually the usage limit. `Workflow({ scriptPath, resumeFromRunId, args: <same args> })`; finished agents replay from cache |
| Coverage never completes | Launch WF1 again with the gap shards and `priorRaw` (Phase 1). Don't write dispositions yourself |
| Target already pinned | Audit mode, unless the ledger has `plannedWave` entries: then finish those waves |
| BackendCommitMap missing the pin | The regen step runs AFTER the submodule checkout; run it again |
| Session compacted mid-run | `$A` holds plan.json, discovery.json, decisions.json, findings, waves.json and results; the ledger and `git log origin/develop` show which waves are in; `resumeFromRunId` works within one session |
