#!/usr/bin/env bash
# Independent workflow rollback script.
# Restores ONLY CI/CD workflow files to a target Git ref/tag (e.g., wf-v1.0.0)
# without overwriting app source code, moving release tags, or rewriting Git history.

set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <git-ref-or-wf-tag> [--commit]" >&2
  exit 1
fi

TARGET_REF="$1"
DO_COMMIT="${2:-}"

TRACKED_PATHS=(
  ".github/workflows"
  "workflow-manifest.json"
  "scripts/validate_workflows.py"
  "scripts/rollback_workflow.sh"
  "scripts/write_provenance.py"
  "gradle/ci-signing.init.gradle.kts"
)

BEFORE_SHA="$(git rev-parse HEAD)"
TARGET_SHA="$(git rev-parse --verify "${TARGET_REF}^{commit}")"

echo "[rollback-workflow] Current HEAD : ${BEFORE_SHA}"
echo "[rollback-workflow] Target ref   : ${TARGET_REF} (${TARGET_SHA})"

# Reject if working tree has uncommitted changes in tracked workflow paths.
if ! git diff --quiet -- "${TRACKED_PATHS[@]}"; then
  echo "ERROR: Uncommitted changes exist in workflow paths. Commit or stash them first." >&2
  exit 1
fi

git checkout "${TARGET_SHA}" -- "${TRACKED_PATHS[@]}"

echo "[rollback-workflow] Restored workflow paths from ${TARGET_REF}."
echo "[rollback-workflow] Running workflow validator..."
python3 scripts/validate_workflows.py

if [[ "${DO_COMMIT}" == "--commit" ]]; then
  git commit -m "chore(ci): rollback workflow lifecycle to ${TARGET_REF} (${TARGET_SHA:0:7})"
  AFTER_SHA="$(git rev-parse HEAD)"
  echo "[rollback-workflow] Committed rollback: ${BEFORE_SHA} -> ${AFTER_SHA}"
else
  echo "[rollback-workflow] Changes staged. Review with 'git diff --cached' and commit when ready."
fi
