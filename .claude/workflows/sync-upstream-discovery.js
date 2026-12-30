export const meta = {
  name: 'sync-upstream-discovery',
  description: 'Account for every upstream change in a range (files, UI strings, commits), map each to the mobile client, break new features into capabilities, and return only true divergences as questions',
  phases: [
    { title: 'Sweep', detail: 'one reader per shard of the inventory, plus cross-cutting lenses' },
    { title: 'Coverage', detail: 'scripts/sync-coverage.py check; what is unaccounted for is swept again' },
    { title: 'Converge', detail: 'per area: dedup, cross-reference the mobile code, landing commit and gate' },
    { title: 'Merge', detail: 'duplicates across areas' },
    { title: 'Challenge', detail: 'try to overturn every exclusion, "already in the app" and proposed question' },
    { title: 'Deep dive', detail: 'per new feature: every capability the web client offers, and what the app has' },
    { title: 'Report', detail: 'validate the findings and render the report' },
  ],
}

// Invoked by the sync-upstream skill after Phase 0. The script has no shell or file access: agents
// do the reading, scripts/sync-coverage.py does the accounting, and findings live as files so that
// agents pass ids around instead of re-emitting each other's JSON.
//
// args = {
//   mode:         'sync' | 'audit'
//   baseCommit, targetCommit, targetMode ('release' | 'rc' | 'partial'), baseVersion, anchorTag
//   skillDir:     absolute path to .claude/skills/sync-upstream
//   coverageDir:  absolute path to the run's directory from `sync-coverage.py plan --out`
//   shards:       the `shards` array that `plan` printed
//   reportPath:   where the readable report goes
//   contractState, contractDiffPath   (SKILL Phase 0, transport contract)
//   openGaps:     entries of reference/open-gaps.json
//   priorRaw:     only when continuing an unfinished sweep: the output of `sync-coverage.py raw`
// }

const A = typeof args === 'string' ? JSON.parse(args) : (args || {})
for (const k of ['mode', 'baseCommit', 'targetCommit', 'targetMode', 'skillDir', 'coverageDir', 'reportPath']) {
  if (!A[k]) throw new Error(`sync-upstream-discovery: args.${k} is required`)
}
const parse = (v) => (typeof v === 'string' ? JSON.parse(v) : v)
const SHARDS = parse(A.shards) || []
const OPEN_GAPS = parse(A.openGaps) || []
const PRIOR_RAW = parse(A.priorRaw) || []
if (!SHARDS.length) throw new Error('sync-upstream-discovery: args.shards is empty; pass the shards that sync-coverage.py plan printed')

const RANGE = `${A.baseCommit}..${A.targetCommit}`
const IS_AUDIT = A.mode === 'audit'
const DIR = A.coverageDir
const MAX_GAP_ROUNDS = 3
const AREAS = ['chat', 'artifacts', 'agents', 'conversations', 'projects', 'files', 'schedules', 'skills', 'prompts',
  'memories', 'mcp', 'marketplace', 'search', 'settings', 'auth', 'sharing', 'insights', 'notifications', 'platform']

const STR = { type: 'string' }
const STRS = { type: 'array', items: STR }
const obj = (properties, required) => ({ type: 'object', properties, required: required || Object.keys(properties) })
const list = (items) => ({ type: 'array', items })
const oneOf = (...v) => ({ type: 'string', enum: v })

// An agent that returns nothing would leave a hole that looks like "nothing found".
async function must(prompt, opts) {
  const r = await agent(prompt, opts)
  if (!r) throw new Error(`${opts.label} returned nothing (usually a usage limit). Resume this run with resumeFromRunId.`)
  return r
}

const CONTEXT = `CONTEXT: Switchboard is a third-party native mobile client (Android and iOS) for LibreChat.
"Upstream" always means the official LibreChat server repo (LibreChat-AI/LibreChat), vendored read-only
at ./upstream. Switchboard is the client, never the upstream. Repo root is the current directory.
Range: ${RANGE}. Read upstream at a commit with: git -C upstream show ${A.targetCommit}:<path>, and
diff with: git -C upstream diff ${RANGE} -- <path>. Don't check anything out in ./upstream.`

const SCOPE = `SCOPE: the app ports everything upstream offers. The test is reachability: if a signed-in user of the
web client can see it, use it or be affected by it, it is in scope, however large it is, whatever
flag or role turns it on, and whether or not the app has anything like it today. "Web-only",
"admin-only", "off by default", "additive", "low priority", "the app has no such screen" and "the app
doesn't call this route" are NOT reasons to leave something out; a missing screen is the finding.
Out of scope, and only these:
- server internals no client can observe (storage, workers, caching, logging, build, deployment);
- the look or arrangement of the web page, when a user can do exactly the same things as before;
- routes only a separate program calls (the standalone admin panel, provider webhooks, API-key
  callers), when no screen of the web client uses them. Check for a caller in client/src or
  packages/chat/src before saying so.`

const LENS = IS_AUDIT
  ? `AUDIT: the app is already pinned at ${A.targetCommit}. Look for what earlier syncs missed or built only
partly in this range. A change the app handles fully is still recorded, as absorbed, with the mobile
file that handles it.`
  : `SYNC: every change in the range that a client can observe is a finding.`

const HAS_CONTRACT = !!A.contractDiffPath && (A.contractState === 'introduced' || A.contractState === 'changed')
const TRANSPORT_ANCHORS = `core/model .../response/{ChatStartResponse,ChatStatusResponse,SteerResponse}.kt,
.../request/ChatResumeRequest.kt, .../queuedturn/QueuedTurnWire.kt; core/network .../sse/SseEventMapper.kt,
.../api/QueuedTurnsApi.kt; core/data .../ChatRepositoryImpl.kt; feature/chat .../delegate/
{StreamingManagerDelegate,QueuedTurnDelegate,PendingActionDelegate}.kt (grep for the wire names too)`

const RAW = obj({
  id: { ...STR, description: '<your shard or lens id>-<n>' },
  title: STR,
  area: oneOf(...AREAS),
  kind: oneOf('feature', 'change', 'fix', 'removal', 'security'),
  breaking: { type: 'boolean' },
  upstreamPaths: STRS,
  landingCommit: { ...STR, description: '12-char SHA that introduced it' },
  reach: { ...STR, description: 'how a user gets to it in the web client, or which client behaviour it alters' },
  replacement: { ...STR, description: 'removals only: what does this job upstream now, or "nothing"' },
  evidence: STR,
}, ['id', 'title', 'area', 'kind', 'breaking', 'upstreamPaths', 'evidence'])

const FINDING_RULES = `Findings:
- One finding per thing a user or client would notice, not per file. kind=feature for anything a user can
  newly do or see; name the feature the way the web client does.
- A "refactor" that moves work from the server into client/src or packages/chat is a change: the web
  client now does something the app doesn't.
- For a removal, find what replaced it and say so in replacement.
- kind=fix for a web-client bug fix whose logic the app also has.`

phase('Sweep')

const sweep = (s, ph) => must(`${CONTEXT}

${SCOPE}

${LENS}

You read one shard of the range: ${s.path} (${s.count} ${s.kind}). Go through EVERY entry in it.
${s.kind === 'files' ? `Read each file's diff (batch neighbouring files into one git diff call, and read the whole output). When a
diff shows a new route, response field, permission, config key, component or menu entry, open enough of the
file at the target commit to know what it does.` : ''}${s.kind === 'strings' ? `Each entry is English text a user of the web client can now see. Find the component that shows it
(git -C upstream grep -n <key> ${A.targetCommit} -- client/src packages) and work out which feature it belongs to and
what the user can do there. Buttons, menu items, dialogs and empty states each point at a capability.` : ''}${s.kind === 'commits' ? `For each commit decide what it changes for a client, reading its diff (git -C upstream show --stat <sha>, then the
relevant files) whenever the subject doesn't settle it. Subjects understate: "refactor" and "chore" commits do
move behaviour.` : ''}

${FINDING_RULES}

Save your findings as a JSON list in ${DIR}/raw/${s.id}.json, then write ${DIR}/dispositions/${s.id}.json: {"${s.kind}": {"<entry>": {"d": KIND, "ref" or "why": "..."}}} with every
entry of the shard as a key, exactly as the shard spells it (${s.kind === 'files' ? 'the path without the count' : s.kind === 'strings' ? 'the com_ key' : 'the SHA'}). KIND is one of:
- "finding" with ref = the id(s) of your findings that cover it;
- "internal" with why = what it does and why no client can observe it;
- "cosmetic" with why = what changed on the page and that behaviour is the same;
- "excluded" with why, for something a user can see that you believe is out of scope. These are audited.
Judge each entry; never fill in a group you haven't read. If you run short, leave entries out: they are
swept again by another agent, while a guessed entry is lost for good.
Return the same findings.`,
  { label: `${ph === 'Coverage' ? 'gap' : 'sweep'}:${s.id}`, phase: ph, schema: obj({ findings: list(RAW) }) })

const LENSES = [
  ...(HAS_CONTRACT ? [{ key: 'contract', brief: `The transport contract (${A.contractState}): packages/chat/src/core/ is upstream's typed ChatTransport plus its
reference SSE parser and stream reducer. Read ${A.contractDiffPath}${A.contractState === 'introduced' ? ' and the whole directory at the target commit' : ''}. Every changed member,
result variant, request field, refusal code and protocol-version meaning is its own finding, named after
the member; so is a behaviour change in transport/, reducer.ts or steps/. Mobile side: ${TRANSPORT_ANCHORS}.` }] : []),
  { key: 'wire', brief: `Wire shapes: SSE events, run events and response bodies that changed anywhere in the range
(packages/data-provider/src/types, packages/data-schemas/src, emitters in packages/api/src and api/server). Compare with the
app's models in core/model (StreamEvent.kt, SseContentEvent.kt, ToolCall*.kt and the response classes): a field whose type changed,
became optional or changed meaning breaks the app silently.` },
  { key: 'config', brief: `Configuration that reaches clients: packages/data-provider/src/config.ts, permissions.ts, roles.ts,
librechat.example.yaml, .env.example, and whatever GET /api/config returns. Every new flag or permission guards a feature: name
the feature it guards. Mobile side: core/model StartupConfig.kt and permissions/.` },
  { key: 'security', brief: `Security and sign-in: auth controllers and middleware, token handling, permission checks, refusal codes and
status codes a client must react to.` },
  { key: 'narrative', brief: `What the maintainers say changed: release notes for every tag in the range
(gh api repos/LibreChat-AI/LibreChat/releases/tags/<tag> --jq .body) and merged pull requests
(gh pr list --repo LibreChat-AI/LibreChat --state merged --base dev --limit 400 --json number,title,body,mergedAt). Every
headline feature and every bullet under it is a finding; so is anything called breaking, removed or migrated.` },
  { key: 'entry-points', brief: `Where users go: list every route in client/src/routes, every sidebar, side-panel, settings tab, account-menu and
message/conversation menu entry at the target commit, and compare with the base commit. Each new or changed
entry point is a finding, with the screens and dialogs it opens.` },
]

const swept = await parallel([
  ...SHARDS.map((s) => () => sweep(s, 'Sweep')),
  ...(PRIOR_RAW.length ? [] : LENSES).map((l) => () => must(`${CONTEXT}

${SCOPE}

${LENS}

You are one cross-cutting lens; other agents read the range file by file. Your lens: ${l.brief}

${FINDING_RULES}
Use ids lens-${l.key}-<n>. Save your findings as a JSON list in ${DIR}/raw/lens-${l.key}.json and return the same.`,
  { label: `lens:${l.key}`, phase: 'Sweep', schema: obj({ findings: list(RAW) }) })),
])
if (swept.some((r) => !r)) throw new Error('sync-upstream-discovery: a sweep agent failed. Resume this run with resumeFromRunId.')
const raw = [...PRIOR_RAW, ...swept.flatMap((r) => r.findings)]
log(`${swept.length} readers: ${raw.length} raw findings`)

phase('Coverage')
const COVERAGE = obj({
  complete: { type: 'boolean' },
  unaccounted: obj({ files: { type: 'integer' }, strings: { type: 'integer' }, commits: { type: 'integer' } }),
  invalid: STRS,
  shards: list(obj({ id: STR, kind: oneOf('files', 'strings', 'commits'), count: { type: 'integer' }, path: STR })),
})
const coverage = (n) => must(`Run: scripts/sync-coverage.py check --dir ${DIR}
from the repo root and return its JSON output (exit 1 only means entries are left). Don't edit any file.`,
  { label: `coverage:${n}`, phase: 'Coverage', schema: COVERAGE })

let cov = await coverage(0)
for (let round = 1; !cov.complete && round <= MAX_GAP_ROUNDS; round++) {
  log(`unaccounted for: ${cov.unaccounted.files} files, ${cov.unaccounted.strings} strings, ${cov.unaccounted.commits} commits; sweeping again`)
  const again = await parallel(cov.shards.map((s) => () => sweep(s, 'Coverage')))
  if (again.some((r) => !r)) throw new Error('sync-upstream-discovery: a gap reader failed. Resume this run with resumeFromRunId.')
  raw.push(...again.flatMap((r) => r.findings))
  cov = await coverage(round)
}
// Findings files must come from one complete set of raw findings: a second run would not see the first one's.
if (!cov.complete) throw new Error(`sync-upstream-discovery: still unaccounted for after ${MAX_GAP_ROUNDS} rounds: ${JSON.stringify(cov.unaccounted)}. Launch again with the gap shards and priorRaw.`)

phase('Converge')
const FILE_SHAPE = `Each finding is a file ${DIR}/findings/<id>.json with:
  id (short kebab-case, unique), title, area (${AREAS.join(' | ')}),
  kind (feature | change | fix | removal | security), severity (breaking | additive | cosmetic),
  disposition:
    build       the app must change (the default for anything in scope)
    absorbed    the app already does ALL of it; reason names the mobile file and line
    blocked     the web client calls something no server route implements; reason has the evidence
    excluded    out of scope under SCOPE; reason says which of its three cases and the evidence
    divergence  see DIVERGENCE below
  reason (absorbed, blocked, excluded), reach (how a user gets there), replacement (removals),
  upstreamPaths [], mobilePaths [], iosMainCoverage (common-only | needs-iosmain | na),
  landingCommit (12 chars), landedDate (UTC, from:
    TZ=UTC git -C upstream log -1 --date=format-local:%Y-%m-%d --format=%cd <sha>),
  firstTargetLine (version it first ships in), gateForm ("none", or the gate expression), approach, evidence,
  sources [] (every raw finding id it covers; "gap:<id>" for one from the open-gaps list, "challenge" for one found while
    checking),
  divergence {upstream, ours, ourEvidence (file:line), options [], recommendation} when disposition is divergence.`

const DIVERGENCE = `DIVERGENCE: the user wants all of upstream and is asked about nothing else, so this disposition is rare. Use it only
when building upstream's version would change or remove something Switchboard does differently ON PURPOSE, or
when it can't exist on a phone as it does on the web and the ways to adapt it differ in what the user gets:
- the app has its own version of the feature (say which, with file:line), and both can't simply coexist;
- a platform rule or a project rule in CLAUDE.md or a module CLAUDE.md forbids upstream's way.
It is NOT a divergence that something is big, optional, admin-gated, missing in the app, laid out differently on a
phone, or needs an ordinary design choice. Those are disposition build: pick the closest match to the web
client that fits the app's existing patterns and say so in approach.`

const INDEX = obj({
  id: STR, title: STR, area: oneOf(...AREAS), kind: oneOf('feature', 'change', 'fix', 'removal', 'security'),
  severity: oneOf('breaking', 'additive', 'cosmetic'),
  disposition: oneOf('build', 'divergence', 'absorbed', 'blocked', 'excluded'),
  gist: { ...STR, description: 'one line: what changes for the user' },
}, ['id', 'title', 'area', 'kind', 'severity', 'disposition', 'gist'])

const GATES = `Version gates: read core/common/src/commonMain/.../BackendVersion.kt and VERSION_GATES.md. Target mode is ${A.targetMode}
(${A.baseVersion || '?'}, anchor ${A.anchorTag || '?'}): release and rc targets use isCompatibleOrNewer(version, "<first line carrying it, usually the
rc1>"); a partial target uses supportsFeature(detected, "<next rc line>", landedDate="<landedDate>").`

const chunks = []
for (const area of AREAS) {
  const mine = raw.filter((f) => f.area === area)
  for (let i = 0; i < mine.length; i += 35) chunks.push({ area, part: 1 + i / 35, raw: mine.slice(i, i + 35) })
}
const converged = await parallel(chunks.map((c) => () => must(`${CONTEXT}

${SCOPE}

${LENS}

Converge these raw findings for the area "${c.area}" into finished findings.
RAW: ${JSON.stringify(c.raw)}
Entries with only an id, area and title are in full in ${DIR}/raw/ (grep for the id).
Start every finding id with "${c.area}-${c.part}-": other agents write to the same directory.

1. Merge the ones that describe the same change. Keep every distinct one: nothing may disappear, and two
   features are never folded into a "misc" or "other surfaces" finding. Every raw id ends up in some sources list.
2. Compare each with the mobile code by reading it (core/network *Api.kt and inlined paths in core/data for routes;
   core/model for shapes and StartupConfig.kt for flags; feature/* and feature/*/ui for screens; both platforms' source
   sets). The mapping files in ${A.skillDir}/reference/ are hints and partly out of date: grep before you believe them.
   "The model has the field" is not absorbed when nothing reads it.
3. Check ${A.skillDir}/reference/upstream-backend-gaps.md for features with no backend, and re-check that this is still true.
4. ${GATES}
5. Write the files, then return their index.

${FILE_SHAPE}

${DIVERGENCE}`,
  { label: `converge:${c.area}${c.part > 1 ? `-${c.part}` : ''}`, phase: 'Converge', schema: obj({ findings: list(INDEX) }) })))
if (converged.some((r) => !r)) throw new Error('sync-upstream-discovery: a converge agent failed. Resume this run with resumeFromRunId.')
let index = converged.flatMap((r) => r.findings)

if (OPEN_GAPS.length) {
  const carried = await must(`${CONTEXT}

${SCOPE}

Earlier syncs left these upstream changes unbuilt. A sync only diffs from the last pin, so this list is the only
thing that brings them back. For each entry, check the app today and upstream at ${A.targetCommit}:
${JSON.stringify(OPEN_GAPS)}
Findings of this run so far: ${JSON.stringify(index.map((f) => [f.id, f.title]))}

- Built since: record it as absorbed, with the mobile evidence.
- Covered by a finding of this run: skip it (add the gap's id to that file's sources).
- Otherwise write a finding, using what upstream has NOW, not the old description. An entry that bundles several
  features becomes one finding per feature. An old "web-only" or "deferred" label carries no weight.
An entry with decidedBy "user" keeps the user's decision: record it as excluded with that reason, unless upstream
has since changed what the decision was about.

${FILE_SHAPE}

${DIVERGENCE}

${GATES}
Start every finding id with "gap-". Return the index of the files you wrote.`,
    { label: 'carry-over', phase: 'Converge', schema: obj({ findings: list(INDEX) }) })
  index = index.concat(carried.findings)
}

phase('Merge')
const merged = await must(`${CONTEXT}

These findings were written per area, so the same upstream change can appear twice. Find the duplicates:
${JSON.stringify(index.map((f) => ({ id: f.id, title: f.title, area: f.area, kind: f.kind, disposition: f.disposition, gist: f.gist })))}
Open the files in ${DIR}/findings/ when titles leave doubt. Only the same change counts as a duplicate; related features stay separate.
For each group keep the fuller one, move anything the others add into it (sources, paths, evidence, and the
stronger disposition: build beats absorbed or excluded), and delete the other files. Return the ids you deleted.
If two different findings share an id, rename one (file name and id) and list it in renamed.`,
  { label: 'merge', phase: 'Merge', schema: obj({ deleted: STRS, renamed: list(obj({ from: STR, to: STR, title: STR })) }) })
const gone = new Set(merged.deleted)
index = index.filter((f) => !gone.has(f.id)).map((f) => {
  const r = merged.renamed.find((x) => x.from === f.id && x.title === f.title)
  return r ? { ...f, id: r.to } : f
})
log(`${raw.length} raw -> ${index.length} findings`)

// ---------- challenge first, so that what it overturns gets a deep dive too ----------
phase('Challenge')
const VERDICTS = obj({ overturned: list(obj({ id: STR, disposition: oneOf('build', 'divergence', 'absorbed', 'blocked', 'excluded'), kind: oneOf('feature', 'change', 'fix', 'removal', 'security'), why: STR })), added: list(INDEX) })
const challenge = (key, items, brief) => !items.length ? { overturned: [], added: [] } : must(`${CONTEXT}

${SCOPE}

${brief}
FINDINGS: ${JSON.stringify(items)}
Read each file in ${DIR}/findings/ and the code it cites. When you overturn one, update its file (disposition, reason, approach,
gateForm, and the fields its new disposition needs). Start new ids with "ch-${key}-". When one bundles several features, split it: edit the file down to one and
write a new file for each of the others, returned in added.

${FILE_SHAPE}

${DIVERGENCE}`, { label: `challenge:${key}`, phase: 'Challenge', schema: VERDICTS })
const by = (d) => index.filter((f) => f.disposition === d).map((f) => ({ id: f.id, title: f.title }))
const split = (items, n) => items.length <= n ? [items] : Array.from({ length: Math.ceil(items.length / n) }, (_, i) => items.slice(i * n, (i + 1) * n))

const challenged = await parallel([
  () => challenge('exclusions', [...by('excluded'), ...by('blocked')], `These were judged out of scope, or blocked for lack of a backend. Try to prove each judgement WRONG: find the screen, menu,
setting or response through which a signed-in user of the web client meets it (any role), or the route that now implements it.`),
  () => must(`${CONTEXT}

${SCOPE}

While reading the range, agents marked entries as not needing a finding. Their notes are in ${DIR}/dispositions/*.json.
Audit them with python3 one-liners rather than reading the files whole:
1. every "excluded" entry: is it really out of scope?
2. every "internal" or "cosmetic" entry under client/src, packages/chat/src, packages/client/src, api/server/routes, api/server/controllers and
   packages/data-provider/src: does the reason hold? Open the diff of any whose reason is vague, generic or repeated across files.
3. every UI string not marked "finding".
For each one that a user or client can observe, extend the finding that covers it, or write a new one.
Findings so far: ${JSON.stringify(index.map((f) => [f.id, f.title]))}

${FILE_SHAPE}

${DIVERGENCE}

${GATES}
Start new ids with "ch-disp-". Return new findings in added; overturned is for existing findings whose disposition you changed.`,
  { label: 'challenge:dispositions', phase: 'Challenge', schema: VERDICTS }),
  ...split(by('absorbed'), 25).map((items, i) => () => challenge(`absorbed-${i + 1}`, items, `These were judged already in the app. Try to prove each judgement WRONG by reading the mobile code: a field that is decoded but never
used, a screen that covers part of the feature, one platform only, an old route or shape, a missing gate.`)),
  () => challenge('divergences', by('divergence'), `The user has asked to be consulted ONLY where Switchboard and upstream truly differ. Each of these would become a question. Overturn to
build every one that doesn't meet DIVERGENCE below; for the ones that stay, make sure ours and ourEvidence are true, the options are
real alternatives in plain words, and upstream's behaviour is among them.`),
])
if (challenged.some((c) => !c)) throw new Error('sync-upstream-discovery: a challenge agent failed. Resume this run with resumeFromRunId.')
for (const c of challenged) {
  for (const o of c.overturned) {
    const f = index.find((x) => x.id === o.id)
    if (f) { f.disposition = o.disposition; f.kind = o.kind }
  }
  for (const f of c.added) if (!index.some((x) => x.id === f.id)) index.push(f)
}
log(`challenge: ${challenged.reduce((n, c) => n + c.overturned.length, 0)} overturned, ${challenged.reduce((n, c) => n + c.added.length, 0)} added`)

phase('Deep dive')
const features = index.filter((f) => f.kind === 'feature' && (f.disposition === 'build' || f.disposition === 'divergence'))
const deep = await parallel(features.map((f) => () => must(`${CONTEXT}

${SCOPE}

Break one upstream feature into everything a user can do with it, so that nobody builds half of it.
Feature: ${f.title}. File: ${DIR}/findings/${f.id}.json.

Start from the web client at the target commit, not from the diff: open the feature's screens, dialogs, menus, settings and
hooks, its strings (client/src/locales/en/translation.json), its routes and permissions, and list every capability: each action,
filter, state the user sees (empty, loading, refused, expired, limit reached), each choice and who may make it, and what
other parts of the app link to it. Sharing, copying, renaming, deleting, expiry, permissions and notifications are the ones
that get forgotten; look for each on purpose.

Then read the app's code and set for each: status "exists" (with mobileEvidence file:line), "partial" or "missing".
Add to the finding's file:
  capabilities: [{id: "<finding id>.<n>", does, webEvidence (file:line), endpoint, status, mobileEvidence}]
and correct approach, mobilePaths, upstreamPaths and gateForm with what you learned. If every capability exists, set disposition to
absorbed with a reason.
Return the counts and the disposition.`,
  { label: `deep:${f.id}`, phase: 'Deep dive', schema: obj({ total: { type: 'integer' }, missing: { type: 'integer' }, disposition: oneOf('build', 'divergence', 'absorbed') }) })
  .then((r) => ({ id: f.id, ...r }))))
if (deep.some((r) => !r)) throw new Error('sync-upstream-discovery: a deep-dive agent failed. Resume this run with resumeFromRunId.')
for (const d of deep) index.find((x) => x.id === d.id).disposition = d.disposition

phase('Report')
const REPORT = obj({ valid: { type: 'boolean' }, reportPath: STR, counts: { type: 'object' }, problems: STR,
  findings: list(obj({ id: STR, title: STR, area: oneOf(...AREAS), kind: STR, severity: STR, disposition: STR, capabilities: { type: 'integer' } })),
  divergences: list(obj({ id: STR, title: STR, upstream: STR, ours: STR, ourEvidence: STR, options: STRS, recommendation: STR })) },
['valid', 'findings', 'divergences'])
const report = await must(`${CONTEXT}

Run: scripts/sync-coverage.py report --dir ${DIR} --out ${A.reportPath}
It validates every file in ${DIR}/findings/. Fix the files it lists as invalid by looking up the missing facts (never by
inventing a value, and never by deleting a finding or changing its disposition). lostRaw lists raw findings that no finding covers:
read each in ${DIR}/raw/, then add its id to the sources of a finding that really covers it, or write the missing finding (id prefix
"lost-"). Run it again until it is valid. For a finding you wrote:
${FILE_SHAPE}
Then return, from ${DIR}/findings.json (use python3 to extract, don't retype from memory): every finding's index line with its number of
capabilities, and every finding with disposition "divergence" in full.`,
  { label: 'report', phase: 'Report', schema: REPORT })
const missing = index.filter((f) => !report.findings.some((x) => x.id === f.id)).map((f) => f.id)
if (missing.length) log(`in the run's index but not in the report: ${missing.join(', ')}`)

return {
  mode: A.mode,
  range: RANGE,
  coverageComplete: cov.complete,
  reportValid: report.valid,
  findings: report.findings,
  divergences: report.divergences,
  missingFromReport: missing,
  reportPath: A.reportPath,
  findingsDir: `${DIR}/findings`,
}
