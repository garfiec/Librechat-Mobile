---
name: audit-parity
description: >
  Audit Switchboard against the pinned LibreChat server and a reference client (the upstream web
  client by default, or another client with --ref). By default sweeps the WHOLE codebase area by
  area in multi-agent (ultracode) workflows; --feature or --areas narrows it. Finds API contract
  bugs (status codes and error codes we mishandle, request/response fields, pagination, repeats),
  behaviour gaps against the reference (gates, honoured settings, parsing, recovery, Android vs
  iOS) and dead wiring (unreachable screens, unread prefs, stubs, failures shown as empty data).
  Finders loop until a round adds little, every finding is verified adversarially, and each
  missing feature is specified so it can be built. The lead then shows every ticket for one
  approval and files them as drafts on the Switchboard Roadmap board (a repo issue only when the
  user picks one). Use when asked "what's broken?",
  "where do we diverge from the web?", after a run of field reports, before a release, or for one
  feature that feels thin or flaky. Not for absorbing new upstream releases: that is
  /sync-upstream.
allowed-tools: Bash, Read, Glob, Grep, Write, Workflow, Artifact, Skill, AskUserQuestion
argument-hint: "[--feature <name>] [--areas a,b,...] [--ref web|<path to another client>] [--rounds N] [--plan]"
---

# Parity audit

**How this differs from `/sync-upstream`.** Sync reads the *change* between two upstream
versions and ports it. This skill reads what we already ship, at the current pin, whatever
version we're on, and finds what is wrong with it. Defects older than the last sync never reach
sync's diff; this is where they surface.

**`reference.md` is the method**: the three lenses, scope, known issues, evidence rules, what is
not a finding, severity and the ticket format. The workflow hands it to every agent. Read it
before Phase 0.

## Modes

| Invocation | Scope | Runs |
|---|---|---|
| `/audit-parity` | every area in the table below | 3 workflow batches, several hundred agents each |
| `/audit-parity --areas share,search` | those areas | one workflow, about 20–60 agents per area |
| `/audit-parity --feature <name>` | one feature, scoped by you | one workflow, about 20–60 agents |

The full sweep is the default and runs without a cost gate; invoking the skill is the opt-in.
Tell the user the batches and the estimate in one line, then launch. `--plan` stops after
Phase 0 so the user can review the areas first.

## Rules

- **Read-only on code.** The skill ends at filed tickets. No fixes, branches or PRs.
- **Upstream at the pin only**: `git -C upstream show "<pin>:<path>"`. The submodule checkout is
  often not the pin.
- **Findings go on the board, not the Issues page.** File each one as a draft item on the public
  [Switchboard Roadmap](https://github.com/users/garfiec/projects/2) (project #2). The Issues page
  is kept for outside reports and bugs users would hit and search for, so a repo issue is filed
  only when the user picks "issue" for that finding.
- **Security findings go to neither.** The board is public too. Flag them to the user and leave
  the channel to them (`SECURITY.md`).
- **One approval for all tickets.** Draft them all, show every title, body and field, and file
  nothing until the user has approved that text.
- **Audit the latest `develop`**, in the worktree Phase 0 creates. The main checkout is often behind.
- **Third-party `--ref` stays out of tickets.** If the reference is another client, tickets
  describe the bug from our code and the server alone. The upstream web client may be cited.
- No device testing unless the user asks. Tickets say "found by reading the code" where it matters.

## Run directory

`RUN=<parent of the main checkout>/.audit-parity/<yyyy-mm-dd>-<scope>` (the main checkout is the
first entry of `git worktree list`), where `<scope>` is `all`, `areas-<a>-<b>` or the feature slug.
Outside the repo, so worktree cleanup and a session
ending don't lose it. If the directory exists, add `-2`, `-3`… unless the user is resuming that
run's filing. Always pass it expanded.

```
areas.json  known.md  issues.json  board.json
areas/<id>/scope.md  areas/<id>/findings.json      written by the workflow's agents
areas/<id>/features.json                           what each missing feature needs to be built
result-1.json ...                                  each batch's workflow return, saved by you
report.md                                          written by the report agent (or the fallback)
findings.json  features.json                       assembled by scripts/assemble.py
drafts/<tid>.md ...  filed.json                    the tickets
```

## Areas

The default sweep. Seeds are starting points for the scoper; check they still exist (`ls`) and
add an area for any new `feature/*` module or `*Api.kt` the table doesn't cover.
`GitHubReleasesApi.kt` is deliberately out: it talks to GitHub for the in-app update check, not
to LibreChat.

Each area's findings default to a board **Workstream**: auth, account and session →
`Accounts & sign-in`; config, keys, traces and settings → `Foundations`; everything else →
`Chat`. A finding about the OS rather than the server (share sheet, notifications, background
work, platform APIs) goes to `OS integration` whatever its area.

| id | area | seeds |
|---|---|---|
| auth | login, register, OAuth/SSO, forgot password, email verification, terms | `AuthApi`, `feature/auth` |
| account | profile, avatar, 2FA, backup codes, delete account | `UserApi`, account settings |
| session | token refresh, logout, multi-account, session expiry | `core/network/client`, `core/data` auth storage |
| convos | conversation list, rename, delete, archive, tags, import/export, offline cache | `ConversationsApi`, `TagsApi`, `feature/conversations` |
| messages | message tree, branches, edit, regenerate, feedback, fork | `MessagesApi`, chat viewmodel |
| send | sending, streaming, resume, stop, queued turns, steering | `ChatApi`, `core/network/sse`, `QueuedTurnsApi` |
| render | markdown, code, math, citations, artifacts, tool-call and reasoning display | `feature/chat` components |
| models | endpoints, models, model specs, presets, favourites, parameters | `ConfigApi`, `PresetsApi`, `FavoritesApi` |
| agents | agent marketplace, agent editor, tools, actions, subagents | `AgentsApi`, `AgentToolsApi`, `SubagentsApi`, `feature/agents` |
| files | upload, attachments, file manager, images, code interpreter files | `FilesApi`, `FilesExtApi`, `feature/files` |
| share | shared links: create, view, manage | `ShareApi` |
| search | conversation and message search | `SearchApi` |
| prompts | prompt library, prompt groups, slash commands | `PromptsApi`, `feature/chat/prompts` |
| memories | memories list, edit, opt-out | `MemoriesApi` |
| projects | projects, project chats | `ProjectsApi` |
| mcp | MCP servers, OAuth, tools | `McpApi` |
| skills | skills | `SkillsApi`, `feature/skills` |
| schedules | scheduled prompts | `SchedulesApi`, `feature/schedules` |
| keys | user-provided keys, API keys, endpoint tokens | `KeysApi`, `ApiKeysApi`, `EndpointTokenApi` |
| speech | text to speech, speech to text, read aloud | `SpeechApi`, `feature/chat/audio` |
| config | startup config, interface flags, balance, banner, roles and permissions | `ConfigApi`, `BalanceApi`, `BannerApi`, `RolesApi`, `PermissionsApi` |
| traces | traces | `TracesApi` |
| settings | local settings and preferences: does every row do something? | `feature/settings`, `AppPreferences` |

## Phase 0: areas and known issues (you, with Bash)

1. **A worktree at the latest `develop`**, next to the other worktrees:
   `git fetch origin develop && git worktree add --detach $WT origin/develop`, then
   `rmdir $WT/upstream && ln -s <main checkout>/upstream $WT/upstream`. `$WT` is the workflow's
   `repo`, and every path below is read from it.
   `PIN=$(grep '^commit=' $WT/UPSTREAM_VERSION | cut -d= -f2)`; fetch upstream if
   `git -C $WT/upstream cat-file -e $PIN` fails.
2. **Areas.** Write `$RUN/areas.json` as `[{id, name, seeds}]`.
   - Full sweep: the table above, adjusted after the `ls` check.
   - `--areas`: those rows.
   - `--feature <name>`: one entry you write yourself. Grep the feature's nav keys, string
     resources and API paths so `seeds` names its screens, ViewModels and Api files. Split a feature
     that is really several (the artifact library and artifacts inside messages) into up to three
     areas, so each gets its own finders.
3. **Write `$RUN/known.md`**:
   - `gh issue list --repo garfiec/Librechat-Mobile --state all --limit 2000 --json number,title,state,stateReason > $RUN/issues.json`.
   - `gh project item-list 2 --owner garfiec --limit 2000 --format json > $RUN/board.json`.
   - List every board item as `[draft] title (Status)`, adding `— moved from #N` when its body
     starts `Migrated from #N`. Then list every issue as `#N [state] title`, writing
     `[moved to board]` as the state for any issue that a draft says it was moved from. Those
     issues were closed as not planned, but the work is still open: a finding that matches one
     is a duplicate of the draft, not a regression.
   - Under every draft that groups several findings or features (`…audit findings`, a feature slice),
     list each bullet of its body, or the next audit reports them all as new.
   - Unfiled bugs from memory:
     `grep -il unfiled <your memory directory>/*.md`, then copy each listed bug in one line with its memory file.
   - Entries in `.claude/skills/sync-upstream/reference/upstream-backend-gaps.md`.
   - Deliberate divergences from the `CLAUDE.md` files and memory (for example "branch parity:
     no auto-jump", "app-bar model selector removed").
4. **Batches.** The workflow runtime stops a run at 1000 agents, and the script splits its own cap
   (`agentCap`, default 950) evenly across the areas in that run. Eight areas per run gives each
   about 118 agents, enough for 3 rounds and 30+ verified findings. So:
   - full sweep: split the areas into batches of at most 8 (23 areas → 8, 8, 7);
   - `--areas` or `--feature`: one batch.
5. **Estimate and launch.** Per area: one scoper, 3 finders and a dedupe in round 1, then per
   later round a planner and up to 3 aimed finders, up to 3 rounds (5 when a run has three areas or
   fewer); about 0.75 verifiers per finding, 1–3 critics, one features agent, one triage. That is
   about 20–60 agents per area; a full sweep is roughly
   500–1200 agents and a very large token bill, several 5-hour usage windows. Tell the user the
   batches and estimate in one line, then launch. With `--plan`, show the areas and batches and
   stop.

## Phase 1: the workflow

Run the batches **one after another**. For each batch `n` of `N`, first write the args to
`$RUN/args-<n>.json`, then launch with that file's contents pasted unchanged:

```
Workflow({ scriptPath: "<WT>/.claude/workflows/audit-parity.js", args: {
  repo: "<abs WT>", run: "<abs RUN>", pin: "<PIN>", ref: "web" | "<abs path>",
  areas: <this batch's entries, parsed>, maxRounds: <--rounds, else leave out: 5 for up to three areas, 3 for more>,
  report: <n == N>,
  // last batch of a multi-batch sweep only, from result-1..N-1.json:
  priorIndex: [...all earlier index], priorRuns: [...all earlier runs],
  priorLeads: [...all earlier leads], priorRefuted: [...all earlier refuted],
  // optional: stopAt: <agents>, pause at the next round/critic/triage/report boundary once this
  // many agents have run (cached replays count); resume with a higher value
} })
```

Pass arrays as parsed values, not strings. The workflow logs `args fingerprint <hash>` first;
write it, the run ID and the tool result's Script file path to `$RUN/RESUME.md`.
Save each return to `$RUN/result-<n>.json` before anything else. A return with `halted` set has
no findings: resume it (below) until `halted` is null, overwriting `result-<n>.json`, before the
next batch or Phase 2.

Per area, as a pipeline (areas don't wait for each other):
- **Scope**: an agent writes `areas/<id>/scope.md`, mapping our files, the endpoints, the server
  handlers and middleware at the pin, the reference client's calls, hooks and components, and
  reference calls we make no equivalent of.
- **Find**: round 1 runs three finders over the whole area (contract, behaviour parity, dead
  wiring), with no cap on findings. From round 2 a planner reads `scope.md` and what earlier rounds
  traced, and gives each lens the flows nobody traced; a lens with nothing left gets no finder.
  Each round is told everything found so far, refuted findings included, so a refuted finding is
  not re-examined. A dedupe step keeps only new defects. Only the parity finder and the
  critic are asked for missing features; they go to a leads list instead of the verifiers. Only
  triage reads `known.md`.
- **Verify**: one refuter per 4 findings, neighbours by file (a high one gets its own), on our
  code; it also opens cited upstream lines and returns only the fields it corrects. A
  second, on the server or reference, runs only when the first doesn't confirm or the finding is
  high; findings with no upstream citation get a second check on our own code instead. A split
  goes to a judge.
- The area stops after a **complete round adds fewer than 3 surviving findings** (`dryBelow`), when
  the planner finds nothing left, at `maxRounds`, or when its agent share can't fund another
  round.
- **Critic**: checks what the rounds didn't trace, up to three times while it adds 3 or more
  surviving findings. Its findings are verified the same way.
- **Features**: specifies what the area lacks in `areas/<id>/features.json`: every user action,
  endpoints, gates, minimum version, what we can reuse, and which features belong in one PR.
- **Triage**: merges same-root findings, marks `duplicate_of` against `known.md` (open issue, board
  draft, or closed issue that regressed), and writes `areas/<id>/findings.json`.

On the last batch a **Report** agent decides cross-area merges, shared roots and the rank order,
and writes `report.md`.

### What the workflow returns, and how it fails

The return has `agentsUsed`, `sharePerArea`, `failedAreas`, `preMerge` totals, `postMerge`
totals (from the report agent, or null), `ranking` (`order`, `groups`, `shared_roots`), `index`
(one short entry per finding), `runs` (per area: rounds, agents, `exhausted`, `criticDry`,
`featuresSpecified`, `budgetStop`,
verdict counts, `triaged`), `leads`, `refuted` and `unmerged`.

**An agent that fails halts the run** (almost always the usage limit, which fails everything
after it): no new agent starts, agents already running finish and are cached, and the workflow
returns `{halted: "<reason>", fingerprint, agentsUsed, areas}` with no findings. A `stopAt` pause
returns the same shape.

**Resuming.** In the same session:
`Workflow({ scriptPath: "<the run's Script file>", resumeFromRunId: "<run ID>", args: <args-<n>.json, plus expectFingerprint: "<hash>"> })`.
Every agent whose prompt is unchanged replays from cache; only what never finished runs. The
prompts embed the args, so a resume whose args differ re-runs every agent whose prompt they reach
(`repo`, `run`, `pin` or `ref`: all of them): `expectFingerprint` makes that throw before any agent
starts. Wait for the limit to
reset before resuming; a resume into a spent limit halts on its first agent. If a resume with limit
to spare halts on the same label again, that agent fails for another reason: resume once more with
`haltOnFailure: false` added (not part of the fingerprint) so it degrades instead. Finders and the
critic keep a work log in `areas/<id>/log/`, so one cut off mid-run resumes from its log instead
of re-reading everything (`workLog: false` turns this off, only for runs launched before it
existed). The cache is per session: a new session has to start the batch over, and first deletes
`areas/*/log/`, or each finder takes the old session's log for its own cut-off attempt.

**Cost.** A finder costs about as much as eight checks, and checking took half of the last
two narrow runs. Every agent turn rereads the
whole context, so the prompts ask agents to batch tool calls. A 5-hour usage window runs roughly
150–200 agents. Launch each batch with `stopAt` about 150 above the agents already run and raise
it by about 150 on each resume, so the batch pauses at a round boundary instead of the limit
cutting finders mid-trace.

With `haltOnFailure: false`, or when the agent budget runs out, failures degrade instead, and
are logged:
- an agent that crashes or would exceed the budget returns nothing;
- a failed **scoper**: the area's finders map it from the seeds;
- a failed **dedupe**: every candidate goes through, so expect some duplicates;
- **verifiers** that didn't run: the finding is kept as `UNVERIFIED`, never counted as refuted;
- a failed **features** agent: the area's missing features come back in `leads` as titles only;
- a failed **triage**: the area's findings come back unmerged in `unmerged` and no
  `areas/<id>/findings.json` is written;
- a failed **report**: no `report.md` and `ranking` is null.

## Phase 2: assemble, check and report (you)

1. `python3 .claude/skills/audit-parity/scripts/assemble.py $RUN`. It merges the per-area files
   and any `unmerged` findings, applies the report's merge groups and order, numbers findings
   F1, F2 …, writes `findings.json`, and writes a fallback `report.md` if the report agent
   failed. It also collects the missing features into `features.json`. It prints the post-merge
   totals and flags a mismatch with the report's totals.
2. Name every gap: failed areas, areas not triaged, areas that hit the round cap, stopped on
   budget or ended with `criticDry` false, features not specified, and the `UNVERIFIED` count. Don't
   report full coverage when any exist.
3. Spot-check the top findings yourself: open the cited lines on both sides. Drop or correct
   anything wrong in `findings.json`, and say so.
4. Report: totals by kind, severity and area; the shared roots; the ranked non-duplicate
   findings (id, severity, kind, area, title); missing features by slice, one line each; the
   refuted count. For a full sweep, also publish `report.md` as an artifact (load `artifact-design`
   first) so the list is easy to scan.
5. Go on to Phase 3 with everything that isn't a duplicate, `#N (closed, regression)` entries included
   because their issue is closed: high and medium bugs, a shared root as
   one ticket; missing features, one `Kind: Feature` ticket per slice with its actions, endpoints,
   gates and minimum version; and the lows, one ticket per area titled
   `<Area>: N low-severity audit findings`, one bullet per finding. Features that came back as titles
   only need a look at the reference first.
6. If several findings share one root or would be fixed together, propose an **Epic** for them:
   an existing option on the board, or a new one, which the user must approve. A new epic also
   gets a `📌 <Epic> — overview` draft (goal, order, "start here") filed first.

## Phase 3: tickets (you)

1. Number the tickets `T01`, `T02`, … and write each as `$RUN/drafts/<tid>.md` in the format in
   `reference.md`, re-reading the cited
   code of each high and medium one. More than about ten can go to one agent.
2. Show them all at once: a table of titles and fields, and every full body, in the message when
   there are five or fewer and in one file sent to the user when there are more. Fields: Priority
   (from severity), Workstream (from the
   area, see Areas), Kind (`Bug`, or `Feature` for new capability), Platform (`Both`, `Android`
   or `iOS`), Epic if any, Status `Backlog`, Source `Audit`. Say **draft** as the destination,
   or recommend **issue** only for a bug users would hit and search for. In the same message, ask
   whether to file
   them and, when features are missing, whether to build those next. **Stop and wait.**
3. On approval, file each one as a draft:
   `python3 .claude/skills/audit-parity/scripts/file_draft.py --title "<title>" --body-file $RUN/drafts/<tid>.md --priority <P> --workstream "<W>" --kind <K> --platform <Pl> [--epic "<E>"]`.
   A new Epic option has to exist first:
   `gh project field-list 2 --owner garfiec`, then add it to the Epic field in the board's
   settings (ask the user) or with the `updateProjectV2Field` GraphQL mutation, passing every
   existing option back with the new one. Passing only the new one deletes the others and clears
   them from every item.
   As an issue, only when the user picked it:
   `gh issue create --repo garfiec/Librechat-Mobile --title "<[Bug]: or [Feature]:> <title>" --label <bug|enhancement> --label "priority: <p>" [--label well-scoped] --body-file $RUN/drafts/<tid>.md`,
   then put it on the board with its fields:
   `file_draft.py --issue-url <issue url> --priority <P> --workstream "<W>" --kind <K> --platform <Pl> [--epic "<E>"]`.
   Append `{tid, covers: [finding and feature ids], dest: "draft"|"issue", id, url}` to
   `$RUN/filed.json` and print the URL.
4. On edits, revise and show the changed tickets again. Leave out what the user skips.
   `filed.json` lets a later session resume.
5. List what was filed and skipped, and record skipped findings in memory as unfiled, so the next
   audit's `known.md` picks them up. Remove the worktree: `rm $WT/upstream`, then
   `git worktree remove --force $WT`.
