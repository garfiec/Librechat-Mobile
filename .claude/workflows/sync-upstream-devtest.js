export const meta = {
  name: 'sync-upstream-devtest',
  description: 'Run the sync test plan on an emulator in small batches with fresh agents, replay recorded steps after fixes, and stop after two fix rounds',
  phases: [
    { title: 'Prepare', detail: 'test servers up, brief for the testers, base check on the device' },
    { title: 'Test', detail: 'a few rows per agent; rows an agent did not reach go to a fresh one' },
    { title: 'Judge', detail: 'app bug, test problem or known limit, from the evidence' },
    { title: 'Fix', detail: 'fix the app bugs, gates, new APK, replay only what failed (two rounds at most)' },
  ],
}

// Invoked by the sync-upstream skill after sync-upstream-implement, with the device lease already
// held by the coordinator. Turn cost grows with an agent's history, so testers get few rows, stop at
// a tool-call budget, and hand the rest to a fresh agent. Re-tests replay recorded steps.
//
// args = {
//   rows:       the testPlan rows for android (platform android or both)
//   runDir:     absolute path for evidence, recorded steps and results
//   serials:    leased emulator serials; one tester at a time per serial
//   avds:       their AVD names, same order
//   branchName, findingsDir
//   rig:        how to reach the test servers and accounts (paths and URLs, never key values)
//   apk:        absolute path of the debug APK to test
//   rowsPerAgent (default 4), callBudget (default 100), maxFixRounds (default 2)
// }

const A = typeof args === 'string' ? JSON.parse(args) : (args || {})
for (const k of ['rows', 'runDir', 'serials', 'branchName', 'rig', 'apk']) {
  if (!A[k]) throw new Error(`sync-upstream-devtest: args.${k} is required`)
}
const parse = (v) => (typeof v === 'string' ? JSON.parse(v) : v)
const ROWS = parse(A.rows)
const SERIALS = parse(A.serials)
const AVDS = parse(A.avds) || []
const PER_AGENT = A.rowsPerAgent || 4
const CALLS = A.callBudget || 100
const MAX_FIX_ROUNDS = Math.min(A.maxFixRounds ?? 2, 2)
const MAX_TRIES = 2
if (!ROWS.length || !SERIALS.length) throw new Error('sync-upstream-devtest: rows and serials must not be empty')

async function must(prompt, opts) {
  const r = await agent(prompt, opts)
  if (!r) throw new Error(`${opts.label} returned nothing (usually a usage limit). Resume this run with resumeFromRunId.`)
  return r
}

const CONTEXT = `CONTEXT: Switchboard is a native mobile client for LibreChat. This run tests branch ${A.branchName}, which brings in upstream
LibreChat changes, on an Android emulator. Repo root is the current directory.
Test servers and accounts: ${A.rig}
Never print, echo or log API key values. Evidence and results go under ${A.runDir}.`

const DEVICE = `DEVICE RULES
- The coordinator holds the device lease (device-lease skill): use only the serial you are given, always with -s. Heartbeat it before
  each row: python3 ~/.claude/skills/device-lease/scripts/devlease.py heartbeat --avd <AVD>. If the answer says the lease is gone, stop.
- Drive the app with ~/.claude/skills/fix-tickets/scripts/fxdev.py (run it with --help first). Put a whole row into one or two "do"
  calls instead of one call per tap, and read the screen dump it prints. Take a screenshot only as evidence for a row,
  or when the dump can't show what you check (colour, clipping, overlap).
- Screenshots: --out ${A.runDir}/shots --prefix <row id>-.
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

Prepare the run on ${SERIALS.map((s, i) => `${s} (${AVDS[i] || 'AVD unknown'})`).join(', ')}. Don't test any row.
1. Bring up the servers these rows need and check each answers: ${JSON.stringify([...new Set(ROWS.map((r) => r.server))])}. Set up what the rows' "needs" name.
   Put the commands into ${A.runDir}/rig/up.sh and a health check into ${A.runDir}/rig/check.sh (no key values in either).
2. fxdev.py prep with ${A.apk} on each serial, signed in to the target server.
3. Write ${A.runDir}/brief.md, at most 60 lines: server URLs and versions, test accounts, the model to use, how to switch server or
   account, where the screens of these areas are, and anything surprising you hit.
Rows: ${JSON.stringify(ROWS.map((r) => ({ id: r.id, area: r.area, server: r.server, needs: r.needs })))}
Report what isn't available, by row id.`, { label: 'prepare', phase: 'Prepare' })

const test = (rows, serial, label, apk, replay) => must(`${CONTEXT}

${DEVICE}

You are a tester on ${serial} (${AVDS[SERIALS.indexOf(serial)] || 'AVD unknown'}) with ${apk}. Read ${A.runDir}/brief.md and run ${A.runDir}/rig/check.sh first. If
that APK isn't the one installed, install it with fxdev.py prep and no --clear.
ROWS: ${JSON.stringify(rows)}
${replay ? `These rows failed before and the app was changed since. Replay ${A.runDir}/steps/<row id>.steps with do --file where it exists, then
check the outcome; improvise only where a step no longer fits. Don't use --record: it appends to the file.`
  : `Record each row's steps with do --record ${A.runDir}/steps/<row id>.steps; delete an old file of that name first, because --record appends.`}
For each row do what it says and compare with what it expects. "pass" needs evidence that shows the outcome; "fail" needs what
you saw instead. "not-run" is for a row you couldn't set up, with the reason. Don't debug the app, read its source, change
code or test things no row asks for: one line in saw is enough for something odd.
Your budget is about ${CALLS} tool calls. When it is nearly used up, stop and leave the remaining rows out of the results: a
fresh tester takes them.`, { label, phase: 'Test', schema: RESULT })

async function runRows(rows, tag, apk, replay) {
  const out = new Map()
  const tries = new Map()
  const queue = [...rows].sort((a, b) => `${a.server}${a.area}`.localeCompare(`${b.server}${b.area}`))
  let n = 0
  let lost = false
  await Promise.all(SERIALS.map(async (serial) => {
    while (queue.length && !lost) {
      const batch = queue.splice(0, PER_AGENT)
      batch.forEach((r) => tries.set(r.id, (tries.get(r.id) || 0) + 1))
      const r = await test(batch, serial, `${tag}:${++n}`, apk, replay)
      if (r.leaseLost) lost = true
      for (const row of batch) {
        const got = r.results.find((x) => x.id === row.id)
        if (got) out.set(row.id, { ...got, row })
        else if (tries.get(row.id) < MAX_TRIES && !lost) queue.push(row)
        else out.set(row.id, { id: row.id, result: 'not-run', saw: lost ? 'the device lease was lost' : `no result after ${MAX_TRIES} testers`, evidence: [], row })
      }
    }
  }))
  for (const row of queue) out.set(row.id, { id: row.id, result: 'not-run', saw: 'the device lease was lost', evidence: [], row })
  if (lost) log('the device lease was lost: the rest of the rows did not run')
  return { results: [...out.values()], lost }
}

phase('Test')
let apk = A.apk
const first = await runRows(ROWS, 'test', apk, false)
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
      rowFix: { type: 'string', description: 'test-problem only: what to do or set up differently' },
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

These rows failed on the device. For each, open the evidence and read the code and server behaviour involved, then decide: an
app-bug (say what is wrong and where), a test-problem (wrong expectation, setup or steps: say how to run the row
instead), or passes (the evidence does show the expected outcome). Change nothing.
${A.findingsDir ? `The upstream findings are in ${A.findingsDir}/.` : ''}
FAILED: ${JSON.stringify(failed.map(({ row, ...r }) => ({ ...r, do: row.do, expect: row.expect, finding: row.finding })))}`,
  { label: `judge:${round}`, phase: 'Judge', schema: VERDICTS })
  const verdict = (id) => j.verdicts.find((v) => v.id === id) || { verdict: 'app-bug', why: 'not judged' }
  for (const f of failed) if (verdict(f.id).verdict === 'passes') final.set(f.id, { ...f, result: 'pass', saw: `${f.saw} (judged: ${verdict(f.id).why})` })
  const bugs = failed.filter((f) => verdict(f.id).verdict === 'app-bug')
  const rerun = failed.filter((f) => verdict(f.id).verdict !== 'passes')
  if (!rerun.length) break

  if (bugs.length) {
    phase('Fix')
    const fx = await must(`${CONTEXT}

Fix these app bugs on branch ${A.branchName}, found by device testing. Read the root CLAUDE.md and each touched module's CLAUDE.md.
Fix each at its cause with the smallest change that closes it, on both platforms where the code is shared or mirrored, and add a
test to the class's existing test file where a unit test can show it. No comments that narrate the fix.
BUGS: ${JSON.stringify(bugs.map((b) => ({ id: b.id, finding: b.row.finding, do: b.row.do, expect: b.row.expect, saw: b.saw, diagnosis: verdict(b.id).why, evidence: b.evidence })))}
Then run detekt, scripts/check-native-test-names.py and the touched modules' tests, build :app:assembleFossDebug, copy the APK to
${A.runDir}/apk/round-${round}.apk, and commit (no attribution lines, never push).`,
    { label: `fix:${round}`, phase: 'Fix', schema: { type: 'object', properties: { apk: { type: 'string' }, notFixed: { type: 'array', items: { type: 'string' } }, summary: { type: 'string' } }, required: ['apk', 'notFixed', 'summary'] } })
    apk = fx.apk
    notFixed.push(...fx.notFixed)
  }
  phase('Test')
  const again = await runRows(rerun.map((f) => {
    const v = verdict(f.id)
    return v.verdict === 'test-problem' ? { ...f.row, correction: v.rowFix || v.why } : f.row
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
  results: [...final.values()].map(({ row, ...r }) => ({ ...r, finding: row.finding, expect: row.expect })),
}
