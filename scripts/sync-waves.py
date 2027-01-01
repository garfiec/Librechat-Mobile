#!/usr/bin/env python3
"""Wave planner for /sync-upstream: turns discovery's findings into builds of one PR each.

    scripts/sync-waves.py mirrors --from BASE --to TARGET --mirrors FILE --findings DIR
        writes one finding per Kotlin file holding a drifted copied constant. FILE is the output of
        check-mirrors.py --diff. Rows whose Kotlin side is scripts/web-assets.json are only listed:
        /update-web-assets handles those
    scripts/sync-waves.py plan --findings DIR --out DIR [--together FILE] [--max-groups N]
        writes OUT/waves.json: [{wave, groups, capabilities, items}], items as
        sync-upstream-implement.js takes them. Breaking findings come first, then whole areas.
        --together is {"name": ["finding id", ...]}: a feature spread over areas, kept in one wave
    scripts/sync-waves.py ledger --waves FILE --done N [--also N,N] --since SHA8 [--ledger FILE]
        makes open-gaps.json list every finding of the waves after N, and drops those of the earlier
        ones. --also names later waves that are built too, when waves were built side by side. Entries it didn't write itself are left alone

Exit status: 0 done, 2 bad input.
"""

from __future__ import annotations

import argparse
import collections
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LEDGER = ROOT / ".claude/skills/sync-upstream/reference/open-gaps.json"
VENDORED = "scripts/web-assets.json"

# Same limits as sync-upstream-implement.js, which cuts a wave into these groups.
MAX_GROUP_ITEMS = 6
MAX_GROUP_CAPABILITIES = 15


def die(msg: str) -> None:
    print(msg, file=sys.stderr)
    sys.exit(2)


def dump(path: Path, data: object) -> None:
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n")


def load_findings(folder: str) -> dict[str, dict]:
    found = {}
    for p in sorted(Path(folder).glob("*.json")):
        f = json.loads(p.read_text())
        found[f["id"]] = f
    if not found:
        die(f"no findings in {folder}")
    return found


# --- mirrors


def drifted(text: str) -> dict[str, str]:
    return {m[2]: m[1] for m in re.finditer(r"^ {1,2}(DRIFT|\?\?) +([a-z0-9-]+)$", text, re.M)}


def area_of(path: str, findings: list[dict]) -> str:
    """The area most findings give to this file, else to the nearest folder any finding touches."""
    where = str(path)
    while where:
        votes = collections.Counter(f["area"] for f in findings for m in f.get("mobilePaths") or []
                                    if m == where or m.startswith(where + "/"))
        if votes:
            return votes.most_common(1)[0][0]
        where = os.path.dirname(where)
    return "chat"


def last_change(upstream: Path, base: str, target: str, paths: list[str]) -> tuple[str, str]:
    def log(*args: str) -> str:
        r = subprocess.run(["git", "-C", str(upstream), "log", "-1", "--format=%h %cd", "--abbrev=12",
                            "--date=format-local:%Y-%m-%d", *args],
                           capture_output=True, text=True, env={**os.environ, "TZ": "UTC"})
        if r.returncode:
            die(r.stderr.strip())
        return r.stdout.strip()
    sha, date = (log(f"{base}..{target}", "--", *paths) or log(target)).split()
    return sha, date


def mirrors(args: argparse.Namespace) -> int:
    registry = {e["id"]: e for e in json.loads((ROOT / "scripts/mirrors.json").read_text())["entries"]}
    folder, status = Path(args.findings), drifted(Path(args.mirrors).read_text())
    others = [f for f in load_findings(args.findings).values() if not f["id"].startswith("mirror-")]
    by_file, vendored = collections.defaultdict(list), []
    for i in status:
        if i not in registry:
            die(f"{i} is not in scripts/mirrors.json")
        kotlin = registry[i]["kotlin"]["file"]
        if kotlin == VENDORED:
            vendored.append(i)
        else:
            by_file[kotlin].append(i)
    names = collections.Counter(Path(k).stem for k in by_file)
    for kotlin, ids in by_file.items():
        stem = Path(kotlin).stem
        name = stem if names[stem] == 1 else f"{Path(kotlin).parent.name}-{stem}"
        fid = "mirror-" + re.sub(r"[^a-z0-9]+", "-", re.sub(r"(?<=[a-z0-9])(?=[A-Z])", "-", name).lower())
        paths = sorted({registry[i]["upstream"]["file"] for i in ids})
        sha, date = last_change(args.upstream, args.rev_from, args.rev_to, paths)
        approach = (
            f"For each entry in sources, read it in scripts/mirrors.json (what is copied, why, other Kotlin places) and "
            f"its part of {Path(args.mirrors).resolve()} (search for the entry's name). Bring the Kotlin copy to the "
            "target's behaviour and update its test. An earlier finding may have done part or all of it, and some diffs "
            "are only reformatting or a neighbouring line: then change nothing and say so. Where old and new servers need "
            "different values, gate on the version.")
        if any(status[i] == "??" for i in ids):
            approach += (" An entry marked ?? was not found: upstream renamed, moved or deleted the symbol. Find what "
                         "replaced it, fix the entry in scripts/mirrors.json, then reconcile the Kotlin side.")
        dump(folder / f"{fid}.json", {
            "id": fid, "title": f"Reconcile copied upstream values in {stem} ({', '.join(ids)})",
            "area": area_of(kotlin, others), "kind": "change", "severity": "additive", "disposition": "build",
            "reach": "The server never sends this value; a stale copy makes the app decide wrongly without an error.",
            "upstreamPaths": paths, "mobilePaths": [kotlin], "landingCommit": sha, "landedDate": date, "gateForm": "none",
            "approach": f"{approach} Status: {', '.join(f'{i}={status[i]}' for i in ids)}.",
            "evidence": "scripts/check-mirrors.py", "sources": [f"mirror:{i}" for i in ids]})
    print(json.dumps({"findings": len(by_file), "entries": sum(map(len, by_file.values())),
                      "forUpdateWebAssets": vendored}, indent=1))
    return 0


# --- plan


def as_item(f: dict) -> dict:
    missing = [c.get("id") for c in f.get("capabilities") or [] if c.get("status") != "exists"]
    return {"id": f["id"], "title": f["title"], "area": f["area"], "kind": f["kind"],
            "capabilities": len(missing), "missing": missing}


def groups(items: list[dict]) -> list[list[dict]]:
    out = []
    for area in dict.fromkeys(i["area"] for i in items):
        cur, size = None, 0
        for i in (x for x in items if x["area"] == area):
            n = max(1, i["capabilities"])
            if cur is None or len(cur) >= MAX_GROUP_ITEMS or size + n > MAX_GROUP_CAPABILITIES:
                cur, size = [], 0
                out.append(cur)
            cur.append(i)
            size += n
    return out


def make_waves(findings: dict[str, dict], together: dict[str, list[str]], limit: int) -> list[list[dict]]:
    todo = {i: f for i, f in findings.items() if f["disposition"] in ("build", "divergence")}
    cluster = {}
    for name, ids in together.items():
        for i in ids:
            if i not in todo:
                die(f"--together {name}: {i} is not a finding to build")
            if i in cluster:
                die(f"--together: {i} is in both {cluster[i]} and {name}")
            cluster[i] = name
    # A copied constant goes after its area's findings, which may already have changed it.
    order = sorted(todo, key=lambda i: (i.startswith("mirror-"), i))
    first = [as_item(todo[i]) for i in order if todo[i]["severity"] == "breaking" and i not in cluster]
    taken = {i["id"] for i in first}
    blocks = collections.defaultdict(list)
    for i in order:
        if i not in taken:
            blocks[("together", cluster[i]) if i in cluster else ("area", todo[i]["area"])].append(as_item(todo[i]))

    waves: list[list[dict]] = []

    def place(block: list[dict], reuse: bool) -> None:
        if reuse:
            for w in waves:
                if len(groups(w + block)) <= limit:
                    w.extend(block)
                    return
        waves.append([])
        for part in groups(block):
            if waves[-1] and len(groups(waves[-1] + part)) > limit:
                waves.append([])
            waves[-1].extend(part)

    if first:
        place(first, reuse=False)
    def order_key(block: list[dict]) -> tuple[bool, int]:
        return all(todo[i["id"]]["severity"] != "breaking" for i in block), -len(groups(block))

    for block in sorted(blocks.values(), key=order_key):
        place(block, reuse=True)
    # A few leftover groups aren't worth a device test and a PR of their own.
    if len(waves) > 1 and len(groups(waves[-1])) <= limit // 5:
        waves[-2].extend(waves.pop())
    return waves


def plan(args: argparse.Namespace) -> int:
    findings = load_findings(args.findings)
    together = json.loads(Path(args.together).read_text()) if args.together else {}
    waves = [{"wave": n, "groups": len(groups(w)), "capabilities": sum(i["capabilities"] for i in w), "items": w}
             for n, w in enumerate(make_waves(findings, together, args.max_groups), 1)]
    out = Path(args.out) / "waves.json"
    dump(out, waves)
    for w in waves:
        areas = collections.Counter(i["area"] for i in w["items"])
        print(f"wave {w['wave']}: {len(w['items'])} items, {w['capabilities']} capabilities, {w['groups']} groups: "
              + ", ".join(f"{a} {n}" for a, n in areas.most_common()))
    print(f"{sum(len(w['items']) for w in waves)} items, {sum(w['groups'] for w in waves)} groups -> {out}")
    return 0


# --- ledger


def pending(ledger: list[dict], waves: list[dict], done: int, since: str,
            also: frozenset[int] = frozenset()) -> list[dict]:
    kept = [e for e in ledger if "plannedWave" not in e]
    have = {e["id"] for e in kept}
    return kept + [{"id": i["id"], "title": i["title"], "since": since, "plannedWave": w["wave"],
                    "why": "In a later wave of this sync, not built yet.", "decidedBy": None}
                   for w in waves if w["wave"] > done and w["wave"] not in also for i in w["items"] if i["id"] not in have]


def ledger(args: argparse.Namespace) -> int:
    waves = json.loads(Path(args.waves).read_text())
    if not 0 <= args.done <= len(waves):
        die(f"--done {args.done}: there are {len(waves)} waves")
    also = frozenset(int(n) for n in args.also.split(",") if n)
    if not also <= {w["wave"] for w in waves}:
        die(f"--also {args.also}: there are {len(waves)} waves")
    path = Path(args.ledger)
    entries = pending(json.loads(path.read_text()), waves, args.done, args.since, also)
    dump(path, entries)
    print(f"{sum('plannedWave' in e for e in entries)} findings of later waves listed, {len(entries)} entries in all")
    return 0


def self_test() -> int:
    assert drifted("  ok    a-b\n DRIFT  c-d\n          x\n  ??    e\n") == {"c-d": "DRIFT", "e": "??"}
    known = [{"area": "files", "mobilePaths": ["feature/files/A.kt"]}, {"area": "chat", "mobilePaths": ["core/x/B.kt"]}]
    assert area_of("feature/files/A.kt", known) == "files"
    assert area_of("core/x/C.kt", known) == "chat"

    def f(i: str, area: str, caps: int = 0, **more: str) -> dict:
        return {"id": i, "title": i, "area": area, "kind": "change", "severity": "additive", "disposition": "build",
                "capabilities": [{"status": "missing"}] * caps, **more}
    found = {x["id"]: x for x in [
        f("a1", "chat", 15), f("a2", "chat", 15), f("a3", "chat", 15), f("mirror-a", "chat"), f("s1", "skills", 15),
        f("s2", "skills", 2), f("z", "files", severity="breaking"), f("gone", "files", disposition="excluded")]}
    waves = make_waves(found, {"link": ["a3", "s2"]}, 3)
    ids = [[i["id"] for i in w] for w in waves]
    assert ids[0][0] == "z", "breaking findings come first"
    assert sorted(sum(ids, [])) == ["a1", "a2", "a3", "mirror-a", "s1", "s2", "z"], "each finding to build once"
    assert any({"a3", "s2"} <= set(w) for w in ids), "a feature across areas stays in one wave"
    assert all(len(groups(w)) <= 3 for w in waves)
    assert sum(ids, []).index("a2") < sum(ids, []).index("mirror-a")

    big = {f"c{n}": f(f"c{n}", "chat", 15) for n in range(5)}
    big |= {"b": f("b", "auth", severity="breaking"), "x": f("x", "skills")}
    assert {i["id"] for i in make_waves(big, {"k": ["b", "x"]}, 5)[0]} >= {"b", "x"}, "breaking comes first in a cluster too"

    parts = f("p", "chat") | {"capabilities": [{"id": "p.1", "status": "exists"}, {"id": "p.2", "status": "partial"}]}
    assert as_item(parts)["missing"] == ["p.2"] and as_item(parts)["capabilities"] == 1

    plan_ = [{"wave": n, "items": w} for n, w in enumerate(waves, 1)]
    own = [{"id": "old", "why": "user said no"}]
    after = pending(own, plan_, 1, "abc")
    assert after[0] == own[0] and {e["id"] for e in after[1:]} == set(sum(ids[1:], []))
    assert pending(after, plan_, 1, "abc") == after
    assert pending(after, plan_, len(waves), "abc") == own
    assert pending(own, plan_, 0, "abc", frozenset(range(1, len(waves) + 1))) == own
    with tempfile.TemporaryDirectory() as tmp:
        dump(Path(tmp) / "x.json", {"id": "x"})
        assert load_findings(tmp) == {"x": {"id": "x"}}
    print("self-test ok")
    return 0


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--self-test", action="store_true")
    sub = p.add_subparsers(dest="cmd")
    a = sub.add_parser("mirrors")
    a.add_argument("--from", dest="rev_from", required=True)
    a.add_argument("--to", dest="rev_to", required=True)
    a.add_argument("--mirrors", required=True)
    a.add_argument("--findings", required=True)
    a.add_argument("--upstream", type=Path, default=ROOT / "upstream")
    a = sub.add_parser("plan")
    a.add_argument("--findings", required=True)
    a.add_argument("--out", required=True)
    a.add_argument("--together")
    a.add_argument("--max-groups", type=int, default=15)
    a = sub.add_parser("ledger")
    a.add_argument("--waves", required=True)
    a.add_argument("--done", type=int, required=True)
    a.add_argument("--also", default="")
    a.add_argument("--since", required=True, help="first 8 characters of the commit this sync goes to")
    a.add_argument("--ledger", default=str(LEDGER))
    args = p.parse_args()
    if args.self_test:
        return self_test()
    if not args.cmd:
        p.error("one of mirrors, plan, ledger or --self-test is required")
    return {"mirrors": mirrors, "plan": plan, "ledger": ledger}[args.cmd](args)


if __name__ == "__main__":
    sys.exit(main())
