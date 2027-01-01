export const meta = {
  name: 'sync-upstream-devtest',
  description: 'Run the sync test sessions on an emulator with fresh agents, fix all failures in one batch, replay their recorded steps, and stop after two fix rounds',
  phases: [
    { title: 'Prepare', detail: 'everything the sessions share: servers, seeded chats, switchable failures, brief' },
    { title: 'Test', detail: 'one session per agent; what it did not reach goes to a fresh one' },
    { title: 'Judge', detail: 'app bug, test problem or known limit, from the evidence' },
    { title: 'Fix', detail: 'fix the app bugs, gates, new APK, replay only what failed (two rounds at most)' },
  ],
}

// Invoked by the sync-upstream skill after sync-upstream-implement, with the device lease already
// held by the coordinator. Setup is prepared once for all sessions. Turn cost grows with an agent's history, so
// a tester gets one session, stops at a tool-call budget, and hands the rest to a fresh agent. Re-tests replay recorded steps.
//
// args = {
//   plan:       testPlan from sync-upstream-implement ({setup, sessions, ...}), or an array of them when WF2 ran twice
//   runDir:     absolute path for evidence, recorded steps and results
//   serials:    leased emulator serials; one tester at a time per serial. Testers switch the servers' settings, so
//               more than one needs a separate rig for each
//   avds:       their AVD names, same order
//   branchName, findingsDir
//   repoDir, gradleSlot   as for sync-upstream-implement
//   rig:        how to reach the test servers and accounts (paths and URLs, never key values), and the runDir of an
//               earlier wave whose rig/ and brief.md can be reused
//   apk:        absolute path of the debug APK to test
//   callBudget (default 100), maxFixRounds (default 2)
// }

const A = typeof args === 'string' ? JSON.parse(args) : (args || {})
for (const k of ['plan', 'runDir', 'serials', 'branchName', 'rig', 'apk']) {
  if (!A[k]) throw new Error(`sync-upstream-devtest: args.${k} is required`)
}
const parse = (v) => (typeof v === 'string' ? JSON.parse(v) : v)
const PLANS = [].concat(parse(A.plan))
const SETUP = PLANS.flatMap((p) => p.setup || [])
// Numbered here, so that ids are unique across plans and recordings keep their names when the run is resumed.
const SESSIONS = PLANS.flatMap((p) => p.sessions || []).map((s, i) => ({ ...s, id: `S${i + 1}`,
  steps: s.steps.map((t, j) => ({ ...t, checks: t.checks.map((c, k) => ({ ...c, id: `S${i + 1}-${j + 1}.${k + 1}` })) })) }))
const SERIALS = parse(A.serials)
const AVDS = parse(A.avds) || []
const CALLS = A.callBudget || 100
const MAX_FIX_ROUNDS = Math.min(A.maxFixRounds ?? 2, 2)
const MAX_TESTERS = 3
const ROWS = SESSIONS.flatMap((s) => s.steps.flatMap((t, i) => t.checks.map((c) => ({ ...c, do: t.do, session: s.id, step: i + 1 }))))
if (!ROWS.length || !SERIALS.length) throw new Error('sync-upstream-devtest: the plan has no checks, or serials is empty')

// Every agent gets this: waves are built side by side, each in its own worktree, and share the machine's memory.
const SLOT = A.gradleSlot || 'scripts/gradle-slot.sh'
const PLACE = `${A.repoDir ? `WHERE YOU WORK: the repo root is ${A.repoDir}. It is NOT the current directory, and other agents are working in the other checkouts.
Start every Bash call with "cd ${A.repoDir} && ", give file tools absolute paths under it, and never edit or commit anywhere else,
except for the files this run keeps under ${A.runDir}.
` : ''}GRADLE: run every Gradle command, and any script that runs Gradle, through ${SLOT} (for example
${SLOT} ./gradlew detekt). It waits for a free slot, which can take longer than a Bash call may run: start long ones in the
background with the output in a log file, and check on them. Never run ./gradlew --stop: other builds use the same daemons.`

async function must(prompt, opts) {
  const r = await agent(`${prompt}\n\n${PLACE}`, opts)
  if (!r) throw new Error(`${opts.label} returned nothing (usually a usage limit). Resume this run with resumeFromRunId.`)
  return r
}

const CONTEXT = `CONTEXT: Switchboard is a native mobile client for LibreChat. This run tests branch ${A.branchName}, which brings in upstream
LibreChat changes, on an Android emulator. Repo root is ${A.repoDir || 'the current directory'}.
Test servers and accounts: ${A.rig}
Never print, echo or log API key values. Evidence and results go under ${A.runDir}.`

const DEVICE = `DEVICE RULES
- The coordinator holds the device lease (device-lease skill): use only the serial you are given, always with -s. Heartbeat it before
  each step: python3 ~/.claude/skills/device-lease/scripts/devlease.py heartbeat --avd <AVD>. If the answer says the lease is gone, stop.
- Drive the app with ~/.claude/skills/fix-tickets/scripts/fxdev.py (run it with --help first). Put a whole step into one or two "do"
  calls instead of one call per tap, and read the screen dump it prints. Take a screenshot only as evidence (one can serve every
  check on that screen), or when the dump can't show what you check (colour, clipping, overlap).
- Screenshots: --out ${A.runDir}/shots --prefix <session id>-<step>-.
- Wait in short calls: a Bash call that waits has a timeout of at most 270000 ms; start longer jobs in the background and check on them.`

const RESULT = {
  type: 'object',
  properties: {
    results: { type: 'array', items: {
      type: 'object',
      properties: {
        id: { type: 'string' },
        result: { type: 'string', enum: ['pass', 'fail', 'not-run'] },
        saw: { type: 'string' },
        evidence: { type: 'array', items: { type: 'string' } },
      },
      required: ['id', 'result', 'saw', 'evidence'],
    } },
    leaseLost: { type: 'boolean' },
  },
  required: ['results', 'leaseLost'],
}

phase('Prepare')
await must(`${CONTEXT}

${DEVICE}

Prepare the run on ${SERIALS.map((s, i) => `${s} (${AVDS[i] || 'AVD unknown'})`).join(', ')}. Don't test anything.
Testers must not have to build any setup themselves, so make all of it now. Reuse what an earlier wave's rig has.
1. Bring up the servers and check each answers: ${JSON.stringify([...new Set(SESSIONS.map((s) => s.server))])}. Put the commands into ${A.runDir}/rig/up.sh and a
   health check into ${A.runDir}/rig/check.sh (no key values in either).
2. Create everything in SETUP. A failure, delay or server setting becomes one command that turns it on and one that turns everything
   off again; a seeded account or chat becomes one command that creates it or puts it back as it was. Try each once.
3. fxdev.py prep with ${A.apk} on each serial, signed in to the target server.
4. Write ${A.runDir}/brief.md, at most 60 lines: server URLs and versions, test accounts, the model to use, how to switch server or
   account, for each SETUP name where it is or its command, where the screens are, and anything surprising you hit.
SETUP: ${JSON.stringify(SETUP)}
SESSIONS: ${JSON.stringify(SESSIONS.map((s) => ({ id: s.id, title: s.title, server: s.server, setup: s.setup, steps: s.steps.map((t) => t.do) })))}
Report what isn't available, by session id.`, { label: 'prepare', phase: 'Prepare' })

const test = (session, serial, label, apk, replay, later) => must(`${CONTEXT}

${DEVICE}

You are a tester on ${serial} (${AVDS[SERIALS.indexOf(serial)] || 'AVD unknown'}) with ${apk}. Read ${A.runDir}/brief.md and run ${A.runDir}/rig/check.sh first. If
that APK isn't the one installed, install it with fxdev.py prep and no --clear.
SESSION: ${JSON.stringify(session)}
${later ? `An earlier tester did the steps and checks that aren't listed. Where a step needs the state they left, replay
${A.runDir}/steps/${session.id}-<step>.steps first, in order.
` : ''}${replay ? `These checks failed before and the app may have changed since. Replay ${A.runDir}/steps/${session.id}-<step>.steps with do --file where it exists, then
check the outcome; improvise only where a step no longer fits. A step with a correction was
recorded wrong: follow the correction instead. Earlier steps of the session aren't listed: if one is needed to get
there, replay its file first. Don't use --record: it appends to the file.`
  : `Record each step with do --record ${A.runDir}/steps/${session.id}-<step>.steps; delete an old file of that name first, because --record appends.`}
First get the app signed in to the session's server, and put back the setup it uses. Run the steps in order as one continuous run. Don't restart the app or sign in again between steps unless one says so. At each step, judge
every one of its checks separately against what it says must be visible, and give each its own result, also when they share a
screenshot. "pass" needs evidence that shows the outcome; "fail" needs what you saw instead. "not-run" is for a check you couldn't
set up, with the reason. After a failure, note it, get back to a state the next step can start from, and go on.
Don't debug the app, read its source, change code or test things no check asks for: one line in saw is enough for something odd.
Leave the servers as you found them.
Your budget is about ${CALLS} tool calls. When it is nearly used up, stop and leave the remaining checks out of the results: a
fresh tester takes them.`, { label, phase: 'Test', schema: RESULT })

// The session cut down to the given checks. Steps keep their number in the full session: recordings are named by it.
const only = (session, ids) => ({
  id: session.id, title: session.title, server: session.server, setup: session.setup,
  steps: session.steps.map((t, i) => ({ step: i + 1, do: t.do, checks: t.checks.filter((c) => ids.has(c.id)) }))
    .filter((t) => t.checks.length),
})

async function runSessions(rows, tag, apk, replay) {
  const out = new Map()
  const wanted = new Map(rows.map((r) => [r.id, r]))
  // The target server first: that's where the new features are, and each change of server costs a sign-in.
  const queue = SESSIONS.filter((s) => s.steps.some((t) => t.checks.some((c) => wanted.has(c.id))))
    .sort((a, b) => (a.server === 'target' ? '' : a.server).localeCompare(b.server === 'target' ? '' : b.server))
  let lost = false
  await Promise.all(SERIALS.map(async (serial) => {
    while (queue.length && !lost) {
      const session = queue.shift()
      const left = new Set(session.steps.flatMap((t) => t.checks.map((c) => c.id)).filter((id) => wanted.has(id)))
      for (let n = 1; left.size && n <= MAX_TESTERS && !lost; n++) {
        const part = only(session, left)
        for (const t of part.steps) t.correction = t.checks.map((c) => wanted.get(c.id).correction).filter(Boolean).join(' ') || undefined
        const r = await test(part, serial, `${tag}:${session.id}${n > 1 ? `:${n}` : ''}`, apk, replay, n > 1)
        if (r.leaseLost) lost = true
        const got = r.results.filter((x) => left.has(x.id))
        for (const x of got) { out.set(x.id, { ...x, row: wanted.get(x.id) }); left.delete(x.id) }
        if (!got.length) break
      }
    }
  }))
  for (const [id, row] of wanted) {
    if (!out.has(id)) out.set(id, { id, result: 'not-run', saw: lost ? 'the device lease was lost' : 'no tester reached it', evidence: [], row })
  }
  if (lost) log('the device lease was lost: the rest of the checks did not run')
  return { results: [...out.values()], lost }
}

phase('Test')
let apk = A.apk
const first = await runSessions(ROWS, 'test', apk, false)
const final = new Map(first.results.map((r) => [r.id, r]))
let lost = first.lost
const count = (k) => [...final.values()].filter((r) => r.result === k).length
log(`first pass: ${count('pass')} pass, ${count('fail')} fail, ${count('not-run')} not run`)

const VERDICTS = {
  type: 'object',
  properties: { verdicts: { type: 'array', items: {
    type: 'object',
    properties: {
      id: { type: 'string' },
      verdict: { type: 'string', enum: ['app-bug', 'test-problem', 'passes'] },
      why: { type: 'string' },
      checkFix: { type: 'string', description: 'test-problem only: what to do or set up differently' },
    },
    required: ['id', 'verdict', 'why'],
  } } },
  required: ['verdicts'],
}

const open = []
const notFixed = []
for (let round = 1; round <= MAX_FIX_ROUNDS && !lost; round++) {
  const failed = [...final.values()].filter((r) => r.result === 'fail')
  if (!failed.length) break
  phase('Judge')
  const j = await must(`${CONTEXT}

These checks failed on the device. For each, open the evidence and read the code and server behaviour involved, then decide: an
app-bug (say what is wrong and where), a test-problem (wrong expectation, setup or steps: say how to run the check
instead), or passes (the evidence does show the expected outcome). Change nothing.
${A.findingsDir ? `The upstream findings are in ${A.findingsDir}/.` : ''}
FAILED: ${JSON.stringify(failed.map(({ row, ...r }) => ({ ...r, session: row.session, step: row.step, do: row.do, expect: row.see, finding: row.finding })))}`,
  { label: `judge:${round}`, phase: 'Judge', schema: VERDICTS })
  const verdict = (id) => j.verdicts.find((v) => v.id === id) || { verdict: 'app-bug', why: 'not judged' }
  for (const f of failed) if (verdict(f.id).verdict === 'passes') final.set(f.id, { ...f, result: 'pass', saw: `${f.saw} (judged: ${verdict(f.id).why})` })
  const bugs = failed.filter((f) => verdict(f.id).verdict === 'app-bug')
  const rerun = failed.filter((f) => verdict(f.id).verdict !== 'passes')
  if (!rerun.length) break

  if (bugs.length) {
    phase('Fix')
    const fx = await must(`${CONTEXT}

Fix these app bugs on branch ${A.branchName}, found by device testing. Fix all of them in this one pass: several may share a cause. Read the root CLAUDE.md and each touched module's CLAUDE.md.
Fix each at its cause with the smallest change that closes it, on both platforms where the code is shared or mirrored, and add a
test to the class's existing test file where a unit test can show it. No comments that narrate the fix.
BUGS: ${JSON.stringify(bugs.map((b) => ({ id: b.id, finding: b.row.finding, do: b.row.do, expect: b.row.see, saw: b.saw, diagnosis: verdict(b.id).why, evidence: b.evidence })))}
Then run detekt, scripts/check-native-test-names.py and the touched modules' tests, build :app:assembleFossDebug, copy the APK to
${A.runDir}/apk/round-${round}.apk, and commit (no attribution lines, never push).`,
    { label: `fix:${round}`, phase: 'Fix', schema: { type: 'object', properties: { apk: { type: 'string' }, notFixed: { type: 'array', items: { type: 'string' } }, summary: { type: 'string' } }, required: ['apk', 'notFixed', 'summary'] } })
    apk = fx.apk
    notFixed.push(...fx.notFixed)
  }
  phase('Test')
  const again = await runSessions(rerun.map((f) => {
    const v = verdict(f.id)
    return v.verdict === 'test-problem' ? { ...f.row, correction: v.checkFix || v.why } : f.row
  }), `retest${round}`, apk, true)
  lost = again.lost
  // A retest that didn't run leaves the failure standing.
  for (const r of again.results) if (r.result !== 'not-run') final.set(r.id, r)
  log(`round ${round}: ${again.results.filter((r) => r.result === 'pass').length} of ${rerun.length} now pass`)
}
for (const r of final.values()) if (r.result === 'fail') open.push(r.id)
if (open.length) log(`still failing, left to the coordinator: ${open.join(', ')}`)

return {
  apk,
  leaseLost: lost,
  counts: { pass: count('pass'), fail: count('fail'), notRun: count('not-run') },
  open,
  notFixed,
  results: [...final.values()].map(({ row, ...r }) => ({ ...r, session: row.session, step: row.step, finding: row.finding, capability: row.capability, expect: row.see })),
}
