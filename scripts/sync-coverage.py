#!/usr/bin/env python3
"""Coverage ledger for /sync-upstream discovery.

Agents reading a large upstream range skip most of it and don't say so. This script holds the list
of everything that changed, and discovery isn't finished until each entry has a disposition:

  files    every changed source file (tests, generated files, other locales and CI are ruled out
           by the patterns in RULED_OUT, and counted)
  strings  every English UI string added or reworded: text a user of the web client can now see
  commits  every commit in the range

    scripts/sync-coverage.py plan --from BASE --to TARGET --out DIR
        writes DIR/inventory.json and DIR/shards/*.md, prints the shard list as JSON
    scripts/sync-coverage.py check --dir DIR
        reads DIR/dispositions/*.json; prints what is unaccounted for, writes it as new shards
        (DIR/shards/gap-*.md) and exits 1 if there is any
    scripts/sync-coverage.py report --dir DIR [--out FILE]
        validates DIR/findings/*.json, writes DIR/findings.json and the readable report; exits 1 if a
        finding lacks a field later stages need, or a raw finding is in no finding's sources
    scripts/sync-coverage.py raw --dir DIR
        prints id, area and title of every raw finding (to continue an unfinished sweep)
    scripts/sync-coverage.py --self-test

Readers save their raw findings as DIR/raw/<reader>.json, a list of objects with at least id, area
and title. A disposition that names a raw finding which isn't there doesn't count.

A disposition file is {"files": {PATH: D}, "strings": {KEY: D}, "commits": {SHA: D}} where D is
{"d": KIND, "ref": "finding ids" | "why": "one line"}:

  finding   covered by the raw findings named in ref
  internal  no client can observe it (needs why)
  cosmetic  web styling or layout with the same behaviour (needs why)
  excluded  a user can see it and it should not be ported (needs why; audited later)

Exit status: 0 complete, 1 incomplete, 2 bad input.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EN_STRINGS = "client/src/locales/en/translation.json"

RULED_OUT = [
    ("tests", re.compile(r"(^|/)(__tests__|__mocks__|__fixtures__|tests?|e2e|specs)/|\.(spec|test|stories)\.[a-z]+$")),
    ("other locales", re.compile(r"^client/src/locales/(?!en/)")),
    ("ci and deployment", re.compile(r"^(\.github|\.devcontainer|\.husky|helm|charts|redis-config|otel)/|(^|/)(Dockerfile[^/]*|docker-compose[^/]*)$")),
    ("lockfiles and tooling", re.compile(r"(^|/)(package-lock\.json|bun\.lockb?|tsconfig[^/]*\.json|eslint[^/]*|\.eslintrc[^/]*|jest\.config[^/]*|(rollup|vite|babel|tsdown|turbo)[^/]*\.(m?[jt]s|c?js|json))$")),
    ("docs", re.compile(r"\.(md|mdx)$")),
    ("binary assets", re.compile(r"\.(png|jpe?g|gif|webp|ico|svg|woff2?|ttf|mp[34]|wav|snap)$")),
]
KINDS = {"finding", "internal", "cosmetic", "excluded"}
AREAS = [
    "chat", "artifacts", "agents", "conversations", "projects", "files", "schedules", "skills",
    "prompts", "memories", "mcp", "marketplace", "search", "settings", "auth", "sharing",
    "insights", "notifications", "platform",
]
DISPOSITIONS = {"build", "divergence", "absorbed", "blocked", "excluded"}
REQUIRED = ["id", "title", "area", "kind", "severity", "disposition", "upstreamPaths",
            "landingCommit", "landedDate", "evidence", "sources"]


def die(msg: str) -> None:
    print(f"sync-coverage: {msg}", file=sys.stderr)
    raise SystemExit(2)


def git(upstream: Path, *args: str) -> str:
    r = subprocess.run(["git", "-C", str(upstream), *args], capture_output=True, text=True, errors="replace")
    if r.returncode:
        die(f"git {' '.join(args[:3])}: {r.stderr.strip()}")
    return r.stdout


def parse_numstat(raw: str) -> list[tuple[str, int]]:
    """`git diff --numstat -z -M` output as (new path, changed lines)."""
    out, parts, i = [], raw.split("\0"), 0
    while i < len(parts):
        if not parts[i].strip():
            i += 1
            continue
        added, deleted, path = parts[i].lstrip("\n").split("\t", 2)
        lines = 0 if added == "-" else int(added) + int(deleted)
        if path:
            out.append((path, lines))
            i += 1
        else:  # a rename: old and new path follow as their own fields
            out.append((parts[i + 2], lines))
            i += 3
    return out


def ruled_out(path: str) -> str | None:
    return next((name for name, rx in RULED_OUT if rx.search(path)), None)


def changed_strings(before: str, after: str) -> dict[str, str]:
    old, new = json.loads(before or "{}"), json.loads(after or "{}")
    return {k: v for k, v in new.items() if old.get(k) != v}


def pack(items: list[tuple[str, int]], max_items: int, max_weight: int) -> list[list[tuple[str, int]]]:
    """Consecutive runs of `items`, so neighbours in the tree are read by the same agent."""
    shards, cur, weight = [], [], 0
    for item in items:
        if cur and (len(cur) >= max_items or weight + item[1] > max_weight):
            shards.append(cur)
            cur, weight = [], 0
        cur.append(item)
        weight += item[1]
    if cur:
        shards.append(cur)
    return shards


def write_shards(out: Path, prefix: str, inv: dict, files: list[str], strings: list[str],
                 commits: list[str], limits: dict) -> list[dict]:
    shard_dir = out / "shards"
    shard_dir.mkdir(parents=True, exist_ok=True)
    made = []

    def emit(kind: str, n: int, title: str, lines: list[str], weight: int) -> None:
        sid = f"{prefix}{kind}-{n:02d}"
        path = shard_dir / f"{sid}.md"
        path.write_text(f"# {sid}: {title}\n\n" + "\n".join(lines) + "\n")
        made.append({"id": sid, "kind": kind, "count": len(lines), "lines": weight, "path": str(path.resolve())})

    weighted = [(f, inv["files"][f]) for f in sorted(files)]
    for n, s in enumerate(pack(weighted, limits["max_files"], limits["max_lines"]), 1):
        emit("files", n, "changed files (path, changed lines)", [f"- {p} ({w})" for p, w in s], sum(w for _, w in s))
    for n, s in enumerate(pack([(k, 1) for k in sorted(strings)], 120, 10**9), 1):
        emit("strings", n, "new or reworded UI strings", [f"- {k}: {json.dumps(inv['strings'][k], ensure_ascii=False)}" for k, _ in s], len(s))
    order = [c for c in inv["commits"] if c in set(commits)]
    for n, s in enumerate(pack([(c, 1) for c in order], 80, 10**9), 1):
        emit("commits", n, "commits (sha, subject)", [f"- {c} {inv['commits'][c]}" for c, _ in s], len(s))
    return made


def plan(args: argparse.Namespace) -> int:
    up, out = args.upstream, Path(args.out)
    if not (up / ".git").exists():
        die(f"{up} is not a checked-out submodule")
    rng = f"{args.rev_from}..{args.rev_to}"
    existing = list((out / "dispositions").glob("*.json")) if (out / "dispositions").is_dir() else []
    if existing or (out / "inventory.json").exists():
        die(f"{out} already holds a run; archive it or pass another --out")
    files, dropped = {}, {}
    for path, lines in parse_numstat(git(up, "diff", "--numstat", "-z", "-M", rng)):
        why = None if path == EN_STRINGS else ruled_out(path)
        if why:
            dropped[why] = dropped.get(why, 0) + 1
        elif path != EN_STRINGS:
            files[path] = lines

    def strings_at(rev: str) -> str:
        r = subprocess.run(["git", "-C", str(up), "show", f"{rev}:{EN_STRINGS}"], capture_output=True, text=True)
        return r.stdout if r.returncode == 0 else ""

    after = strings_at(args.rev_to)
    if not after:
        die(f"{EN_STRINGS} is gone at {args.rev_to}: find where upstream moved it and update EN_STRINGS")
    strings = changed_strings(strings_at(args.rev_from), after)
    commits = dict(line.split(" ", 1) for line in
                   git(up, "log", "--no-merges", "--abbrev=12", "--format=%h %s", rng).splitlines() if " " in line)
    limits = {"max_files": args.max_files, "max_lines": args.max_lines}
    inv = {"range": rng, "limits": limits, "ruledOut": dropped, "files": files, "strings": strings, "commits": commits}
    out.mkdir(parents=True, exist_ok=True)
    (out / "dispositions").mkdir(exist_ok=True)
    (out / "findings").mkdir(exist_ok=True)
    (out / "raw").mkdir(exist_ok=True)
    (out / "inventory.json").write_text(json.dumps(inv, indent=1, ensure_ascii=False))
    shards = write_shards(out, "", inv, list(files), list(strings), list(commits), limits)
    print(json.dumps({"range": rng, "files": len(files), "strings": len(strings), "commits": len(commits),
                      "ruledOut": dropped, "shards": shards}, indent=1))
    return 0


def load_raw(out: Path) -> tuple[dict[str, dict], list[str]]:
    raw, bad = {}, []
    for f in sorted((out / "raw").glob("*.json")):
        try:
            for r in json.loads(f.read_text()):
                if r["id"] in raw:
                    bad.append(f"raw/{f.name}: id {r['id']} is used twice")
                raw[r["id"]] = {"id": r["id"], "area": r["area"], "title": r["title"]}
        except (json.JSONDecodeError, KeyError, TypeError) as e:
            bad.append(f"raw/{f.name}: {type(e).__name__} {e}")
    return raw, bad


def load_dispositions(out: Path) -> tuple[dict[str, dict], list[str]]:
    got: dict[str, dict] = {"files": {}, "strings": {}, "commits": {}}
    raw, bad = load_raw(out)
    for f in sorted((out / "dispositions").glob("*.json")):
        try:
            data = json.loads(f.read_text())
        except json.JSONDecodeError as e:
            bad.append(f"{f.name}: not JSON ({e})")
            continue
        for section in got:
            for key, d in (data.get(section) or {}).items():
                need = "ref" if isinstance(d, dict) and d.get("d") == "finding" else "why"
                if not isinstance(d, dict) or d.get("d") not in KINDS or not str(d.get(need) or "").strip():
                    bad.append(f"{f.name}: {section} {key}: needs d in {sorted(KINDS)} and a non-empty {need}")
                elif need == "ref" and (gone := [i for i in re.split(r"[,\s]+", d["ref"].strip()) if i not in raw]):
                    bad.append(f"{f.name}: {section} {key}: no raw finding {', '.join(gone)}")
                else:
                    got[section][key] = d
    return got, bad


def unaccounted(inv: dict, got: dict[str, dict]) -> dict[str, list[str]]:
    return {s: [k for k in inv[s] if k not in got[s]] for s in ("files", "strings", "commits")}


def check(args: argparse.Namespace) -> int:
    out = Path(args.dir)
    if not (out / "inventory.json").exists():
        die(f"no inventory.json in {out}: run plan first")
    inv = json.loads((out / "inventory.json").read_text())
    got, bad = load_dispositions(out)
    left = unaccounted(inv, got)
    total = sum(len(v) for v in left.values())
    counts: dict[str, dict[str, int]] = {}
    for section, entries in got.items():
        for key, d in entries.items():
            if key in inv[section]:
                c = counts.setdefault(section, {})
                c[d["d"]] = c.get(d["d"], 0) + 1
    shards = []
    if total:
        rnd = 1 + max((int(m.group(1)) for p in (out / "shards").glob("gap*-*.md")
                       if (m := re.match(r"gap(\d+)-", p.name))), default=0)
        shards = write_shards(out, f"gap{rnd}-", inv, left["files"], left["strings"], left["commits"], inv["limits"])
    print(json.dumps({"complete": total == 0, "unaccounted": {k: len(v) for k, v in left.items()},
                      "invalid": bad[:40], "counts": counts, "shards": shards}, indent=1))
    return 1 if total else 0


def problems(f: dict) -> list[str]:
    out = [f"missing {k}" for k in REQUIRED if not f.get(k)]
    if f.get("area") and f["area"] not in AREAS:
        out.append(f"area {f['area']!r} is not one of {AREAS}")
    disp = f.get("disposition")
    if disp and disp not in DISPOSITIONS:
        out.append(f"disposition {disp!r} is not one of {sorted(DISPOSITIONS)}")
    if disp in ("excluded", "blocked", "absorbed") and not f.get("reason"):
        out.append(f"{disp} needs a reason")
    if disp == "divergence":
        d = f.get("divergence") or {}
        out += [f"divergence.{k} missing" for k in ("upstream", "ours", "ourEvidence", "options", "recommendation") if not d.get(k)]
    if disp in ("build", "divergence"):
        if not f.get("gateForm"):
            out.append("missing gateForm (use \"none\" when no gate is needed)")
        if f.get("kind") == "feature" and not f.get("capabilities"):
            out.append("a feature needs its capabilities list")
    if f.get("kind") == "removal" and not f.get("replacement"):
        out.append("a removal needs replacement: what took its place upstream, or \"nothing\"")
    for c in f.get("capabilities") or []:
        if not (c.get("id") and c.get("does") and c.get("webEvidence")):
            out.append(f"capability {c.get('id') or '?'} needs id, does and webEvidence")
    return out


def render(findings: list[dict], inv: dict, got: dict) -> str:
    title = {"divergence": "Needs a decision: Switchboard and upstream differ", "build": "To build",
             "blocked": "Blocked: no working backend upstream", "excluded": "Not ported, and why",
             "absorbed": "Already in the app"}
    lines = [f"# Upstream discovery: {inv['range']}", "",
             f"{len(inv['files'])} source files, {len(inv['strings'])} UI strings and {len(inv['commits'])} commits "
             f"accounted for. Ruled out by path: {inv['ruledOut']}.", ""]
    for disp in ("divergence", "build", "blocked", "excluded", "absorbed"):
        group = [f for f in findings if f["disposition"] == disp]
        if not group:
            continue
        lines += [f"## {title[disp]} ({len(group)})", ""]
        for f in sorted(group, key=lambda f: ({"breaking": 0, "additive": 1, "cosmetic": 2}.get(f["severity"], 3), f["area"], f["id"])):
            lines += [f"### {f['id']}: {f['title']}", "",
                      f"- {f['severity']} {f['kind']}, area {f['area']}; landed `{f['landingCommit']}` {f['landedDate']}; gate: {f.get('gateForm') or 'n/a'}"]
            for label, key in (("Reason", "reason"), ("Reached from", "reach"), ("Replaced by", "replacement"),
                               ("Upstream", "upstreamPaths"), ("Mobile", "mobilePaths"), ("iOS source set", "iosMainCoverage"),
                               ("Approach", "approach"), ("Evidence", "evidence")):
                if f.get(key):
                    v = f[key]
                    lines.append(f"- {label}: {', '.join(v) if isinstance(v, list) else v}")
            if f.get("divergence"):
                d = f["divergence"]
                lines += [f"- Upstream does: {d['upstream']}", f"- Switchboard does: {d['ours']} ({d['ourEvidence']})",
                          f"- Options: {'; '.join(d['options'])}", f"- Recommended: {d['recommendation']}"]
            lines += [f"  - [{c.get('status', 'missing')}] {c['id']}: {c['does']} ({c['webEvidence']})" for c in f.get("capabilities") or []]
            lines.append("")
    seen = [(s, k, d["why"]) for s in got for k, d in got[s].items() if d["d"] == "excluded"]
    if seen:
        lines += [f"## Excluded during the sweep ({len(seen)})", ""] + [f"- {s} `{k}`: {w}" for s, k, w in seen]
    return "\n".join(lines) + "\n"


def report(args: argparse.Namespace) -> int:
    out = Path(args.dir)
    inv = json.loads((out / "inventory.json").read_text())
    findings, bad, seen = [], {}, set()
    for p in sorted((out / "findings").glob("*.json")):
        try:
            f = json.loads(p.read_text())
        except json.JSONDecodeError as e:
            bad[p.name] = [f"not JSON ({e})"]
            continue
        issues = problems(f)
        if f.get("id") in seen:
            issues.append(f"duplicate id {f.get('id')}")
        if f.get("id") != p.stem:
            issues.append(f"id {f.get('id')!r} does not match the file name")
        seen.add(f.get("id"))
        if issues:
            bad[p.name] = issues
        else:
            findings.append(f)
    counts: dict[str, int] = {}
    for f in findings:
        counts[f["disposition"]] = counts.get(f["disposition"], 0) + 1
    raw, raw_bad = load_raw(out)
    sources = {s for f in findings for s in f["sources"]}
    lost = [r for r in raw.values() if r["id"] not in sources]
    valid = not (bad or raw_bad or lost)
    result = {"valid": valid, "findings": len(findings), "counts": counts, "invalid": bad, "invalidRaw": raw_bad, "lostRaw": lost}
    if valid:
        target = Path(args.out) if args.out else out / "discovery-report.md"
        (out / "findings.json").write_text(json.dumps(findings, indent=1, ensure_ascii=False))
        target.write_text(render(findings, inv, load_dispositions(out)[0]))
        result["reportPath"] = str(target.resolve())
    print(json.dumps(result, indent=1))
    return 0 if valid else 1


def raw_index(args: argparse.Namespace) -> int:
    raw, bad = load_raw(Path(args.dir))
    print(json.dumps(list(raw.values()), ensure_ascii=False))
    for b in bad:
        print(b, file=sys.stderr)
    return 1 if bad else 0


def self_test() -> int:
    raw = "3\t1\tapi/a.js\0" + "2\t2\t\0old/b.ts\0client/src/b.ts\0" + "-\t-\tclient/x.bin\0"
    assert parse_numstat(raw) == [("api/a.js", 4), ("client/src/b.ts", 4), ("client/x.bin", 0)]
    assert ruled_out("api/server/routes/insights.js") is None
    assert ruled_out("client/src/components/Insights/View.tsx") is None
    assert ruled_out("packages/api/src/agents/run.spec.ts") == "tests"
    assert ruled_out("client/src/locales/de/translation.json") == "other locales"
    assert changed_strings('{"a":"1","b":"2"}', '{"a":"1","b":"3","c":"4"}') == {"b": "3", "c": "4"}
    assert [len(s) for s in pack([("a", 5), ("b", 5), ("c", 20), ("d", 1)], 9, 10)] == [2, 1, 1]
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp)
        for d in ("dispositions", "findings", "shards", "raw"):
            (out / d).mkdir()
        inv = {"range": "a..b", "limits": {"max_files": 60, "max_lines": 6000}, "ruledOut": {},
               "files": {"api/a.js": 4, "api/b.js": 1}, "strings": {"com_x": "X"}, "commits": {"abc": "feat: x"}}
        (out / "inventory.json").write_text(json.dumps(inv))
        (out / "raw/s1.json").write_text(json.dumps([{"id": "s1-1", "area": "chat", "title": "t"}]))
        (out / "dispositions/s1.json").write_text(json.dumps({
            "files": {"api/a.js": {"d": "finding", "ref": "s1-1"}, "api/b.js": {"d": "internal", "why": " "}},
            "strings": {"com_x": {"d": "excluded", "why": "web only"}}}))
        got, bad = load_dispositions(out)
        assert unaccounted(inv, got) == {"files": ["api/b.js"], "strings": [], "commits": ["abc"]}
        assert len(bad) == 1, "a blank reason must not count as a disposition"
        (out / "raw/s1.json").unlink()
        assert unaccounted(inv, load_dispositions(out)[0])["files"] == ["api/a.js", "api/b.js"], "a ref needs its raw finding"
    ok = {"id": "x", "title": "t", "area": "chat", "kind": "change", "severity": "additive", "disposition": "build",
          "upstreamPaths": ["a"], "landingCommit": "abc", "landedDate": "2026-01-01", "evidence": "e", "sources": ["s1-1"], "gateForm": "none"}
    assert problems(ok) == []
    assert problems({**ok, "kind": "feature"}) == ["a feature needs its capabilities list"]
    assert problems({**ok, "disposition": "excluded"}) == ["excluded needs a reason"]
    assert len(problems({**ok, "disposition": "divergence"})) == 5
    assert len(problems({**ok, "kind": "removal"})) == 1
    print("self-test ok")
    return 0


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--self-test", action="store_true")
    sub = p.add_subparsers(dest="cmd")
    a = sub.add_parser("plan")
    a.add_argument("--from", dest="rev_from", required=True)
    a.add_argument("--to", dest="rev_to", required=True)
    a.add_argument("--out", required=True)
    a.add_argument("--upstream", type=Path, default=ROOT / "upstream")
    a.add_argument("--max-files", type=int, default=60)
    a.add_argument("--max-lines", type=int, default=6000)
    a = sub.add_parser("check")
    a.add_argument("--dir", required=True)
    a = sub.add_parser("raw")
    a.add_argument("--dir", required=True)
    a = sub.add_parser("report")
    a.add_argument("--dir", required=True)
    a.add_argument("--out")
    args = p.parse_args()
    if args.self_test:
        return self_test()
    if not args.cmd:
        p.error("one of plan, check, raw, report or --self-test is required")
    return {"plan": plan, "check": check, "raw": raw_index, "report": report}[args.cmd](args)


if __name__ == "__main__":
    sys.exit(main())
