export const meta = {
  name: 'sync-upstream-implement',
  description: 'Build every approved upstream-sync finding in small serial groups, prove each capability exists, translate, run gates, then >=2 independent review passes. Ends at local commits, never pushes.',
  phases: [
    { title: 'Implement', detail: 'serial implementers, one small group of findings each, shared working tree' },
    { title: 'Parity check', detail: 'read-only: is every capability of every finding really in the code? gaps go back to an implementer' },
    { title: 'Translate', detail: 'new strings into every language the app ships' },
    { title: 'Version bookkeeping', detail: 'checkout submodule then regen commit map (ordering as code)' },
    { title: 'Build gates', detail: 'assembleDebug, detekt and lint-job scripts, browser UI, iOS, check' },
    { title: 'Consistency asserts', detail: 'sha-prefix, HEAD==commit, map-has-pin, landedDate<=synced' },
    { title: 'Independent review', detail: '>=2 stateless passes, CONFIRMED vs PLAUSIBLE, iteration-capped' },
    { title: 'Test plan', detail: 'a few sessions that share setup, every capability accounted for' },
  ],
}

// Invoked by the sync-upstream skill once the divergence questions are answered. Runs in the SHARED
// working tree, so implement -> verify -> fix see the same branch: mutation is sequential, only
// read-only agents and per-language translators fan out.
//
// HARD RULE: no agent pushes or opens a pull request. The run ends at local commits.
//
// args = {
//   items:         [{id, title, area, kind, capabilities (count), missing (their ids)}]   findings to build, from waves.json
//   findingsDir:   absolute path holding <id>.json for each item
//   decisions:     [{id, decision}]   the user's answers on divergences
//   mode:          'sync' | 'audit'
//   targetMode:    'release' | 'rc' | 'partial'
//   targetCommit:  full SHA
//   baseVersion, anchorTag, targetTag (release/rc only), sha8 (partial only)
//   bumpVersion:   FALSE in audit mode (the pin does not move) and for later waves of one sync
//   createBranch:  FALSE when branchName already exists (a rerun for leftovers)
//   branchName, skillDir
//   waveBase:      commit this wave starts from; only when that isn't the merge base with origin/develop
//                  (a wave stacked on an unmerged one)
//   builtIds:      ids of items an earlier, stopped run of this wave already committed in full. Leave out any with a
//                  blocked capability: this run has to report it again. They aren't built again, but are still
//                  checked, reviewed and planned for
//   repoDir:       absolute path of the worktree to build in, when it isn't the current directory
//   gradleSlot:    absolute path of scripts/gradle-slot.sh, when the branch doesn't have it
//   locales:       values-* directory names to translate into; [] skips the phase
// }

const A = typeof args === 'string' ? JSON.parse(args) : (args || {})
for (const k of ['items', 'findingsDir', 'mode', 'targetMode', 'targetCommit', 'branchName', 'skillDir']) {
  if (!A[k]) throw new Error(`sync-upstream-implement: args.${k} is required`)
}
const parse = (v) => (typeof v === 'string' ? JSON.parse(v) : v)
const ITEMS = parse(A.items)
const DECISIONS = parse(A.decisions) || []
const LOCALES = parse(A.locales) || []
// Review, translation and test plan look at this wave's commits only: the whole sync is too big for one agent.
const WAVE = `${A.waveBase || '$(git merge-base origin/develop HEAD)'}..HEAD`
if (!ITEMS.length) throw new Error('sync-upstream-implement: args.items is empty')

const ROOT = A.repoDir || 'CWD'
// Every agent gets this: waves are built side by side, each in its own worktree, and share the machine's memory.
const SLOT = A.gradleSlot || 'scripts/gradle-slot.sh'
const PLACE = `${A.repoDir ? `WHERE YOU WORK: the repo root is ${A.repoDir}. It is NOT the current directory, and other agents are working in the other checkouts.
Start every Bash call with "cd ${A.repoDir} && ", give file tools absolute paths under it, and never edit or commit anywhere else.
` : ''}GRADLE: run every Gradle command, and any script that runs Gradle, through ${SLOT} (for example
${SLOT} ./gradlew :core:model:testDebugUnitTest). It waits for a free slot, which can take longer than a Bash call may run: start long ones in the
background with the output in a log file, and check on them. Never run ./gradlew --stop: other builds use the same daemons.`

async function must(prompt, opts) {
  const r = await agent(`${prompt}\n\n${PLACE}`, opts)
  if (!r) throw new Error(`${opts.label} returned nothing (usually a usage limit). Resume this run with resumeFromRunId.`)
  return r
}

// Agents start cold, and nothing in the name says that Switchboard is the client and LibreChat the server.
const CONTEXT = `CONTEXT: Switchboard is a third-party native mobile client for LibreChat.
"Upstream" always means the official LibreChat server repo (LibreChat-AI/LibreChat), vendored
read-only at ./upstream. Switchboard is the client, never the upstream.`

const MAX_BUILD_FIX_ROUNDS = 3
const MAX_REVIEW_ROUNDS = 4
const REVIEW_ROLES = ['reviewer', 'auditor']

const GATE = { type: 'string', enum: ['pass', 'fail', 'not-run'] }
const BUILD_SCHEMA = {
  type: 'object',
  properties: {
    assembleDebug: GATE, lint: GATE, web: GATE, ios: GATE, check: GATE,
    iosHow: { type: 'string', description: 'linked, type-checked only, or why it did not run' },
    errors: { type: 'string', description: 'failing output, empty if all pass' },
  },
  required: ['assembleDebug', 'lint', 'web', 'ios', 'check', 'iosHow'],
}

async function runBuildGates(round) {
  return must(
    `${CONTEXT}

Run the build gates for the Switchboard sync branch, IN ORDER, and report each. Do NOT use
--ignore-failures. Repo root is ${ROOT}. Don't fix anything. Run Gradle calls in the background with a log file and wait for them to end.
A call that was cut off or still waiting for a slot is not a failure: run it again.
1. assembleDebug: ./gradlew assembleDebug
2. lint: every step of the Lint job in .github/workflows/ci.yml (read it): the vendored-asset, F-Droid listing
   and Kotlin/Native test-name scripts as well as ./gradlew detekt :app:lint
3. web: ./gradlew -Plibrechat.web=true compileUiWasm
4. ios: on macOS, ./gradlew :shared:linkDebugFrameworkIosSimulatorArm64. Elsewhere, run
   ~/.local/share/switchboard/ioscheck.sh "$(git rev-parse HEAD)" if that script exists (it compiles iosMain against stubs; go by
   "BUILD SUCCESSFUL" in its output, not the exit code) and set iosHow to "type-checked only". With
   neither, ios is "not-run".
5. check: ./gradlew check
"not-run" is only for a gate this machine cannot run. Put the failing output into errors, cut to what matters.`,
    { label: `build-gates:${round}`, phase: 'Build gates', schema: BUILD_SCHEMA }
  )
}

function gatesGreen(b) {
  return ['assembleDebug', 'lint', 'web', 'check'].every((k) => b[k] === 'pass') && b.ios !== 'fail'
}

// Builds are what parallel waves queue for, so an implementer gets one. The full gates run at the end of the wave.
const BUILD_ONCE = `BUILD ONCE. Write all the code and tests first. Then go through every capability once more and check it is reachable in the UI, and
reread your diff for what a compiler would reject (imports, signatures, missing string resources, an expect without its actual). Then run ONE Gradle call with --continue that compiles the modules you touched and
runs only the test classes you touched (--tests). If it fails, fix everything it reports and run that same call again; do that too
if you change code after a green one. Three calls in total at most. Don't build in between, and don't run detekt, lint, whole test suites, the web or iOS build or an assemble:
they run at the end of the wave. Don't edit code while it runs.
If it still fails after the third call, commit what you have and say in the commit message what fails.`

phase('Implement')

// Small groups keep each agent's context short. Keep them serial: they share one working tree.
const MAX_GROUP_ITEMS = 6
const MAX_GROUP_CAPABILITIES = 15
const groups = []
for (const area of [...new Set(ITEMS.map((i) => i.area))]) {
  let cur = null
  for (const item of ITEMS.filter((i) => i.area === area)) {
    const size = Math.max(1, item.capabilities || 0)
    if (!cur || cur.items.length >= MAX_GROUP_ITEMS || cur.size + size > MAX_GROUP_CAPABILITIES) {
      cur = { area, items: [], size: 0 }
      groups.push(cur)
    }
    cur.items.push(item)
    cur.size += size
  }
}
groups.forEach((g, i) => { g.name = `${i + 1}-${g.area}` })
log(`${ITEMS.length} findings in ${groups.length} groups`)

const itemList = (items) => items.map((i) => {
  const d = DECISIONS.find((x) => x.id === i.id)
  return `- ${A.findingsDir}/${i.id}.json: ${i.title}${d ? `\n  The user decided: ${d.decision}` : ''}`
}).join('\n')

const RULES = `Read the root CLAUDE.md, ${A.skillDir}/reference/android-architecture.md, and each touched module's CLAUDE.md
before editing.

- Build ALL of each finding. Its capabilities list is the definition of done: every entry that is "missing" or
  "partial" gets built, on Android and iOS. Being large, optional, off by default or for some roles only is no reason to
  leave one out, and neither is "a follow-up can do it".
- A capability is only blocked when the server has no route for it or a platform makes it impossible. Then report it as
  blocked with the evidence; never quietly narrow it.
- The web client at the target commit is the reference for behaviour (git -C upstream show ${A.targetCommit}:<path>). Fit it to
  the app's own patterns and components; for a design choice the finding leaves open, take the closest match to the web.
- safeApiCall for all repository network calls; UDF: UI -> ViewModel -> Repository -> API/Room.
- Koin DI: viewModelOf(::X)/singleOf(::X)/factoryOf(::X) in feature/*/di and core/*/di; koinViewModel() in
  Composables; register new modules in the shared Koin module list.
- @Serializable data classes in core/model; Ktor client patterns in core/network; stateless UI in feature/<x>/ui.
- KMP: update commonMain AND iosMain (and androidMain when relevant). An expect needs an actual in every target,
  wasmJs included for the modules CLAUDE.md names.
- Apply each finding's gateForm exactly, and keep a row in VERSION_GATES.md for every gated code path (with the landing commit
  and landedDate for supportsFeature gates).
- Handle an edge case when a user on a supported server reaches it in normal use, or when it loses data, leaks a credential
  or strands the session.
- Comments: only a present-tense rule a plausible edit would break, one or two lines. No history and no "upstream changed X
  in #N" (that goes in the commit message). DISCOVERY.md gets endpoint facts.
- Tests: add cases to the class's existing test file; a new test file only for a new class. No commas or other
  characters Kotlin/Native rejects in commonTest names (scripts/check-native-test-names.py).
- Commit per logical group with conventional-commit subjects, no attribution lines.
HARD RULE: never git push and never gh pr create.`

const BUILT = {
  type: 'object',
  properties: {
    items: { type: 'array', items: {
      type: 'object',
      properties: {
        id: { type: 'string' },
        status: { type: 'string', enum: ['built', 'partial', 'blocked'] },
        blocked: { type: 'array', items: { type: 'string' }, description: 'capability id and evidence' },
        notes: { type: 'string' },
      },
      required: ['id', 'status', 'blocked'],
    } },
  },
  required: ['items'],
}

if (A.createBranch !== false) {
  await must(`Create the branch ${A.branchName} off the current HEAD (git checkout -b ${A.branchName}) and confirm it is checked out and the
tree is clean. If it already exists, check it out instead. Report the branch and HEAD.`, { label: 'branch', phase: 'Implement' })
}

const BUILT_IDS = new Set(parse(A.builtIds) || [])
const blocked = []
for (const g of groups) {
  const todo = g.items.filter((i) => !BUILT_IDS.has(i.id))
  if (!todo.length) continue
  const r = await must(`${CONTEXT}

You are the implementer for one group of findings in a Switchboard upstream ${A.mode}. Repo root is ${ROOT}, branch ${A.branchName}.
Earlier groups are already committed (git log); build on them.

${RULES}

FINDINGS (read each file in full):
${itemList(todo)}

${BUILD_ONCE}

Commit, and report each finding.`, { label: `implement:${g.name}`, phase: 'Implement', schema: BUILT })
  for (const i of r.items) blocked.push(...i.blocked.map((b) => ({ id: i.id, blocked: b })))
}

phase('Parity check')
const PARITY = {
  type: 'object',
  properties: {
    gaps: { type: 'array', items: {
      type: 'object',
      properties: { id: { type: 'string' }, capability: { type: 'string' }, missing: { type: 'string' } },
      required: ['id', 'capability', 'missing'],
    } },
  },
  required: ['gaps'],
}
const parityCheck = (gs, round) => parallel(gs.map((g) => () => must(`${CONTEXT}

You check whether upstream features were really built. You didn't build them and you edit nothing. Branch ${A.branchName}.
FINDINGS (read each file in full):
${itemList(g.items)}

For every finding, and for every entry in its capabilities, trace the code from what the user taps to the request and back:
the entry point is on a screen people reach, the action calls the endpoint with the right shape, the result and the
refusals are shown, and both platforms have it. A decoded field nobody reads, a button without an action, a dialog
nobody opens and a string nobody shows are gaps. So is a finding with no capabilities whose change isn't in the code.
Also compare with the web client at ${A.targetCommit}: a capability the list forgot is a gap too.
The implementers reported these as impossible; include one as a gap if you can show it isn't:
${JSON.stringify(blocked.filter((b) => g.items.some((i) => i.id === b.id)))}
Return only gaps, each with what exactly is missing.`,
{ label: `parity:${g.name}${round ? `:r${round}` : ''}`, phase: 'Parity check', schema: PARITY }).then((r) => ({ g, gaps: r.gaps }))))

let unbuilt = []
let open = groups
for (let round = 0; round < 3; round++) {
  const res = await parityCheck(open, round)
  if (res.some((r) => !r)) throw new Error('sync-upstream-implement: a parity check failed. Resume this run with resumeFromRunId.')
  const failing = res.filter((r) => r.gaps.length)
  unbuilt = failing.flatMap((r) => r.gaps)
  log(`parity check ${round + 1}: ${unbuilt.length} gaps in ${failing.length} groups`)
  if (!failing.length || round === 2) break
  for (const { g, gaps } of failing) {
    await must(`${CONTEXT}

A check found parts of these findings that were not built. Build them now, on branch ${A.branchName}. Repo root is ${ROOT}.
GAPS: ${JSON.stringify(gaps)}
FINDINGS (for context):
${itemList(g.items)}

${RULES}

${BUILD_ONCE}

Commit, and report each finding.`,
    { label: `complete:${g.name}:r${round + 1}`, phase: 'Parity check', schema: BUILT })
  }
  open = failing.map((r) => r.g)
}

if (LOCALES.length) {
  phase('Translate')
  const batches = []
  for (let i = 0; i < LOCALES.length; i += 4) batches.push(LOCALES.slice(i, i + 4))
  const done = await parallel(batches.map((b, i) => () => must(`${CONTEXT}

Translate the app's new and reworded English strings on branch ${A.branchName} into: ${b.join(', ')}. Repo root is ${ROOT}.
Find them with git diff "${WAVE}" over composeResources/values/, and with scripts/i18n-coverage.py --json for keys
missing from your languages. Read the existing translations in each file first and keep their terms, tone and form of
address; keep placeholders, escapes and plural categories intact. Edit only the strings files of your languages. Don't commit:
other agents are editing the other languages. Finish with scripts/i18n-coverage.py clean for your languages.`,
  { label: `translate:${i + 1}`, phase: 'Translate' })))
  if (done.some((r) => !r)) throw new Error('sync-upstream-implement: a translation agent failed. Resume this run with resumeFromRunId.')
  await must(`On branch ${A.branchName}, run scripts/i18n-coverage.py --summary, check git status shows only strings files, and commit them as
"chore(i18n): translate the new upstream strings" with no attribution lines. Never push.`, { label: 'translate:commit', phase: 'Translate' })
}

if (A.bumpVersion) {
  // Ordering-as-code: submodule checkout MUST precede commit-map regen (the map is
  // keyed off the new pin). Two sequential agents make the order structural.
  phase('Version bookkeeping')
  await must(
    `${CONTEXT}

Version bookkeeping for the Switchboard ${A.targetMode} sync (base ${A.baseVersion},
target commit ${A.targetCommit}). Repo root is ${ROOT}. Do these IN ORDER:
1. Set backendTargetVersion in version.properties to "${A.targetMode === 'partial' ? `${A.baseVersion}+dev.${A.sha8}` : A.targetTag ? A.targetTag.replace(/^v/, '') : A.baseVersion}".
2. Advance the submodule:  cd upstream && git checkout ${A.targetCommit}   (detached HEAD).
3. Rewrite UPSTREAM_VERSION (keep its comment block):
     tag=${A.targetMode === 'partial' ? A.anchorTag : (A.targetTag || A.anchorTag)}
     commit=${A.targetCommit}
     date=$(date +%Y-%m-%d)
4. Update README.md compatibility badge + note upper bound (badge link target too):
   release/rc -> the tag; partial -> "${A.anchorTag} +dev" phrasing. Leave the lower bound.
5. Append to DISCOVERY.md: newly-discovered endpoints, removed endpoints, revised response shapes.
6. Update VERSION_GATES.md: a row per gated code path. For supportsFeature gates the row MUST cite the
   landing commit + landedDate (from the approved item) and the rc/final version at which the date can be
   dropped for a plain version gate.
Commit these as a "chore(sync): advance backend target to ..." commit. Do NOT regenerate the commit map yet
(next step). Do NOT push.`,
    { label: 'bookkeeping', phase: 'Version bookkeeping' }
  )
  await must(
    `Regenerate the baked commit->version table AFTER the submodule checkout (it is keyed off the new pin):
  ./gradlew :core:common:generateBackendCommitMap
Then commit the regenerated core/common/src/commonMain/.../generated/BackendCommitMap.kt as
"chore(sync): regenerate BackendCommitMap at new pin". Verify it now contains the first 12 chars of
${A.targetCommit}. Do NOT push.`,
    { label: 'regen-commitmap', phase: 'Version bookkeeping' }
  )
} else {
  log('The pin does not move in this run: skipping version bookkeeping (version.properties / UPSTREAM_VERSION / submodule / commit map unchanged)')
}

phase('Build gates')
let build = await runBuildGates(0)

phase('Consistency asserts')
const checkConsistency = (round) => must(
  `${CONTEXT}

Run version-consistency checks for the Switchboard ${A.mode} and report each as a pass/fail boolean.
Repo root is ${ROOT}. ${A.bumpVersion
    ? `This was a version-advancing ${A.targetMode} sync — assert:
  - sha8Prefix:   ${A.targetMode === 'partial' ? `version.properties backendTargetVersion ends with "+dev.${A.sha8}" and ${A.sha8} is a prefix of UPSTREAM_VERSION commit=` : 'backendTargetVersion matches the tag form (no +dev)'}
  - headEqualsCommit:  (cd upstream && git rev-parse HEAD) equals UPSTREAM_VERSION commit= (== ${A.targetCommit})
  - mapHasPin:    BackendCommitMap.kt contains the first 12 chars of ${A.targetCommit} (same check release.yml runs)
  - readmeMatches: README badge/note upper bound matches ${A.targetMode === 'partial' ? `"${A.anchorTag} +dev"` : (A.targetTag || A.anchorTag)}
  - gatesDated:   every supportsFeature row in VERSION_GATES.md cites a landedDate <= the synced commit's UTC date`
    : A.mode === 'sync' ? `This is a later wave of a sync whose version bump is already on the branch. Assert:
  - pinAtTarget:  UPSTREAM_VERSION commit= and (cd upstream && git rev-parse HEAD) both equal ${A.targetCommit}
  - mapHasPin:    BackendCommitMap.kt contains the first 12 chars of ${A.targetCommit}
  - gatesDated:   every supportsFeature row in VERSION_GATES.md cites a landedDate <= the synced commit's UTC date`
    : `This was an AUDIT (pin must NOT have moved) — assert the pin is UNCHANGED:
  - pinUnchanged: UPSTREAM_VERSION commit= still equals ${A.targetCommit} AND (cd upstream && git rev-parse HEAD) equals it
  - versionUnchanged: version.properties backendTargetVersion is unchanged from before the audit
  - mapUnchanged: BackendCommitMap.kt was not regenerated (git diff shows no change to it)
  - gatesDated:   any NEW supportsFeature row added by an audit fix cites a landedDate <= the pin's UTC date`}
Return one boolean per named check plus a "failures" string describing any that failed.`,
  { label: `consistency:${round}`, phase: 'Consistency asserts', schema: {
    type: 'object',
    properties: {
      ok: { type: 'boolean' },
      failures: { type: 'string' },
    },
    required: ['ok'],
  } }
)

let consistency = await checkConsistency(0)
let buildRound = 0
while ((!gatesGreen(build) || !consistency.ok) && buildRound < MAX_BUILD_FIX_ROUNDS) {
  buildRound++
  await must(
    `Fix these failures on the sync branch, then stop (do not push). Repo root is ${ROOT}.
BUILD: ${JSON.stringify(build)}
CONSISTENCY: ${JSON.stringify(consistency)}
For an iOS failure with Android passing, audit the iosMain source sets of the affected modules
(missing actual for a commonMain expect is the usual cause). Commit the fixes.`,
    { label: `build-fix:${buildRound}`, phase: 'Build gates' }
  )
  build = await runBuildGates(buildRound)
  if (!consistency.ok) consistency = await checkConsistency(buildRound)
}

phase('Independent review')
// Agents are stateless, so each pass is independent. Only CONFIRMED issues force another round, and rounds are
// capped: reviewers can disagree with each other's fixes forever.
const REVIEW_SCHEMA = {
  type: 'object',
  properties: {
    clean: { type: 'boolean' },
    issues: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string' },
          verdict: { type: 'string', enum: ['CONFIRMED', 'PLAUSIBLE'] },
          category: { type: 'string' },
          description: { type: 'string' },
          file: { type: 'string' },
          suggestedFix: { type: 'string' },
        },
        required: ['verdict', 'description'],
      },
    },
  },
  required: ['clean', 'issues'],
}

const reviewPasses = []
let reviewRound = 0
let confirmedOpen = true
while (reviewRound < MAX_REVIEW_ROUNDS && (reviewRound < REVIEW_ROLES.length || confirmedOpen)) {
  const role = REVIEW_ROLES[reviewRound % REVIEW_ROLES.length]
  const r = await must(
    `${CONTEXT}

You are an INDEPENDENT ${role} for a Switchboard upstream ${A.mode}. You have NOT seen any prior
review pass — that independence is the point. Repo root is ${ROOT}; branch is ${A.branchName}.
Compare the findings below with this wave's changes: git log --stat "${WAVE}", then git diff "${WAVE}" -- <paths>, area by
area. Commits before that range were reviewed already.

Hunt for:
- Parts of the findings below that aren't built, or can't be reached in the UI. Judge only these: the sync's other
  findings belong to other waves, and a decision by the user overrides the finding.
${itemList(ITEMS)}
- Changes that belong to no finding.
- Backward-compat regressions on older-server paths (a bare final-version gate that should be rc1/supportsFeature).
- iOS-vs-Android SSE shape divergence; missing iosMain actuals for touched commonMain expects.
- Missing/incorrect version gates around new endpoints (wrong landedDate, wrong first-line).
- Koin DI wiring gaps; missing safeApiCall; DISCOVERY.md not updated for new endpoints.
- Over-building: state, jobs, flags or branches for cases no user on a supported server reaches; a new
  test file where the class's existing one would do; comments or CLAUDE.md text narrating history
  instead of stating a rule. The fix for these is deletion.
${A.mode !== 'audit' ? '' : '- AUDIT: any change that moved the pin / version (it must not have).'}

Classify each issue: CONFIRMED (you verified it is real and wrong) vs PLAUSIBLE (suspected, not proven).
A defect is CONFIRMED only if a user on a supported server reaches it in normal use, or it crashes, loses
data, leaks a credential or strands the session. One that needs unusual timing and that a retry, refresh
or reopen recovers is PLAUSIBLE at most, and so is a fix that would cost more code than the harm.
Do NOT fix anything. Return clean=true only if there are zero CONFIRMED issues.`,
    { label: `${role}:${reviewRound}`, phase: 'Independent review', schema: REVIEW_SCHEMA }
  )
  reviewPasses.push({ role, round: reviewRound, clean: r.clean, issues: r.issues || [] })
  const confirmed = (r.issues || []).filter((i) => i.verdict === 'CONFIRMED')
  confirmedOpen = confirmed.length > 0
  if (confirmedOpen) {
    log(`${role} pass ${reviewRound}: ${confirmed.length} CONFIRMED issue(s) → dispatching fix`)
    await must(
      `Fix these CONFIRMED review issues on branch ${A.branchName}, then stop (do not push). Repo root is ${ROOT}.
Fix each scenario with the smallest change that closes it, not its hypothetical neighbours; fix an
over-building issue by deleting code, never by removing a capability a finding lists. Add tests to the class's existing test file. No comment narrating
the fix. Commit the fixes with a clear subject. CONFIRMED ISSUES:\n${JSON.stringify(confirmed)}`,
      { label: `review-fix:${reviewRound}`, phase: 'Independent review' }
    )
    build = await runBuildGates(`r${reviewRound}`)
  }
  reviewRound++
}

const reviewClean = reviewPasses.length >= REVIEW_ROLES.length && !confirmedOpen

phase('Test plan')
// Setup and navigation are most of a device test's cost, so checks share them: one session, many checks.
const STR = { type: 'string' }
const list = (properties, required = Object.keys(properties)) => ({ type: 'array', items: { type: 'object', properties, required } })
const CHECK = { finding: STR, capability: STR, see: STR }
const PLAN_SCHEMA = {
  type: 'object',
  properties: {
    setup: list({ name: STR, what: STR }),
    sessions: list({
      title: STR, server: STR,
      kind: { type: 'string', enum: ['gallery', 'journey', 'failures', 'older-server', 'regression'] },
      setup: { type: 'array', items: STR },
      steps: list({ do: STR, checks: list(CHECK) }),
    }),
    unitOnly: list({ finding: STR, capability: STR, why: STR, test: STR }),
    iosOnly: list(CHECK),
  },
  required: ['setup', 'sessions', 'unitOnly', 'iosOnly'],
}
// Findings whose capabilities the plan doesn't all account for. One without a list needs one entry. "Hidden on an old server"
// says nothing about the feature itself, and what wasn't built can't be planned.
const notBuilt = [...blocked, ...unbuilt]
const unplanned = (plan) => {
  const seen = {}
  const entries = [...plan.sessions.filter((x) => x.kind !== 'older-server').flatMap((x) => x.steps.flatMap((t) => t.checks)), ...plan.unitOnly, ...plan.iosOnly]
  for (const e of entries) (seen[e.finding] = seen[e.finding] || new Set()).add(e.capability)
  return ITEMS.filter((i) => !notBuilt.some((b) => b.id === i.id)).flatMap((i) => {
    const got = seen[i.id] || new Set()
    const gone = (i.missing || []).filter((c) => !got.has(c))
    return gone.length || !got.size ? [`${i.id}${gone.length ? ` (${gone.join(', ')})` : ''}`] : []
  })
}
const writePlan = (label, gaps) => must(
  `${CONTEXT}

Write the on-device test plan for this Switchboard ${A.mode} on branch ${A.branchName}. Repo root is ${ROOT}.
Read these findings and this wave's diff (git diff "${WAVE}", area by area):
${itemList(ITEMS)}

Testing one change at a time repeats the same setup and navigation, so plan SESSIONS: one continuous run through the app on one server
that checks many changes on the way. Aim for 8 to 12 sessions of 8 to 20 checks for the whole wave, fewer for a small one.
- gallery: open prepared chats and screens that hold every new card, label, notice and saved error together, and look at them all.
- journey: new actions in the order a person does them (start, queue, leave, come back, stop, sign out).
- failures: one chat, flipping through the server failures one after another, with the message and the ways out of each.
- older-server: one pass per older version that matters. Gated features are HIDDEN there and nothing breaks.
- regression: what this wave could have broken nearby. It may be part of a journey.

- setup lists everything to prepare before the first session (accounts, seeded chats, agents, failures the server can be switched to),
  each with a short name. Sessions name what they use. Share it: one seeded chat holds many cards.
- Each step says what to do; its checks say exactly what must be visible then, one check per capability, so that one screen with
  ten changes has ten checks. A tester needs neither the diff nor the findings to judge them.
- Put independent steps so that a failed one doesn't block the next.
- Merge near-duplicates: the same action under several timings or errors is one step with the likeliest case, plus unitOnly for the rest.
- For a removal, check that the user still gets the OUTCOME ("the gauge shows when a chat opens"), not only that the old call is gone.
- finding is the finding's id and capability the exact id from its capabilities list ("-" when it has none; then one entry is
  enough). Every entry whose status isn't "exists" must be in the plan. An older-server check doesn't count for that: the feature
  itself still needs its check on the target. server is "target" or an older version.
- unitOnly is for a change nothing on screen shows, or a state that needs exact timing or a rare server failure AND that an existing
  unit test shows. Name that test in test ("none" only for a change nothing on screen shows).
  Never put there: losing or sending a user's data, sign-in and sign-out, accounts getting mixed up, or a new screen or action.
- iosOnly is for what only iOS shows. Nothing may be in none of the lists,
  except what wasn't built. Don't plan these: ${JSON.stringify(notBuilt)}${gaps ? `

An earlier plan left out these findings or capabilities: ${gaps.join('; ')}. Cover all of them, and return the whole plan again. The earlier plan:
${JSON.stringify(testPlan)}` : ''}`,
  { label, phase: 'Test plan', schema: PLAN_SCHEMA })

let testPlan = await writePlan('test-plan')
if (unplanned(testPlan).length) testPlan = await writePlan('test-plan:complete', unplanned(testPlan))
const notPlanned = unplanned(testPlan)
if (notPlanned.length) log(`test plan leaves out: ${notPlanned.join('; ')}`)
log(`test plan: ${testPlan.sessions.length} sessions, ${testPlan.sessions.flatMap((x) => x.steps.flatMap((t) => t.checks)).length} checks, ${testPlan.unitOnly.length} by unit test only`)

return {
  branchName: A.branchName,
  mode: A.mode,
  bumpVersion: !!A.bumpVersion,
  blocked,
  unbuilt,
  buildResults: build,
  buildGreen: gatesGreen(build),
  consistency,
  reviewPasses,
  reviewClean,
  unresolvedConfirmed: confirmedOpen,
  testPlan,
  notPlanned,
}
