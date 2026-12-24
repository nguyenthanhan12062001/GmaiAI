#!/usr/bin/env python3
"""Validate GitHub Actions workflows, manifest separation, dependency graphs, permissions, and secrets."""

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORKFLOWS_DIR = ROOT / ".github" / "workflows"
MANIFEST_PATH = ROOT / "workflow-manifest.json"
VERSION_PATH = ROOT / "version.json"

ALLOWED_SECRETS = {
    "RELEASE_KEYSTORE_BASE64",
    "RELEASE_STORE_PASSWORD",
    "RELEASE_KEY_PASSWORD",
    "RELEASE_KEY_ALIAS",
    "GITHUB_TOKEN",
}

SECRET_REF_RE = re.compile(r"secrets\.([A-Za-z0-9_]+)")
USES_RE = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)")
PERM_BLOCK_RE = re.compile(r"^permissions:\s*(write-all|read-all)?\s*$", re.MULTILINE)


def load_yaml_safe(path: Path):
    text = path.read_text(encoding="utf-8")
    try:
        import yaml  # type: ignore
        return yaml.safe_load(text), text
    except ImportError:
        return None, text


def validate_manifest(errors: list[str]) -> dict:
    if not MANIFEST_PATH.exists():
        errors.append("Missing workflow-manifest.json at repository root.")
        return {}
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    wf_ver = str(manifest.get("workflowVersion", ""))
    prefix = str(manifest.get("tagPrefix", "wf-v"))
    if not wf_ver.startswith(prefix):
        errors.append(f"workflowVersion '{wf_ver}' must start with tagPrefix '{prefix}'.")

    if VERSION_PATH.exists():
        app_ver = json.loads(VERSION_PATH.read_text(encoding="utf-8"))
        stable_tag = str(app_ver.get("stable", {}).get("releaseTag", ""))
        beta_tag = str(app_ver.get("beta", {}).get("releaseTag", ""))
        if wf_ver in {stable_tag, beta_tag}:
            errors.append(f"workflowVersion '{wf_ver}' must NOT collide with app release tags.")
    return manifest


def validate_needs_cycles(wf_name: str, jobs: dict, errors: list[str]) -> None:
    graph: dict[str, list[str]] = {}
    for job_id, body in jobs.items():
        if not isinstance(body, dict):
            continue
        needs = body.get("needs", [])
        if isinstance(needs, str):
            needs = [needs]
        if not isinstance(needs, list):
            errors.append(f"[{wf_name}] job '{job_id}' has invalid 'needs' field.")
            continue
        for dep in needs:
            if dep not in jobs:
                errors.append(f"[{wf_name}] job '{job_id}' depends on missing job '{dep}'.")
        graph[job_id] = [str(n) for n in needs]

    visiting: set[str] = set()
    visited: set[str] = set()

    def dfs(node: str) -> None:
        if node in visiting:
            errors.append(f"[{wf_name}] cyclic job dependency detected involving '{node}'.")
            return
        if node in visited:
            return
        visiting.add(node)
        for dep in graph.get(node, []):
            dfs(dep)
        visiting.remove(node)
        visited.add(node)

    for j in graph:
        dfs(j)


def main() -> int:
    errors: list[str] = []
    warnings: list[str] = []

    manifest = validate_manifest(errors)
    if not WORKFLOWS_DIR.exists():
        errors.append("Missing .github/workflows directory.")
        print("\n".join(errors), file=sys.stderr)
        return 1

    yaml_files = sorted(WORKFLOWS_DIR.glob("*.yml")) + sorted(WORKFLOWS_DIR.glob("*.yaml"))
    if not yaml_files:
        errors.append("No workflow YAML files found in .github/workflows.")

    seen_names: dict[str, str] = {}
    manifest_files = {entry.get("file") for entry in manifest.get("workflows", [])}

    for path in yaml_files:
        rel = path.relative_to(ROOT).as_posix()
        if manifest_files and rel not in manifest_files:
            warnings.append(f"[{rel}] is not listed in workflow-manifest.json.")

        data, raw = load_yaml_safe(path)

        # Secrets audit
        for sec in sorted(set(SECRET_REF_RE.findall(raw))):
            if sec not in ALLOWED_SECRETS:
                errors.append(f"[{rel}] references undeclared secret '{sec}'.")

        # Least-privilege permissions check
        if "permissions:" not in raw:
            errors.append(f"[{rel}] missing explicit top-level 'permissions:' block.")
        elif re.search(r"^permissions:\s*write-all\s*$", raw, re.MULTILINE):
            errors.append(f"[{rel}] forbids 'permissions: write-all'.")

        # Release concurrency check
        if "release-" in path.name and "concurrency:" not in raw:
            errors.append(f"[{rel}] release workflow must declare a 'concurrency:' group.")

        # External action reference check (warn if tag-pinned instead of SHA-pinned)
        for line in raw.splitlines():
            m = USES_RE.match(line)
            if not m:
                continue
            ref = m.group(1)
            if ref.startswith("./") or ref.startswith("docker://"):
                continue
            if "@" not in ref:
                errors.append(f"[{rel}] action '{ref}' must be pinned to a version or commit SHA.")
            else:
                ver = ref.split("@", 1)[1]
                if not re.fullmatch(r"[0-9a-f]{40}", ver):
                    warnings.append(f"[{rel}] action '{ref}' uses mutable ref '{ver}' (pin 40-char SHA on GitHub for full hardening).")

        if data is not None:
            if not isinstance(data, dict):
                errors.append(f"[{rel}] root YAML document must be a mapping.")
                continue
            name = data.get("name")
            if name:
                if name in seen_names:
                    errors.append(f"[{rel}] duplicate workflow name '{name}' (already in {seen_names[name]}).")
                seen_names[name] = rel
            if "jobs" not in data or not isinstance(data["jobs"], dict) or not data["jobs"]:
                errors.append(f"[{rel}] must define at least one job.")
            else:
                validate_needs_cycles(rel, data["jobs"], errors)
            # Check empty triggers (PyYAML parses 'on' as boolean True).
            if "on" not in data and True not in data:
                errors.append(f"[{rel}] missing 'on:' trigger block.")
        else:
            # Lightweight structural checks when PyYAML is unavailable.
            warnings.append(f"[{rel}] PyYAML not installed; ran regex structural checks only.")
            if "\njobs:" not in raw and not raw.startswith("jobs:"):
                errors.append(f"[{rel}] missing 'jobs:' section.")
            if "\non:" not in raw and not raw.startswith("on:"):
                errors.append(f"[{rel}] missing 'on:' trigger section.")

    for w in warnings:
        print(f"WARN: {w}")

    if errors:
        print("VALIDATION FAILED:", file=sys.stderr)
        for e in errors:
            print(f"ERROR: {e}", file=sys.stderr)
        return 1

    print(f"OK: Validated {len(yaml_files)} workflow file(s) and workflow-manifest.json.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
