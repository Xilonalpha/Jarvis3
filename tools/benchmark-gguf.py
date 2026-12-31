#!/usr/bin/env python3
"""Parse privacy-safe XilonPerf telemetry; no prompts, raw logs or device IDs exported."""
import argparse
import csv
import json
import math
import re
import sys
from pathlib import Path

FIELDS = ("request", "priority", "stage", "queue_ms", "tokenize_ms", "prefill_ms",
          "ttft_ms", "decode_ms", "total_ms", "prompt_tokens", "generated_tokens",
          "cache_hit_tokens", "tokens_per_second", "cancelled", "timeout")
RECORD = re.compile(
    r"\breq=(\d+) prio=([A-Z_]+) stage=([A-Z_]+) queue=(\d+)ms tok=(\d+)ms "
    r"prefill=(\d+)ms ttft=(\d+)ms decode=(\d+)ms total=(\d+)ms "
    r"pTok=(\d+) gTok=(\d+) kvHit=(\d+) tps=(\d+(?:\.\d+)?) "
    r"cancel=(true|false) timeout=(true|false)\b"
)

def parse(lines):
    rows = []
    for line in lines:
        match = RECORD.search(line)
        if not match:
            continue
        v = match.groups()
        values = [int(v[0]), v[1], v[2], *map(int, v[3:12]), float(v[12]),
                  v[13] == "true", v[14] == "true"]
        rows.append(dict(zip(FIELDS, values)))
    return rows

def quantile(values, q):
    data = sorted(values)
    return data[max(0, math.ceil(len(data) * q) - 1)] if data else None

def summarize(rows, label, expected):
    ok = [r for r in rows if r["stage"] == "COMPLETED" and not r["cancelled"]
          and not r["timeout"] and r["generated_tokens"] > 0 and r["ttft_ms"] > 0]
    metrics = {}
    for key in ("queue_ms", "ttft_ms", "total_ms", "tokens_per_second"):
        values = [r[key] for r in ok]
        metrics[key] = {"p50": quantile(values, .50), "p95": quantile(values, .95)}
    return {"scenario": label, "expected_trials": expected, "records": len(rows),
            "valid_completed": len(ok), "cancelled": sum(r["cancelled"] for r in rows),
            "timeouts": sum(r["timeout"] for r in rows),
            "other_or_missing_metrics": len(rows) - len(ok) - sum(
                r["cancelled"] or r["timeout"] for r in rows),
            "missing_records": max(0, expected - len(rows)),
            "sample_complete": len(rows) == expected and len(ok) == expected,
            "metrics": metrics, "method": "nearest-rank quantiles; successful measured requests only"}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--scenario", required=True, help="e.g. warm-text-rag-off")
    parser.add_argument("--expected", type=int, default=30)
    parser.add_argument("--output", type=Path, required=True, help="output filename prefix")
    args = parser.parse_args()
    if args.expected < 1:
        parser.error("--expected must be positive")
    rows = parse(sys.stdin)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.with_suffix(".csv").open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=FIELDS)
        writer.writeheader()
        writer.writerows(rows)
    report = summarize(rows, args.scenario, args.expected)
    with args.output.with_suffix(".json").open("w", encoding="utf-8") as f:
        json.dump(report, f, indent=2)
        f.write("\n")
    print(json.dumps(report, indent=2))
    return 0 if report["sample_complete"] else 2

if __name__ == "__main__":
    sys.exit(main())
