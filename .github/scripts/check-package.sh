#!/usr/bin/env bash
# check-package.sh <seeds.txt> <package>...: what is created or looked for by its name is still in each package, .apk or .aab.
# R8 removes what it sees nobody use, and a name inside a text is not a use. The app opens all the same and what depends on it
# fails later: without its constructor WorkManager runs no work, so nothing is synchronized; without their names no category
# can be chosen. Run from the root of the repository, with the report of R8 of the same build.
set -euo pipefail
export LC_ALL=C
seeds="$1"
shift
missing=0
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
lost() { echo "not in the package: $1" >&2; missing=1; }

# Classes that WorkManager, Room, Firebase and Android create by their name: each one needs its constructor.
created=(
  androidx.work.OverwritingInputMerger
  androidx.work.impl.WorkDatabase_Impl
  androidx.work.impl.workers.ConstraintTrackingWorker
  androidx.credentials.playservices.CredentialProviderPlayServicesImpl
  com.yourfinanceapp.app.core.db.AppDatabase_Impl
  com.yourfinanceapp.app.core.sync.UploadWorker
  com.yourfinanceapp.app.core.sync.SafetySyncWorker
  com.yourfinanceapp.app.planned.domain.HorizonWorker
  com.yourfinanceapp.app.notifications.push.PushService
  com.google.firebase.auth.FirebaseAuthRegistrar
  com.google.firebase.messaging.FirebaseMessagingRegistrar
)
for class in "${created[@]}"; do
  grep -qE "^${class//./\\.}: ${class##*.}\(" "$seeds" || lost "the constructor of $class"
done

# Resources that the app looks for by their name: every one of its own that res/raw/keep.xml names.
res=app/src/main/res
aapt2="$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/* | sort -V | tail -1)/aapt2"
# The names of the resources of a package. A bundle has them inside base/, where aapt2 does not look.
names() {
  local package="$1"
  if [[ "$package" == *.aab ]]; then
    rm -rf "$work"/*
    unzip -q "$package" base/manifest/AndroidManifest.xml base/resources.pb -d "$work"
    mv "$work/base/manifest/AndroidManifest.xml" "$work/base/resources.pb" "$work"
    package="$work/table.apk"
    (cd "$work" && zip -q table.apk AndroidManifest.xml resources.pb)
  fi
  "$aapt2" dump resources "$package" | sed -nE 's/^ *resource 0x[0-9a-f]+ ([^ ]+).*/\1/p' | sort -u
}
wanted=()
for pattern in $(grep -oE '@[a-z]+/[a-z0-9_*]+' "$res/raw/keep.xml" | tr -d '@'); do
  type="${pattern%%/*}"
  name="${pattern#*/}"
  case "$name$type" in
    *'*'*string) own="$(sed -nE 's/.*<string name="([^"]+)".*/\1/p' "$res"/values/*.xml)" ;;
    *'*'*) own="$(ls "$res/$type"*/ | sed -nE 's/^([a-z0-9_]+)\..*/\1/p')" ;;
    *) own="$name" ;;
  esac
  own="$(grep -xE "${name//\*/.*}" <<< "$own" | sort -u)" || { lost "anything like $pattern in the sources"; continue; }
  while read -r each; do wanted+=("$type/$each"); done <<< "$own"
done
for package in "$@"; do
  inside="$(names "$package")"
  while read -r each; do lost "$each, in ${package##*/}"; done < <(printf '%s\n' "${wanted[@]}" | sort -u | comm -23 - <(echo "$inside"))
done

[ "$missing" -eq 0 ] && echo "${#created[@]} classes and ${#wanted[@]} resources used by their name are in: ${*##*/}"
exit "$missing"
