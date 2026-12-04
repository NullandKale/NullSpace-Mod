"""Inventory individual Java test cases without treating assertion counts as proof.

The JSON inventory is working evidence, not an approval ledger. A case remains
unreviewed until its behavior and counterexample are recorded explicitly.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCES = ("src/test/java", "src/gametest/java", "src/compat/java")


def mask_java(text: str) -> str:
    pattern = r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//[^\n]*|/\*[\s\S]*?\*/'
    return re.sub(pattern, lambda m: re.sub(r"[^\n]", " ", m[0]), text)


def closing(mask: str, start: int, left="{", right="}") -> int:
    depth = 0
    for i in range(start, len(mask)):
        if mask[i] == left:
            depth += 1
        elif mask[i] == right:
            depth -= 1
            if depth == 0:
                return i + 1
    raise ValueError(f"Unclosed {left} at {start}")


def inventory(include_review=False) -> list[dict]:
    cases = []
    for directory in (*SOURCES, *(('src/review/java',) if include_review else ())):
        for path in sorted((ROOT / directory).rglob("*.java")):
            source = path.read_text(encoding="utf-8-sig")
            masked = mask_java(source)
            package = re.search(r"\bpackage\s+([\w.]+);", masked)
            if package is None:
                continue
            class_name = package[1] + "." + path.stem
            lane = "unit" if directory == SOURCES[0] else "compat" if directory == SOURCES[2] else "review-native" if directory == 'src/review/java' else "native"
            starts = []
            if lane == "unit":
                starts = list(re.finditer(r"@(?:org\.junit\.jupiter\.(?:api|params)\.)?(Test|ParameterizedTest|RepeatedTest|TestFactory)\b", masked))
            else:
                starts = list(re.finditer(r"@GameTest\b", masked))
            for match in starts:
                declaration = re.search(r"\b(?:public\s+)?(?:static\s+)?(?:void|Stream\s*<[^>]+>|Collection\s*<[^>]+>)\s+(\w+)\s*\(", masked[match.end():])
                if declaration is None:
                    raise ValueError(f"No test method after {path}:{match.start()}")
                method_start = match.end() + declaration.start()
                body_start = masked.find("{", match.end() + declaration.end())
                end = closing(masked, body_start)
                cases.append(case(path, class_name, lane, declaration[1], source, match.start(), body_start, end))
            # The queued adapter invokes registered test entrypoints. Counting its
            # runTest as another case would count the harness as a regression.
            if class_name.endswith(".testing.QueuedClientTests"):
                continue
            if "FabricClientGameTest" in masked and re.search(r"\bimplements\b[^\{]*FabricClientGameTest", masked):
                for match in re.finditer(r"\bvoid\s+(runTest)\s*\(", masked):
                    body_start = masked.find("{", match.end())
                    cases.append(case(path, class_name, "review-client" if lane == "review-native" else "client", match[1], source, match.start(), body_start, closing(masked, body_start)))
    ids = [c["id"] for c in cases]
    if len(ids) != len(set(ids)):
        raise ValueError("Duplicate test ids")
    return cases


def case(path, class_name, lane, method, source, start, body_start, end):
    return {
        "id": class_name + "#" + method,
        "source": path.relative_to(ROOT).as_posix(),
        "lane": lane,
        "method": method,
        "line": source.count("\n", 0, start) + 1,
        "source_sha256": hashlib.sha256(source.encode()).hexdigest(),
        "annotations": source[start:body_start].strip(),
        "manual_only": bool(re.search(r"manualOnly\s*=\s*true", source[start:body_start])),
        "body": source[body_start:end],
        "review": "pending",
    }


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", default="build/test-audit/inventory.json")
    parser.add_argument("--lane")
    parser.add_argument("--show", help="Regex selecting source files to read, with imports/blank lines omitted")
    parser.add_argument("--batch", help="Read a numbered compact source batch, e.g. unit:0")
    parser.add_argument("--include-review", action="store_true", help="Also inventory explicit diagnostic/review tools; they are never default regressions")
    parser.add_argument("--obligations", help="Write exact oracle calls and their test-helper paths for manual review; this does not approve cases")
    parser.add_argument("--check-ledger", help="Reject missing or stale case reviews against a saved CSV ledger")
    args = parser.parse_args()
    cases = inventory(args.include_review)
    if args.check_ledger:
        with (ROOT / args.check_ledger).open(encoding='utf-8-sig', newline='') as stream:
            rows = list(csv.DictReader(stream))
        reviewed = {r['id']: r for r in rows}
        problems = []
        for item in oracle_obligations(cases):
            row = reviewed.get(item['id'])
            if row is None:
                problems.append('Missing case: ' + item['id'])
            elif row.get('review_sha256') != item['review_sha256']:
                problems.append('Changed case or helper: ' + item['id'])
            elif row.get('decision') not in ('retain', 'strengthened', 'unit-migration', 'manual-process-driver', 'review-tool'):
                problems.append('No current verdict: ' + item['id'])
        if problems:
            raise SystemExit('\n'.join(problems))
        print(f"All {len(cases)} declared cases match the saved source reviews; this is not a runtime or mutation result")
        return
    if args.obligations:
        target = ROOT / args.obligations
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(oracle_obligations(cases), indent=2), encoding="utf-8")
        print(f"Wrote {len(cases)} case obligations to {target}; no review verdicts inferred")
        return
    if args.batch:
        lane, number = args.batch.split(":")
        batches = []
        current = ""
        pattern = r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//[^\n]*|/\*[\s\S]*?\*/'
        for path in sorted({c["source"] for c in cases if c["lane"] == lane and (not args.show or re.search(args.show, c["source"]))}):
            text = (ROOT / path).read_text(encoding="utf-8-sig")
            text = re.sub(pattern, lambda m: re.sub(r"[^\n]", " ", m[0]) if m[0].startswith(("//", "/*")) else m[0], text)
            header = "\n=== " + path + " ===\n"
            current += header
            for line, text in enumerate(text.splitlines(), 1):
                if not text.strip() or text.startswith(("import ", "package ")) or text.strip() in ("{", "}", "});", ");"):
                    continue
                entry = f"{line}: {text.strip()}\n"
                if len(current) + len(entry) > 21000:
                    batches.append(current)
                    current = header + "(continued)\n"
                current += entry
        if current:
            batches.append(current)
        if number == "save":
            directory = ROOT / "build/test-audit/read-original" / lane
            directory.mkdir(parents=True, exist_ok=True)
            for i, batch in enumerate(batches):
                (directory / f"{i:02}.txt").write_text(batch, encoding="utf-8")
            print(f"Saved {len(batches)} batches to {directory}")
            return
        print(f"BATCH {lane}:{number}, total {len(batches)} batches")
        print(batches[int(number)])
    elif args.show:
        paths = sorted({c["source"] for c in cases if (not args.lane or c["lane"] == args.lane) and re.search(args.show, c["source"])})
        for path in paths:
            print("\n=== " + path + " ===")
            for line, text in enumerate((ROOT / path).read_text(encoding="utf-8-sig").splitlines(), 1):
                if text.strip() and not text.startswith(("import ", "package ")):
                    print(f"{line}: {text}")
    else:
        target = ROOT / args.output
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(cases, indent=2), encoding="utf-8")
        print(json.dumps({"cases": len(cases), "classes": len({c['source'] for c in cases}), "lanes": Counter(c["lane"] for c in cases), "output": str(target)}, indent=2))


def oracle_obligations(cases):
    """Expose concrete checks, following local test helpers, without equating coverage with proof.

    This is a source navigation index. Dynamic dispatch and arbitrary method
    references still need human inspection. New or changed sources have no
    automatic review verdict, irrespective of their assertion count.
    """
    methods = {}
    by_source = {}
    # Helpers without annotations matter as much as the declared methods.
    for directory in (*SOURCES, 'src/review/java'):
        for path in sorted((ROOT / directory).rglob('*.java')):
            source = path.read_text(encoding='utf-8-sig')
            masked = mask_java(source)
            relative = path.relative_to(ROOT).as_posix()
            # Java method declarations, including generic return types; exclude
            # calls and control statements by anchoring at declaration modifiers.
            pattern = r'(?m)^\s*(?:(?:public|private|protected|static|final|synchronized|abstract)\s+)*(?:<[^;{}]+>\s+)?(?:[\w.$]+(?:\s*<[^;{}]+>)?(?:\[\])?)\s+(\w+)\s*\([^;{}]*\)(?:\s*throws\s+[\w., ]+)?\s*\{'
            for match in re.finditer(pattern, masked):
                if match[1] in ('if', 'while', 'for', 'switch', 'catch'):
                    continue
                start = masked.rfind('{', match.start(), match.end())
                end = closing(masked, start)
                item = {'source': relative, 'class': path.stem, 'method': match[1], 'start': start, 'body': source[start:end], 'text': source}
                methods.setdefault((path.stem, match[1]), []).append(item)
                by_source.setdefault(relative, []).append(item)

    def checks(item):
        body, offset = item['body'], item['start']
        masked = mask_java(body)
        result = []
        # Include project assertion adapters such as check()/rejected(), whose
        # implementation and arguments are visible in the helper path below.
        for match in re.finditer(r'\b(assert\w*|fail|check|rejected|rejects|expect\w*)\s*\(', masked):
            start = masked.find('(', match.start())
            try:
                end = closing(masked, start, '(', ')')
            except ValueError:
                continue
            result.append({'source': item['source'], 'line': item['text'].count('\n', 0, offset + match.start()) + 1, 'check': re.sub(r'\s+', ' ', body[match.start():end]).strip()})
        # Graphical tests usually throw an AssertionError under a bad-result if.
        for match in re.finditer(r'throw\s+new\s+AssertionError\s*\(', masked):
            start = masked.find('(', match.start())
            end = closing(masked, start, '(', ')')
            prior = masked.rfind('if', 0, match.start())
            condition = ''
            if prior >= 0 and match.start() - prior < 1500:
                paren = masked.find('(', prior)
                if paren >= 0:
                    condition = re.sub(r'\s+', ' ', body[prior:closing(masked, paren, '(', ')')]).strip()
            result.append({'source': item['source'], 'line': item['text'].count('\n', 0, offset + match.start()) + 1, 'check': condition + ' => ' + re.sub(r'\s+', ' ', body[match.start():end]).strip()})
        # A successful wait is itself an oracle: its timeout must fail. Record
        # the complete predicate rather than calling a screenshot proof.
        for match in re.finditer(r'\b(?:ClientWaits|TestWaits)\.(?:waitFor|until|onDone|onPhase)\s*\(', masked):
            start = masked.find('(', match.start())
            end = closing(masked, start, '(', ')')
            result.append({'source': item['source'], 'line': item['text'].count('\n', 0, offset + match.start()) + 1, 'check': re.sub(r'\s+', ' ', body[match.start():end]).strip()})
        return result

    result = []
    for case in cases:
        origin = next((item for item in by_source.get(case['source'], []) if item['method'] == case['method']), None)
        if origin is None:
            raise ValueError(f"No declaration for {case['id']}")
        visited, pending, paths, oracles, dependencies = set(), [(origin, [])], [], [], {}
        while pending:
            item, path = pending.pop()
            key = (item['source'], item['start'])
            if key in visited:
                continue
            visited.add(key)
            dependencies[item['source']] = hashlib.sha256(item['text'].encode()).hexdigest()
            found = checks(item)
            oracles.extend(found)
            if found:
                paths.append(' -> '.join((*path, item['class'] + '#' + item['method'])))
            masked = mask_java(item['body'])
            for call in re.finditer(r'(?:(\b\w+)\s*\.\s*)?\b(\w+)\s*\(', masked):
                owner, method = call.groups()
                if owner is None:
                    owner = item['class']
                for helper in methods.get((owner, method), []):
                    if helper['source'] == item['source'] or owner != item['class']:
                        pending.append((helper, [*path, item['class'] + '#' + item['method']]))
        unique = {(o['source'], o['line'], o['check']): o for o in oracles}
        evidence = {'fixture_and_action': case['body'], 'oracle_paths': paths, 'oracles': list(unique.values()), 'test_helper_sources': dependencies}
        digest = hashlib.sha256(json.dumps(evidence, sort_keys=True).encode()).hexdigest()
        result.append({k: v for k, v in case.items() if k != 'body'} | evidence | {'review_sha256': digest, 'review': 'pending'})
    return result


if __name__ == "__main__":
    main()
