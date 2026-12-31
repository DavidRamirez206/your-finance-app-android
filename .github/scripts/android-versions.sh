#!/usr/bin/env bash
# Downloads the Android versions the tests run on before the tests, where Robolectric looks for them: those of @Config(sdk = …) and
# the newest it knows, 15, which it reads whatever the version of the test.
# Robolectric asks once and gives up; Maven Central refuses a runner whose address asked for too many files.
set -euo pipefail
versions=(
  8.1.0-robolectric-4611349-i7
  11-robolectric-6757853-i7
  12-robolectric-7732740-i7
  12.1-robolectric-8229987-i7
  13-robolectric-9030017-i7
  14-robolectric-10818077-i7
  15-robolectric-12650502-i7
)
mirrors=(https://maven-central.storage-download.googleapis.com/maven2 https://repo1.maven.org/maven2)
group=org/robolectric/android-all-instrumented
into="${1:-$HOME/.m2/repository}"

complete() { [ -f "$1" ] && [ -f "$1.sha512" ] && [ "$(sha512sum "$1" | cut -d' ' -f1)" = "$(cut -c1-128 "$1.sha512")" ]; }

fetch() {
  local path="$1" file="$into/$1" attempt mirror
  for attempt in 1 2 3 4 5; do
    for mirror in "${mirrors[@]}"; do
      if complete "$file"; then return 0; fi
      rm -f "$file" "$file.sha512"
      curl -fsSL --connect-timeout 20 --max-time 300 -o "$file.sha512" "$mirror/$path.sha512" &&
        curl -fsSL --connect-timeout 20 --max-time 300 -o "$file" "$mirror/$path" || true
    done
    if complete "$file"; then return 0; fi
    sleep $((attempt * 15))
  done
  echo "could not download $path" >&2
  return 1
}

for version in "${versions[@]}"; do
  mkdir -p "$into/$group/$version"
  for kind in pom jar; do fetch "$group/$version/android-all-instrumented-$version.$kind"; done
  echo "ready: $version"
done
