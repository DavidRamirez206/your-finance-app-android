#!/usr/bin/env bash
# Writes the start-up profile of the app (README): the code that runs when it opens and in its main screens.
#
#   scripts/startup-profile.sh [serial]
#
# Needs an emulator or a phone with Android 13 or later, with the preview build installed, signed in to an account with some
# transactions and with the notifications answered. It only opens the app, moves through the home and goes to the sections of
# the bar below; it changes nothing of the account.
set -euo pipefail

serial="${1:-$(adb devices | awk '$2 == "device" { print $1; exit }')}"
app=com.yourfinanceapp.test
out="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/baseline-prof.txt"
phone() { adb -s "$serial" shell "$@"; }

[[ "$(phone getprop ro.build.version.sdk | tr -d '\r')" -ge 33 ]] || { echo "Android 13 or later is needed" >&2; exit 1; }
read -r width height < <(phone wm size | tail -n 1 | sed 's/.*: *//; s/x/ /' | tr -d '\r')

start() {
  phone am force-stop "$app"
  phone am start -W -n "$app/com.yourfinanceapp.app.MainActivity" > /dev/null
  sleep 5
}
down() { phone input swipe $((width / 2)) $((height * 7 / 10)) $((width / 2)) $((height * 2 / 10)) 300; sleep 1; }
up() { phone input swipe $((width / 2)) $((height * 2 / 10)) $((width / 2)) $((height * 7 / 10)) 300; sleep 1; }

start
down; down; up; up
# The sections of the bar below, one after another; the one in the middle records a transaction, and going back leaves it.
for tenth in 3 7 9 1; do
  phone input tap $((width * tenth / 10)) $((height * 95 / 100)); sleep 3
  down; up
done
start

phone am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE -n "$app/androidx.profileinstaller.ProfileInstallReceiver" > /dev/null
sleep 2
phone pm dump-profiles --dump-classes-and-methods "$app" > /dev/null
# Sorted, so a new one shows only what changed. The libraries of Google that carry their own profile are left out.
phone cat "/data/misc/profman/$app-primary.prof.txt" | tr -d '\r' | LC_ALL=C sort -u |
  grep -E '^[HSP]*L(com/yourfinanceapp|androidx/room|androidx/sqlite|androidx/work|androidx/hilt|androidx/navigation3|dagger|net/zetetic|okhttp3|okio|kotlinx?)/' |
  grep -v 'com/yourfinanceapp/app/debug/' > "$out.new"
[[ -s "$out.new" ]] || { rm -f "$out.new"; echo "the phone gave no profile" >&2; exit 1; }
mv "$out.new" "$out"
echo "$(wc -l < "$out") rules in $out"
