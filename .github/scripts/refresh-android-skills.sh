#!/usr/bin/env bash
# Reinstall the three vendored Android skills and drop files the CLI leaves behind.
# Does not commit. media3-cast-integration is removed if it appears: Cast needs Play Services.
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
cd "$root"

if ! command -v android >/dev/null 2>&1; then
  echo "android CLI is not on PATH" >&2
  exit 1
fi
if ! command -v gh >/dev/null 2>&1; then
  echo "gh is not on PATH" >&2
  exit 1
fi

android_cmd=(android)
if android --help 2>&1 | grep -q -- '--no-metrics'; then
  android_cmd=(android --no-metrics)
fi

skills=(
  "appfunctions|device-ai/appfunctions"
  "android-intent-security|security/android-intent-security"
  "r8-analyzer|performance/r8-analyzer"
)

for entry in "${skills[@]}"; do
  id=${entry%%|*}
  "${android_cmd[@]}" skills add "$id" --project=. --agent=claude-code
done

tree=$(mktemp)
trap 'rm -f "$tree"' EXIT
gh api "repos/android/skills/git/trees/HEAD?recursive=1" \
  --jq '.tree[] | select(.type=="blob") | .path' >"$tree"
if [ ! -s "$tree" ]; then
  echo "upstream android/skills tree is empty" >&2
  exit 1
fi

for entry in "${skills[@]}"; do
  id=${entry%%|*}
  prefix=${entry#*|}
  local_dir=".claude/skills/$id"
  if [ ! -f "$local_dir/SKILL.md" ]; then
    echo "CLI did not install $id" >&2
    exit 1
  fi
  if ! grep -Fxq "$prefix/SKILL.md" "$tree"; then
    echo "upstream path $prefix/SKILL.md is missing" >&2
    exit 1
  fi

  while IFS= read -r -d '' file; do
    rel=${file#"$local_dir/"}
    if [ "$rel" = "LICENSE.txt" ]; then
      continue
    fi
    if ! grep -Fxq "$prefix/$rel" "$tree"; then
      rm -f "$file"
    fi
  done < <(find "$local_dir" -type f -print0)

  find "$local_dir" -mindepth 1 -type d -empty -delete

  gh api repos/android/skills/contents/LICENSE.txt \
    -H "Accept: application/vnd.github.raw" >"$local_dir/LICENSE.txt"
done

rm -rf .claude/skills/media3-cast-integration
