#!/usr/bin/env bash
# The version a push releases (SemVer, ADR-0045): the final one from master, a pre-release of it from develop.
#
#   .github/scripts/version.sh <branch> <version code>
#
# Prints name=value lines for the workflow: release (true or false), name, tag and previous, the tag its notes start from.
set -euo pipefail

branch="$1"
code="$2"
name="$(sed -n 's/^ *versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)"
number='(0|[1-9][0-9]*)'
if [[ ! "$name" =~ ^$number\.$number\.$number$ ]]; then
  echo "::error::versionName \"$name\" is not MAJOR.MINOR.PATCH" >&2
  exit 1
fi

# The final versions already out, oldest first. The first three carried their version code in the tag (4 to 6).
finals="$(git tag --list 'v*' | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+(-[456])?$' | sort -V || true)"
last="$(tail -n 1 <<<"$finals")"
last_name="${last#v}"
last_name="${last_name%-*}"
newest="$(printf '%s\n%s\n' "$last_name" "$name" | sort -V | tail -n 1)"

release=true
if [[ -n "$last" && ("$name" == "$last_name" || "$newest" != "$name") ]]; then
  release=false
  echo "::notice::$name is not above $last_name, the last version released: raise versionName in app/build.gradle.kts to release" >&2
fi

if [[ "$branch" == master ]]; then
  tag="v$name"
  previous="$last"
else
  tag="v$name-$code"
  # The pre-release before this one, or the last final version.
  previous="$(git tag --list "v$name-*" | sort -V | tail -n 1)"
  previous="${previous:-$last}"
fi

printf 'release=%s\nname=%s\ntag=%s\nprevious=%s\n' "$release" "$name" "$tag" "$previous"
