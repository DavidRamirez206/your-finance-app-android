#!/usr/bin/env bash
# The notes of a release, from its commits (Conventional Commits): what is new, what is faster and what was fixed.
#
#   .github/scripts/release-notes.sh <previous tag, or nothing> <tag> <version code>
set -euo pipefail

previous="$1"
tag="$2"
code="$3"
subjects="$(git log --no-merges --reverse --format=%s "${previous:+$previous..}HEAD")"

# One section: its title and the types of commit it takes.
section() {
  local lines
  lines="$(grep -E "^($2)(\([^)]*\))?!?: " <<<"$subjects" | sed -E 's/^[a-z]+\(([^)]*)\)!?: (.*)$/- **\1:** \2/; s/^[a-z]+!?: (.*)$/- \1/' || true)"
  if [[ -n "$lines" ]]; then printf '### %s\n\n%s\n\n' "$1" "$lines"; fi
}

notes="$(section New feat; section Faster perf; section Fixed fix)"
printf '%s\n\n' "${notes:-Internal changes only.}"
printf 'Version code for Google Play: %s\n' "$code"
if [[ -n "$previous" && -n "${GITHUB_REPOSITORY:-}" ]]; then
  printf '\n[Every change since %s](https://github.com/%s/compare/%s...%s)\n' "$previous" "$GITHUB_REPOSITORY" "$previous" "$tag"
fi
