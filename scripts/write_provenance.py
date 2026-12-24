#!/usr/bin/env python3
"""Write JSON provenance metadata for each GitHub Actions build/release artifact."""

import argparse
import hashlib
import json
import os
import re
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
USES_RE = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def collect_action_refs(workflow_path: Path) -> list[str]:
    if not workflow_path.exists():
        return []
    refs = []
    for line in workflow_path.read_text(encoding="utf-8").splitlines():
        m = USES_RE.match(line)
        if m:
            refs.append(m.group(1))
    return sorted(set(refs))


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--channel", required=True, choices=["ci", "beta", "stable"])
    parser.add_argument("--workflow-file", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--artifacts", nargs="*", default=[])
    args = parser.parse_args()

    version_data = json.loads((ROOT / "version.json").read_text(encoding="utf-8"))
    wf_manifest = json.loads((ROOT / "workflow-manifest.json").read_text(encoding="utf-8"))

    ch_key = args.channel if args.channel in ("beta", "stable") else version_data.get("activeChannel", "beta")
    ch_info = version_data.get(ch_key, {})

    artifacts_meta = []
    for raw_p in args.artifacts:
        p = Path(raw_p)
        if p.exists() and p.is_file():
            artifacts_meta.append({
                "path": p.as_posix(),
                "sizeBytes": p.stat().st_size,
                "sha256": sha256_file(p),
            })

    provenance = {
        "generatedAtUtc": datetime.now(timezone.utc).isoformat(),
        "workflow": {
            "file": args.workflow_file,
            "manifestVersion": wf_manifest.get("workflowVersion"),
            "runId": os.getenv("GITHUB_RUN_ID", ""),
            "runNumber": os.getenv("GITHUB_RUN_NUMBER", ""),
            "externalActions": collect_action_refs(ROOT / args.workflow_file),
        },
        "source": {
            "repository": os.getenv("GITHUB_REPOSITORY", ""),
            "commitSha": os.getenv("GITHUB_SHA", ""),
            "ref": os.getenv("GITHUB_REF", ""),
            "actor": os.getenv("GITHUB_ACTOR", ""),
        },
        "appVersion": {
            "channel": ch_key,
            "versionName": ch_info.get("versionName"),
            "versionCode": ch_info.get("versionCode"),
            "releaseTag": ch_info.get("releaseTag"),
        },
        "artifacts": artifacts_meta,
    }

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(provenance, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Wrote provenance metadata to {out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
