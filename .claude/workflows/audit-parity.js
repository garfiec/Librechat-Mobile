export const meta = {
  name: 'audit-parity',
  description: 'Audit Switchboard area by area against the pinned server and a reference client: scope each area, three-lens finders looped until dry, adversarial verify (a second lens on doubt), per-area critic, missing-feature specs and triage, then a cross-area ranking and report',
  whenToUse: 'Launched by the audit-parity skill after the lead has written areas.json and known.md into the run directory. Read-only on the repo; agents write only into the run directory.',
  phases: [
    { title: 'Scope', detail: 'one agent per area maps our files, the endpoints, the server handlers at the pin and the reference client' },
    { title: 'Find', detail: 'contract, behaviour-parity and dead-wiring finders per area; later rounds aimed at what earlier ones left untraced, until a round adds fewer than 3 survivors; missing features are left to the parity finder and the critic' },
    { title: 'Verify', detail: 'one refuter per 4 findings, neighbours by file (a high one gets its own), a second when it does not confirm or the finding is high; a split goes to a judge' },
    { title: 'Critic', detail: 'per area: what did the rounds not check? repeated while it adds 3+ survivors; its findings are verified the same way' },
    { title: 'Features', detail: 'per area: what each missing feature needs to be built, areas/<id>/features.json' },
    { title: 'Triage', detail: 'per area: merge, mark known issues, rank, write areas/<id>/findings.json' },
    { title: 'Report', detail: 'cross-area merge groups, shared roots and report.md (last batch only)' },
  ],
}

// args can arrive as a JSON string; accept both.
const A = typeof args === 'string' ? JSON.parse(args) : args
const parse = v => (typeof v === 'string' ? JSON.parse(v) : v)
const REPO = A.repo
const RUN = A.run
const PIN = A.pin
const REF = A.ref || 'web'
const AREAS = parse(A.areas) || []
// A narrow run can afford to go until it is dry; a sweep shares its agents between many areas.
const MAX_ROUNDS = A.maxRounds || (AREAS.length <= 3 ? 5 : 3)
const MAX_CRITICS = 3
const VERIFY_BATCH = 4
// A complete round with fewer surviving findings than this counts as dry.
const DRY_BELOW = A.dryBelow || 3
const CAP = A.agentCap || 950
const REPORT = A.report !== false
const PRIOR_INDEX = parse(A.priorIndex) || []
const PRIOR_RUNS = parse(A.priorRuns) || []
const PRIOR_LEADS = parse(A.priorLeads) || []
const PRIOR_REFUTED = parse(A.priorRefuted) || []
// Counts agents replayed from cache, so a resume with a higher stopAt pauses at the same total.
const STOP_AT = A.stopAt || Infinity
// Off only for runs launched before work logs existed: their cached finder prompts lack the log line.
const WORK_LOG = A.workLog !== false
const HALT_ON_FAILURE = A.haltOnFailure !== false
const METHOD = `${REPO}/.claude/skills/audit-parity/reference.md`
const WEB = REF === 'web'

if (!REPO || !RUN || !PIN) throw new Error('audit-parity: args.repo, args.run and args.pin are required')
if (!AREAS.length && !(REPORT && PRIOR_INDEX.length)) throw new Error('audit-parity: args.areas is empty and there is no priorIndex to report on')
for (const a of AREAS) if (!a.id || !a.name) throw new Error(`audit-parity: every area needs id and name, got ${JSON.stringify(a)}`)

// Prompts embed these args and the cache replays only byte-identical prompts: a resume must pass
// the launch fingerprint back as expectFingerprint, so differing args throw here.
function fnv(str) {
  let h = 2166136261 >>> 0
  for (let i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = Math.imul(h, 16777619) >>> 0 }
  return h.toString(16).padStart(8, '0')
}
// The round cap, agent cap and report flag steer which agents run and what later prompts hold.
// stopAt and haltOnFailure stay out: a resume changes them.
const FINGERPRINT = fnv(JSON.stringify([REPO, RUN, PIN, REF, AREAS, MAX_ROUNDS, DRY_BELOW, CAP, REPORT, PRIOR_INDEX, PRIOR_RUNS, PRIOR_LEADS, PRIOR_REFUTED, WORK_LOG]))
log(`args fingerprint ${FINGERPRINT}`)
if (A.expectFingerprint && A.expectFingerprint !== FINGERPRINT) {
  throw new Error(`audit-parity: args fingerprint ${FINGERPRINT} does not match expectFingerprint ${A.expectFingerprint}. These args would re-run the agents whose prompts they change, or change which agents run; pass the args saved in the run directory unchanged.`)
}

// Agent budget. The runtime refuses agents past its lifetime cap, so the script keeps its own
// count: each area gets an equal share and the cross-area report keeps a reserve.
const REPORT_RESERVE = REPORT ? 2 : 0
const SHARE = AREAS.length ? Math.floor((CAP - REPORT_RESERVE) / AREAS.length) : 0
const TAIL = 8 // a critic, its dedupe, features, triage, and verification of its findings
const SKIP = { skipped: true }
const HALTED = { halted: true }
const spent = {}
let used = 0

// The first failed agent (almost always the usage limit) stops new launches; every await in an
// area checks halt, so nothing degraded is returned.
let halt = null
function stop(reason, resume = 'resume with the same args') {
  if (!halt) { halt = reason; log(`HALT: ${reason}. No new agents start; ${resume}.`) }
}
function pauseHere(where) {
  if (!halt && used >= STOP_AT) stop(`paused before ${where}: ${used} agents run, stopAt ${STOP_AT}`, 'resume with the same args and a higher stopAt')
  return !!halt
}

async function call(areaId, prompt, opts) {
  if (halt) return HALTED
  const limit = areaId ? SHARE : CAP
  if ((areaId && (spent[areaId] || 0) >= limit) || used >= CAP) {
    log(`${opts.label}: skipped, agent budget spent`)
    return SKIP
  }
  used++
  if (areaId) spent[areaId] = (spent[areaId] || 0) + 1
  let r = null
  try {
    r = await agent(prompt, opts)
  } catch (e) {
    log(`${opts.label} threw: ${e && e.message ? e.message : e}`)
  }
  if (r == null && HALT_ON_FAILURE) stop(`${opts.label} failed (usage limit or API error)`)
  return r
}
const left = id => SHARE - (spent[id] || 0)
const got = r => r && r !== SKIP && r !== HALTED

// Every turn rereads the agent's whole context, so turns, not tool calls, drive the cost.
const WORK_STYLE = `Work in few turns: put several independent Bash/Read calls in one turn, chain related greps and reads into one command (grep ...; sed -n ...), and read a file region once, noting what you need, instead of reopening it.`

// role: 'scoper', 'finder' (finders and the critic), 'verifier' or 'triage'. Only triage reads
// known.md; verifiers read only the method sections they apply.
function context(area, opts = {}) {
  const role = opts.role || 'finder'
  const method = role === 'verifier'
    ? `Read only these sections of ${METHOD}: sed -n '/^## Evidence rules/,/^## Ticket format/p' ${METHOD}`
    : `First read ${METHOD} completely: lenses, scope, evidence rules, known issues, what is not a finding, severity.`
  const scope = role !== 'finder' ? '' : opts.noScope
    ? `The scoper for this area failed, so there is no scope.md. Build your own map from the seeds before you start.\n`
    : `Then read ${RUN}/areas/${area.id}/scope.md, the file map for this area.\n`
  const known = role === 'triage'
    ? `${RUN}/known.md lists board drafts, filed issues, recorded bugs, backend-less web features and deliberate divergences.\n`
    : `Leave duplicate_of empty: triage checks known issues.\n`
  return `
You are part of a READ-ONLY audit of Switchboard (Compose Multiplatform LibreChat client, Android + iOS). Do NOT edit, create or delete any file in the repo. Repo: ${REPO}.

Area under audit: ${area.name} (${area.id}). Seeds: ${area.seeds || '(none given)'}
Reference client: ${WEB ? 'the upstream LibreChat web client (client/ and packages/data-provider/ in the upstream submodule)' : `${REF} (a third-party client; read it from its working tree)`}.
Pinned upstream commit: ${PIN}. Read server${WEB ? ' and web' : ''} files ONLY at the pin: git -C ${REPO}/upstream show "${PIN}:<path>". The submodule working tree is not the pin.
${WORK_STYLE}

${method}
${scope}${known}`
}

const FINDING_PROPS = {
  title: { type: 'string', description: 'one line: what goes wrong for the user' },
  kind: { type: 'string', enum: ['contract-bug', 'behaviour-gap', 'dead-wiring', 'failure-state', 'missing-feature'] },
  severity: { type: 'string', enum: ['high', 'medium', 'low'] },
  platforms: { type: 'string', description: 'android, ios or both' },
  ours: { type: 'string', description: 'our code path, path:line list' },
  theirs: { type: 'string', description: 'server or reference behaviour, path:line; empty for pure dead wiring' },
  trigger: { type: 'string', description: 'concrete steps or server response that produce it; may be empty for missing-feature' },
  evidence: { type: 'string', description: 'what the code does, and for absence claims which searches you ran; may be one line for missing-feature' },
  fix_hint: { type: 'string' },
  maybe_intentional: { type: 'boolean' },
  duplicate_of: { type: 'string', description: 'finders and verifiers leave this empty. Triage: "#N" when known.md has it as an open issue; "draft: <title>" when it is a board draft (an issue marked [moved to board] counts as its draft); "#N (closed, regression)" when a closed issue still reproduces in code; "divergence: <entry>" for a listed deliberate divergence or backend-less feature; else empty' },
}
const FINDING_REQ = ['title', 'kind', 'severity', 'platforms', 'ours', 'theirs', 'trigger', 'evidence', 'fix_hint', 'maybe_intentional', 'duplicate_of']
const FINDING = { type: 'object', properties: FINDING_PROPS, required: FINDING_REQ }

const FIND_SCHEMA = {
  type: 'object',
  properties: {
    checked: { type: 'array', items: { type: 'string' }, description: 'calls, flows and states you traced, one line each, including ones that were fine' },
    findings: { type: 'array', items: FINDING },
  },
  required: ['checked', 'findings'],
}

const PLAN_SCHEMA = {
  type: 'object',
  properties: {
    targets: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          lens: { type: 'string', enum: ['contract', 'parity', 'wiring'] },
          flows: { type: 'array', items: { type: 'string' }, description: 'untraced calls, flows or states for this lens, one line each with the files to start from; empty when nothing is left worth a finder' },
        },
        required: ['lens', 'flows'],
      },
    },
  },
  required: ['targets'],
}

const NEW_SCHEMA = {
  type: 'object',
  properties: {
    fresh: { type: 'array', items: { type: 'integer' }, description: 'indexes into the candidate list that are NOT the same defect as anything in the seen list or an earlier candidate' },
  },
  required: ['fresh'],
}

const CHECK_SCHEMA = {
  type: 'object',
  properties: {
    result: { type: 'string', enum: ['CONFIRMED', 'PLAUSIBLE', 'REFUTED'] },
    reason: { type: 'string', description: 'what you found, with path:line' },
    changes: { type: 'object', properties: FINDING_PROPS, description: 'only the fields that are wrong, with their corrected value (line numbers, severity, trigger, kind); {} when the finding is right as written' },
  },
  required: ['result', 'reason', 'changes'],
}

const BATCH_SCHEMA = {
  type: 'object',
  properties: {
    checks: {
      type: 'array',
      items: { type: 'object', properties: { index: { type: 'integer', description: 'the finding\'s number in the list' }, ...CHECK_SCHEMA.properties }, required: ['index', ...CHECK_SCHEMA.required] },
      description: 'one entry per finding, none left out',
    },
  },
  required: ['checks'],
}

const FEATURES_SCHEMA = {
  type: 'object',
  properties: {
    index: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string', description: '<area>-m<n>, as written in the file' },
          title: { type: 'string', description: 'what the user can\'t do' },
          slice: { type: 'string', description: 'the features that belong in one PR share a slice name' },
          actions: { type: 'integer', description: 'how many user actions the file lists for it' },
          theirs: { type: 'string', description: 'the main reference path:line' },
          duplicate_of: { type: 'string' },
          covers: { type: 'integer', description: 'how many of the reported entries this one covers; 0 for one you added' },
        },
        required: ['id', 'title', 'slice', 'actions', 'theirs', 'duplicate_of', 'covers'],
      },
    },
    dropped: { type: 'array', items: { type: 'object', properties: { title: { type: 'string' }, reason: { type: 'string', description: 'where we have it, path:line' } }, required: ['title', 'reason'] }, description: 'reported entries left out because we do have the feature' },
  },
  required: ['index', 'dropped'],
}

const INDEX_ITEM = {
  type: 'object',
  properties: {
    id: { type: 'string', description: '<area>-<n>, as written in the file' },
    title: { type: 'string' },
    kind: FINDING_PROPS.kind,
    severity: FINDING_PROPS.severity,
    verdict: { type: 'string', enum: ['CONFIRMED', 'PLAUSIBLE', 'UNVERIFIED'] },
    ours: { type: 'string', description: 'the first one or two path:line entries only' },
    duplicate_of: { type: 'string' },
    merged: { type: 'integer', description: 'how many input findings this entry absorbed, counting itself' },
  },
  required: ['id', 'title', 'kind', 'severity', 'verdict', 'ours', 'duplicate_of', 'merged'],
}

const TRIAGE_SCHEMA = {
  type: 'object',
  properties: {
    index: { type: 'array', items: INDEX_ITEM },
    coverage: { type: 'string', description: 'what this area traced, condensed to a few lines' },
  },
  required: ['index', 'coverage'],
}

const REPORT_SCHEMA = {
  type: 'object',
  properties: {
    order: { type: 'array', items: { type: 'string' }, description: 'every PRIMARY finding id in rank order: non-duplicates first, then by severity, then reach' },
    groups: {
      type: 'array',
      items: { type: 'object', properties: { primary: { type: 'string' }, merged: { type: 'array', items: { type: 'string' } } }, required: ['primary', 'merged'] },
      description: 'cross-area merges only: ids folded into a primary because they are the same defect or one fix closes both',
    },
    shared_roots: {
      type: 'array',
      items: { type: 'object', properties: { name: { type: 'string' }, cause: { type: 'string' }, ids: { type: 'array', items: { type: 'string' } } }, required: ['name', 'cause', 'ids'] },
    },
    totals: {
      type: 'object',
      properties: { findings: { type: 'integer' }, duplicates: { type: 'integer' }, high: { type: 'integer' }, medium: { type: 'integer' }, low: { type: 'integer' } },
      required: ['findings', 'duplicates', 'high', 'medium', 'low'],
      description: 'counts AFTER the cross-area merge, exactly as written in report.md',
    },
  },
  required: ['order', 'groups', 'shared_roots', 'totals'],
}

const LENSES = [
  { key: 'contract', focus: 'the Contract lens: trace every call this area makes into the server handler and its middleware at the pin; check every status code, error code, request and response field, pagination, repeats, verbs and gating.' },
  { key: 'parity', focus: 'the Behaviour parity lens: walk the reference client\'s flow for this area from component to hook to data-service call, and compare ordering, gates, honoured settings, parsing, recovery, and Android vs iOS inside our app.' },
  { key: 'wiring', focus: 'the Dead wiring and failure states lens: unreachable screens and nav keys, preferences nothing reads, stubs and empty iOS actuals, failures rendered as empty data, writes that close before the server answers, cancels that do not cancel.' },
]

const VERIFIERS = [
  { key: 'ours', focus: 'Check OUR side: open every cited Switchboard line, trace callers and both platforms (commonMain, androidMain, iosMain, iosApp Swift). Does our code really behave as claimed? Absence claims: search several ways yourself. If the finding cites the server or reference, open those lines at the pin too: you are often the only verifier.' },
  { key: 'theirs', focus: `Check THEIR side: read the server handler, middleware and models at the pin yourself${WEB ? ', and the web client at the pin if cited' : `, and the reference client in ${REF} if cited`}. Does the server or reference really behave as claimed, so that our behaviour is actually wrong for a user?` },
]

// Dead wiring and failure states usually cite nothing upstream, so a server-side refuter would
// have nothing to check. Those get two angles on our own code instead.
const OURS_ONLY = [
  { key: 'callers', focus: 'Check OUR side by REACHABILITY: open every cited Switchboard line, then grep every caller, nav key, preference key and string resource involved. Is the thing really unreachable, unread, stubbed or mishandled on the path a user takes?' },
  { key: 'platform', focus: 'Check OUR side by PLATFORM: look for the behaviour in every source set (commonMain, androidMain, iosMain) and in iosApp Swift, and in shared components that might handle it generically. Is it really missing or broken on the platforms the finding names?' },
]

const brief = f => `${f.title} [${f.kind}] ours: ${f.ours}`
// The log is named for the task's exact prompt: a relaunch whose earlier rounds came out
// differently gives a later finder a different prompt, so it never inherits a log of other work.
const withLog = (area, label, prompt) => (WORK_LOG ? `${prompt}
Work log: ${RUN}/areas/${area.id}/log/${label.replace(/:/g, '-')}-${fnv(prompt)}.md is the only file you may write. If it already exists, an earlier attempt at this exact task was cut off: read it first, keep what it found, and continue from where it ends without re-tracing what it lists. Otherwise create it in your FIRST turn with your plan (the flows you will trace, one line each). From then on append (cat >> or Edit) after each flow you finish tracing (one line), each finding as soon as you have checked it (every field), and at least once every 8 tool calls, so a cut-off attempt loses little. Your returned answer must still list everything, the log's contents included.
` : prompt)
const short = (s, n) => (s && s.length > n ? `${s.slice(0, n)}…` : s || '')

const anglesFor = f => (f.theirs && f.theirs.trim() ? VERIFIERS : OURS_ONLY)
const apply = (f, check) => ({ ...f, ...Object.fromEntries(Object.entries(check.changes || {}).filter(([k, v]) => k in FINDING_PROPS && v !== '' && v != null)) })
const REFUTE = 'Default to REFUTED when the evidence is not solid; PLAUSIBLE when it hinges on runtime data you cannot see. When the stated trigger cannot happen, the finding is REFUTED, unless users reach the same defect as easily another way: do not save it with a rarer trigger. Anything under "Not findings" is REFUTED too. Judge the severity afresh against its definitions: finders often rate too high. Return only the fields you correct in "changes".'

// Findings are sorted by file so that a verifier's four mostly share files. A high one gets its own. Batches never mix the two angle sets.
function verifyBatches(findings) {
  const file = f => (f.ours || '').trim().split(/[:;,\s]/)[0]
  const items = findings.map((f, i) => ({ f, i }))
  const batches = items.filter(x => x.f.severity === 'high').map(x => [x])
  for (const angles of [VERIFIERS, OURS_ONLY]) {
    const group = items.filter(x => x.f.severity !== 'high' && anglesFor(x.f) === angles)
      .sort((a, b) => (file(a.f) < file(b.f) ? -1 : file(a.f) > file(b.f) ? 1 : a.i - b.i))
    for (let n = 0; n < group.length; n += VERIFY_BATCH) batches.push(group.slice(n, n + VERIFY_BATCH))
  }
  return batches
}

async function verifyBatch(area, ctx, batch, prefix) {
  const angle = anglesFor(batch[0].f)[0]
  const r = await call(area.id, `${ctx}
You are an adversarial VERIFIER. ${angle.focus}
Try to REFUTE each of these ${batch.length} finding(s). Judge each on its own evidence, with its own cited lines opened: one being right says nothing about the next. ${REFUTE}

${batch.map((x, n) => `Finding ${n + 1} (JSON):\n${JSON.stringify(x.f, null, 1)}`).join('\n\n')}`, { label: `verify:${prefix}-${batch.map(x => x.i + 1).join('+')}:${angle.key}`, phase: 'Verify', schema: BATCH_SCHEMA })
  if (halt) return []
  // A finding the verifier left out goes to the second angle, like one it could not confirm.
  return parallel(batch.map((x, n) => async () => {
    const first = got(r) ? r.checks.find(c => c.index === n + 1) || null : r
    return { i: x.i, judged: await settle(area, ctx, x.f, first, `${prefix}-${x.i + 1}`) }
  }))
}

// A second angle only when the first check does not confirm, or for a high-severity finding.
// A refutation needs the second angle's agreement, and a split goes to a judge.
async function settle(area, ctx, f, first, label) {
  const angles = anglesFor(f)
  // The second angle judges the finding as the first corrected it, so it can undo a raised severity.
  const now = got(first) && first.result === 'CONFIRMED' ? apply(f, first) : f
  const ask = v => call(area.id, `${ctx}
You are an adversarial VERIFIER. ${v.focus}
Try to REFUTE this finding. ${REFUTE}

Finding (JSON):
${JSON.stringify(now, null, 1)}`, { label: `verify:${label}:${v.key}`, phase: 'Verify', schema: CHECK_SCHEMA })
  const needSecond = !got(first) || first.result !== 'CONFIRMED' || now.severity === 'high' || f.severity === 'high'
  const votes = needSecond ? [first, await ask(angles[1])] : [first]
  if (halt) return null
  const ok = votes.filter(got)
  const reasons = ok.map(v => v.reason).join(' | ')
  if (!ok.length) return { ...f, verdict: 'UNVERIFIED', reason: votes.some(v => v === SKIP) ? 'agent budget spent' : 'no verifier returned' }
  const refuted = ok.filter(v => v.result === 'REFUTED').length
  if (ok.length === 2 && refuted === 1) {
    const judge = await call(area.id, `${ctx}
Two verifiers disagree about a finding. Read the code yourself and decide. Default to REFUTED if neither side is solid. Return only the fields you correct in "changes".

Finding (JSON):
${JSON.stringify(f, null, 1)}

Verifier (${angles[0].key}): ${JSON.stringify(votes[0])}
Verifier (${angles[1].key}): ${JSON.stringify(votes[1])}`, { label: `judge:${label}`, phase: 'Verify', schema: CHECK_SCHEMA, effort: 'high' })
    if (!got(judge)) return { ...f, verdict: 'PLAUSIBLE', reason: `verifiers split and the judge ${judge === SKIP ? 'had no budget' : 'failed'}: ${reasons}` }
    return { ...apply(f, judge), verdict: judge.result, reason: judge.reason }
  }
  // A lone refutation stands only when the second angle could not run.
  if (refuted >= 1) return { ...f, verdict: 'REFUTED', reason: reasons }
  const agreed = ok.filter(v => v.result === 'CONFIRMED')
  const kept = (agreed.length ? agreed : ok.slice(0, 1)).reduce(apply, f)
  const verdict = ok.every(v => v.result === 'CONFIRMED') ? 'CONFIRMED' : 'PLAUSIBLE'
  return { ...kept, verdict, reason: ok.length < votes.length ? `one verifier only: ${reasons}` : reasons }
}

async function fresh(area, candidates, seen, label, phase) {
  if (!candidates.length) return []
  const r = await call(area.id, `You are deduplicating audit findings. Two findings are the same if they describe the same defect at the same code site, even in different words. A new site of a known pattern is NOT the same.

Seen:
${seen.map((f, i) => `S${i + 1}. ${brief(f)}`).join('\n') || '(none)'}

Candidates:
${candidates.map((f, i) => `${i}. ${brief(f)}`).join('\n')}

Return the indexes of candidates that are new (not in Seen, and not a repeat of an earlier candidate).`, { label: `dedupe:${label}`, phase, schema: NEW_SCHEMA, effort: 'low' })
  if (!got(r)) {
    if (r !== HALTED) log(`dedupe:${label} ${r === SKIP ? 'skipped' : 'failed'}; passing all ${candidates.length} candidates through`)
    return candidates
  }
  return [...new Set(r.fresh)].filter(i => i >= 0 && i < candidates.length).map(i => candidates[i])
}

// Verify what the area's budget allows; the rest is kept as UNVERIFIED rather than dropped.
async function verifyAll(area, ctx, news, prefix, reserve) {
  // A high finding always takes two agents and sometimes a judge.
  let budget = left(area.id) - reserve
  const cut = news.findIndex(f => (budget -= f.severity === 'high' ? 2.25 : 0.75) < 0)
  const fits = cut < 0 ? news.length : cut
  const now = news.slice(0, fits)
  const later = news.slice(fits)
  if (later.length) log(`${area.id}: ${later.length} finding(s) left UNVERIFIED, agent budget`)
  const settled = (await parallel(verifyBatches(now).map(b => () => verifyBatch(area, ctx, b, prefix)))).filter(Boolean).flat().filter(x => x && x.judged)
  const judged = settled.sort((a, b) => a.i - b.i).map(x => x.judged)
  return [...judged, ...later.map(f => ({ ...f, verdict: 'UNVERIFIED', reason: 'agent budget spent' }))]
}

async function scope(area) {
  const r = await call(area.id, `${context(area, { role: 'scoper' })}
You are the SCOPER for this area. Write ${RUN}/areas/${area.id}/scope.md (the ONLY file you may write) as a file map that every finder will read:
- Ours: screens, ViewModels, delegates, repositories, core/network api/*Api.kt and DTOs, Room entities if cached, settings rows and preference keys, androidMain/iosMain actuals and iosApp Swift. Grep nav keys, string resources and API paths.
- Endpoints: every route those Api files call, as METHOD /api/....
- Server at the pin: for each route, the router file (api/server/routes/), controller, service and model files (packages/api, packages/data-schemas), and middleware or validators on the path. Note the error codes and status codes it can send.
- Reference: ${WEB ? 'the data-service functions and endpoints (packages/data-provider/src/data-service.ts, api-endpoints.ts), react-query hooks (client/src/data-provider/) and components (client/src/components/)' : `the same map in ${REF}`}.
- Reference calls in this area we make no equivalent of: one line each. These seed missing-feature and behaviour-gap leads.
Use path:line where useful. Be complete rather than brief. Return one line: how many files on each side and how many endpoints.`, { label: `scope:${area.id}`, phase: 'Scope' })
  if (!got(r) && r !== HALTED) log(`scope:${area.id} ${r === SKIP ? 'skipped' : 'failed'}; finders will map the area from its seeds`)
  return { ok: got(r) }
}

async function auditArea(area, scoped) {
  const ctx = context(area, { noScope: !scoped.ok })
  const vctx = context(area, { role: 'verifier' })
  const tctx = context(area, { role: 'triage', noScope: !scoped.ok })
  const seen = []
  const results = []
  const leads = []
  const coverage = []
  let dry = false
  let round = 0
  let budgetStop = false
  const paused = () => ({ area: area.id, name: area.name, halted: true, rounds: round, agents: spent[area.id] || 0, found: seen.length })
  while (!dry && round < MAX_ROUNDS) {
    if (pauseHere(`${area.id} round ${round + 1}`)) return paused()
    if (left(area.id) < LENSES.length + 2 + TAIL) { budgetStop = true; log(`${area.id}: no budget for round ${round + 1}`); break }
    round++
    // After round 1, a planner aims each lens at what earlier rounds left untraced, so a finder
    // doesn't re-read the whole area. A lens with nothing left gets no finder.
    let targets = null
    if (round > 1) {
      const plan = await call(area.id, `You are planning round ${round} of an audit of Switchboard's ${area.name} (${area.id}) area. ${WORK_STYLE}
Read ${scoped.ok ? `${RUN}/areas/${area.id}/scope.md (the area's file map)` : `the seeds (${area.seeds || 'none'}) to map the area`}. Then, for each lens, list the calls, flows and states in the area that the earlier rounds did NOT trace with that lens, or traced only on one platform. One line each, naming the files to start from. Leave a lens's list empty when nothing is left worth a finder. Do not read code beyond what you need to name the targets.
Lenses: ${LENSES.map(l => `${l.key}: ${l.focus}`).join('\n')}

What earlier rounds traced:
${coverage.map(c => `[r${c.round} ${c.lens}] ${c.checked.join('; ')}`).join('\n')}

What they found:
${seen.map((f, i) => `${i + 1}. ${brief(f)}`).join('\n') || '(nothing)'}`, { label: `plan:${area.id}:r${round}`, phase: 'Find', schema: PLAN_SCHEMA, effort: 'medium' })
      if (halt) return paused()
      if (got(plan)) targets = Object.fromEntries(LENSES.map(l => [l.key, plan.targets.filter(t => t.lens === l.key).flatMap(t => t.flows)]))
      else log(`plan:${area.id}:r${round} ${plan === SKIP ? 'skipped' : 'failed'}; finders search the whole area`)
    }
    const lenses = targets ? LENSES.filter(l => targets[l.key].length) : LENSES
    if (!lenses.length) { dry = true; log(`${area.id}: round ${round} planner found nothing left to trace`); break }
    const raw = await parallel(lenses.map(l => () =>
      call(area.id, withLog(area, `find:${area.id}:r${round}:${l.key}`, `${ctx}
Your lens is ${l.focus}
${l.key === 'parity' ? 'You also own missing features: report each thing the reference lets a user do that we have no version of as its own missing-feature finding, one per user action, never one lump. The other finders leave these to you.' : 'Leave features we lack entirely to the parity finder: do not report missing-feature findings.'}
This is round ${round}. ${seen.length ? `These are already found (some were refuted); do NOT report them again, look for what they missed:\n${seen.map((f, i) => `${i + 1}. ${brief(f)}`).join('\n')}` : 'Nothing has been found yet.'}
${targets ? `Earlier rounds already traced the rest of the area. Trace these targets, and follow them wherever they lead:\n${targets[l.key].map(t => `- ${t}`).join('\n')}\n` : ''}Report every defect that survives your own check against the evidence rules. There is no cap. In "checked", list what you traced, including things that were fine, so later rounds know what was covered.`),
      { label: `find:${area.id}:r${round}:${l.key}`, phase: 'Find', schema: FIND_SCHEMA })))
    if (halt) return paused()
    raw.forEach((o, i) => { if (got(o)) coverage.push({ round, lens: lenses[i].key, checked: o.checked }) })
    const failed = lenses.filter((l, i) => !got(raw[i])).map(l => l.key)
    if (failed.length) log(`${area.id} round ${round}: finder(s) did not run: ${failed.join(', ')}`)
    const news = await fresh(area, raw.filter(got).flatMap(o => o.findings), seen, `${area.id}:r${round}`, 'Find')
    if (halt) return paused()
    seen.push(...news)
    leads.push(...news.filter(f => f.kind === 'missing-feature'))
    const judged = await verifyAll(area, vctx, news.filter(f => f.kind !== 'missing-feature'), `${area.id}:r${round}`, TAIL)
    if (halt) return paused()
    results.push(...judged)
    const survived = judged.filter(j => j.verdict !== 'REFUTED').length
    log(`${area.id} round ${round}: ${news.length} new, ${survived} survived`)
    // Only a complete round counts as dry.
    if (survived < DRY_BELOW && !failed.length) dry = true
  }
  const exhausted = dry
  if (!exhausted && !budgetStop) log(`${area.id}: stopped at the ${MAX_ROUNDS}-round cap while rounds still added ${DRY_BELOW}+ findings`)

  let criticDry = false
  let criticPass = 0
  while (!criticDry && criticPass < MAX_CRITICS) {
    if (pauseHere(`${area.id} critic ${criticPass + 1}`)) return paused()
    if (left(area.id) < TAIL) { budgetStop = true; log(`${area.id}: no budget for critic ${criticPass + 1}`); break }
    criticPass++
    const critic = await call(area.id, withLog(area, `critic:${area.id}:${criticPass}`, `${ctx}
You are the completeness critic for this area. ${round} rounds of finders${criticPass > 1 ? ` and ${criticPass - 1} critic(s)` : ''} have run. What they traced:
${coverage.map(c => `[r${c.round} ${c.lens}] ${c.checked.join('; ')}`).join('\n')}

What they found:
${seen.map((f, i) => `${i + 1}. ${brief(f)}`).join('\n') || '(nothing)'}

Ask what is missing: calls in the scope nobody traced, status codes or error codes nobody checked, reference flows nobody walked, states (loading, error, offline, session expired) nobody looked at, the iOS side of anything checked only on Android. Check those yourself and report every defect you confirm. Do not repeat the list above.`), { label: `critic:${area.id}:${criticPass}`, phase: 'Critic', schema: FIND_SCHEMA, effort: 'high' })
    if (!got(critic) && critic !== HALTED) log(`critic:${area.id}:${criticPass} ${critic === SKIP ? 'skipped' : 'failed'}`)
    if (halt) return paused()
    const criticNew = got(critic) ? await fresh(area, critic.findings, seen, `${area.id}:critic${criticPass}`, 'Critic') : []
    if (halt) return paused()
    seen.push(...criticNew)
    leads.push(...criticNew.filter(f => f.kind === 'missing-feature'))
    const criticJudged = await verifyAll(area, vctx, criticNew.filter(f => f.kind !== 'missing-feature'), `${area.id}:c${criticPass}`, 2)
    if (halt) return paused()
    results.push(...criticJudged)
    if (!got(critic)) break
    coverage.push({ round: `${round}+critic`, lens: String(criticPass), checked: critic.checked })
    const added = criticJudged.filter(j => j.verdict !== 'REFUTED').length
    log(`${area.id} critic ${criticPass}: ${criticNew.length} new, ${added} survived`)
    if (added < DRY_BELOW) criticDry = true
  }

  // Missing features are what gets built next, so they need more than a title.
  let features = null
  let featuresUnaccounted = 0
  if (leads.length) {
    if (pauseHere(`${area.id} features`)) return paused()
    const spec = await call(area.id, `${tctx}
You are specifying the features this area lacks, so they can be planned and built without reading the reference client again. ${scoped.ok ? `Read ${RUN}/areas/${area.id}/scope.md for the file map. ` : ''}Write ${RUN}/areas/${area.id}/features.json (the ONLY file you may write): a JSON array, one object per feature, saved again after every few features so a cut-off run loses little.
Fields: id ("${area.id}-m1", "${area.id}-m2", ...), area "${area.id}", title (what the user can't do), actions (every separate thing the reference lets a user do in it, including filters, sorting, empty, error and no-access states; each {action, theirs: path:line, ours: what we already have for it with path:line, or "none"}), endpoints (METHOD path, request, response and error codes; whether one of our Api files already calls it), gates (config flags, role permissions, who sees it), min_version (the first upstream tag that has it: git -C ${REPO}/upstream log -S or tag --contains; name the commit), reuse (our screens, components and repositories to build on, path:line), depends_on (ids), slice (features that belong in one PR share a slice name), duplicate_of (the same rules as for findings, else "").
- Read the reference component by component. Do not stop at the list below: add what it lacks, and merge entries that are the same feature.
- Drop an entry only when we do have the feature, and return it in dropped. Every other reported entry must be covered.

Reported as missing (JSON):
${JSON.stringify(leads.map(l => ({ title: l.title, theirs: l.theirs, evidence: l.evidence })))}`, { label: `features:${area.id}`, phase: 'Features', schema: FEATURES_SCHEMA, effort: 'high' })
    if (halt) return paused()
    if (got(spec)) {
      features = spec.index.map(x => ({ ...x, area: area.id }))
      if (spec.dropped.length) log(`features:${area.id}: dropped as already ours: ${spec.dropped.map(x => `${x.title} (${x.reason})`).join('; ')}`)
      featuresUnaccounted = Math.max(0, leads.length - spec.dropped.length - spec.index.reduce((n, x) => n + x.covers, 0))
      // The titles come back too, so nothing reported is lost.
      if (featuresUnaccounted) {
        log(`features:${area.id}: ${featuresUnaccounted} of ${leads.length} reported features not accounted for`)
        features.push(...leads.map(l => ({ area: area.id, title: l.title, theirs: short(l.theirs, 200) })))
      }
    } else log(`features:${area.id} ${spec === SKIP ? 'skipped' : 'failed'}; the ${leads.length} leads come back as titles only`)
  }

  const kept = results.filter(r => r.verdict !== 'REFUTED')
  const refuted = results.filter(r => r.verdict === 'REFUTED')
  const file = `${RUN}/areas/${area.id}/findings.json`
  let index = []
  let triageOk = false
  if (kept.length) {
    if (pauseHere(`${area.id} triage`)) return paused()
    const triage = await call(area.id, `${tctx}
You are triaging this area's verified findings. Write ${file} (the ONLY file you may write): a JSON array, one object per finding after merging, each with every field of the input plus "id" ("${area.id}-1", "${area.id}-2", ... in rank order), "area": "${area.id}" and "merged_from" (titles folded into it).
- Merge findings that one fix would close (same root cause), keeping each one's evidence.
- Check each against ${RUN}/known.md and set duplicate_of: "#N" if it is an open issue, "draft: <title>" if it is a board draft, "#N (closed, regression)" if a closed issue still reproduces in the code, "divergence: <entry>" if it is a deliberate divergence or backend-less feature listed there. An issue marked [moved to board] is open work: use its draft, never "closed, regression".
- Rank by severity then reach. Do not add findings and do not drop any: every input must be in the file or in some merged_from.
Return the index of what you wrote and a condensed coverage note.

Findings (JSON):
${JSON.stringify(kept)}

Coverage: ${coverage.map(c => c.checked.join('; ')).join(' | ')}`, { label: `triage:${area.id}`, phase: 'Triage', schema: TRIAGE_SCHEMA, effort: 'high' })
    if (halt) return paused()
    if (got(triage)) {
      triageOk = true
      index = triage.index.map(i => ({ ...i, area: area.id }))
      const accounted = index.reduce((n, i) => n + (i.merged || 1), 0)
      if (accounted < kept.length) log(`triage:${area.id}: ${kept.length} in, only ${accounted} accounted for`)
    } else {
      log(`triage:${area.id} ${triage === SKIP ? 'skipped' : 'failed'}; ${kept.length} findings returned unmerged and NOT written to ${file}`)
      index = kept.map((k, i) => ({ id: `${area.id}-${i + 1}`, title: k.title, kind: k.kind, severity: k.severity, verdict: k.verdict, ours: short(k.ours, 160), duplicate_of: k.duplicate_of || '', merged: 1, area: area.id }))
    }
  }
  return {
    area: area.id,
    name: area.name,
    rounds: round,
    exhausted,
    criticPasses: criticPass,
    criticDry,
    featuresSpecified: !leads.length || (!!features && !featuresUnaccounted),
    budgetStop,
    agents: spent[area.id] || 0,
    found: seen.length,
    verdicts: {
      confirmed: kept.filter(k => k.verdict === 'CONFIRMED').length,
      plausible: kept.filter(k => k.verdict === 'PLAUSIBLE').length,
      unverified: kept.filter(k => k.verdict === 'UNVERIFIED').length,
      refuted: refuted.length,
    },
    triaged: triageOk,
    index,
    unmerged: triageOk ? [] : kept.map((k, i) => ({ ...k, id: `${area.id}-${i + 1}`, area: area.id })),
    leads: features || leads.map(l => ({ area: area.id, title: l.title, theirs: short(l.theirs, 200) })),
    refuted: refuted.map(r => ({ area: area.id, title: r.title, reason: short(r.reason, 300) })),
    coverage: short(coverage.map(c => c.checked.join('; ')).join(' | '), 2000),
  }
}

const runs = AREAS.length
  ? (await pipeline(AREAS, area => scope(area), (scoped, area) => auditArea(area, scoped))).filter(Boolean)
  : []
const halted = () => ({
  run: RUN,
  halted: halt,
  fingerprint: FINGERPRINT,
  agentsUsed: used,
  areas: runs.map(o => (o.halted ? o : { area: o.area, halted: false, rounds: o.rounds, agents: o.agents, found: o.found })),
})

if (halt) return halted()
const failedAreas = AREAS.map(a => a.id).filter(id => !runs.some(r => r.area === id))
if (failedAreas.length) log(`areas with no result: ${failedAreas.join(', ')}`)

const batch = {
  index: runs.flatMap(r => r.index),
  runs: runs.map(({ index, unmerged, ...r }) => r),
}
const preMerge = {
  findings: batch.index.length,
  confirmed: batch.index.filter(i => i.verdict === 'CONFIRMED').length,
  plausible: batch.index.filter(i => i.verdict === 'PLAUSIBLE').length,
  unverified: batch.index.filter(i => i.verdict === 'UNVERIFIED').length,
  refuted: runs.reduce((n, r) => n + r.verdicts.refuted, 0),
  duplicates: batch.index.filter(i => i.duplicate_of).length,
}

let ranking = null
if (REPORT && !pauseHere('report')) {
  const index = [...PRIOR_INDEX, ...batch.index]
  const allRuns = [...PRIOR_RUNS, ...batch.runs]
  const r = await call(null, `You are writing the final report of a parity audit of Switchboard against ${WEB ? 'the upstream LibreChat web client' : REF} and the pinned server. Read ${METHOD} for the vocabulary. The full findings are in ${RUN}/areas/<area>/findings.json; read one only when an index entry is not enough to decide a merge.

Do two things:
1. Decide cross-area merges (two areas reported the same defect, or one fix closes both), shared roots (defects in several areas with one underlying cause, such as a repository pattern or a shared component) and a rank order (non-duplicates first, by severity, then by reach). Return them in the schema.
2. Write ${RUN}/report.md (the ONLY file you may write): plain, terse English for a solo dev who is a Kotlin/Android expert. Sections: Totals (AFTER your merges: by kind, severity, verdict, area; duplicates; refuted count; per-area rounds, agents, and whether each was exhausted or stopped on budget); Shared roots; Findings (one table in rank order: rank | id | sev | kind | area | title | ours | duplicate_of); Missing features (by area and slice, one line each with its id and number of user actions; the detail is in areas/<area>/features.json); Refuted (one line each with the reason); Coverage (per area, condensed); Gaps (areas that failed, were not triaged, hit the round cap, whose critic did not run dry (criticDry false: it still added findings, failed or had no budget), whose missing features were not specified, or that ran out of budget, and any UNVERIFIED findings). The totals in report.md must equal the totals you return.

Index of every finding (JSON):
${JSON.stringify(index)}

Missing-feature leads (JSON):
${JSON.stringify([...runs.flatMap(x => x.leads), ...PRIOR_LEADS])}

Refuted (JSON):
${JSON.stringify([...runs.flatMap(x => x.refuted), ...PRIOR_REFUTED])}

Per-area runs (JSON):
${JSON.stringify(allRuns)}
Areas with no result in this batch: ${failedAreas.join(', ') || 'none'}`, { label: 'report', phase: 'Report', schema: REPORT_SCHEMA, effort: 'high' })
  if (got(r)) ranking = r
  else if (!halt) log(`report ${r === SKIP ? 'skipped' : 'failed'}; report.md not written, rank with assemble.py's fallback`)
}

if (halt) return halted()

return {
  run: RUN,
  halted: null,
  fingerprint: FINGERPRINT,
  agentsUsed: used,
  sharePerArea: SHARE,
  failedAreas,
  preMerge,
  postMerge: ranking ? ranking.totals : null,
  ranking,
  index: batch.index,
  runs: batch.runs,
  leads: runs.flatMap(r => r.leads),
  refuted: runs.flatMap(r => r.refuted),
  unmerged: runs.flatMap(r => r.unmerged),
}
