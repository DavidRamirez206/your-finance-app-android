#!/usr/bin/env bash
# Writes the start-up profile of the app (README): the code that runs when it opens and in its main screens.
#
#   scripts/startup-profile.sh [serial]
#
# Needs an emulator or a phone with Android 13 or later, with the preview build installed, signed in to an account with some
# transactions and with the notifications answered. It opens the app and goes through its home, the statistics, the budgets, the
# goals, the planned payments and the form of a new transaction, which it leaves empty: nothing of the account changes.
set -euo pipefail

serial="${1:-$(adb devices | awk '$2 == "device" { print $1; exit }')}"
app=com.yourfinanceapp.test
out="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/baseline-prof.txt"
phone() { adb -s "$serial" shell "$@" < /dev/null; }

[[ "$(phone getprop ro.build.version.sdk | tr -d '\r')" -ge 33 ]] || { echo "Android 13 or later is needed" >&2; exit 1; }
size="$(phone wm size | tail -n 1 | sed 's/.*: *//' | tr -d '\r')"
width="${size%x*}" height="${size#*x}"

start() { phone am force-stop "$app"; phone am start -W -n "$app/com.yourfinanceapp.app.MainActivity" > /dev/null; sleep 5; }
# A screen by its name or a new transaction by its type, as the widgets of the app open them.
open() { phone am start -W -f 0x34000000 -n "$app/com.yourfinanceapp.app.MainActivity" --es "$1" "$2" > /dev/null; sleep 3; }
back() { phone input keyevent 4; sleep 1; }
down() { phone input swipe $((width / 2)) $((height * 7 / 10)) $((width / 2)) $((height * 2 / 10)) 300; sleep 1; }
up() { phone input swipe $((width / 2)) $((height * 2 / 10)) $((width / 2)) $((height * 7 / 10)) 300; sleep 1; }

# Only what runs from here on: not what the phone knew, nor what the libraries already say of themselves.
phone cmd package compile --reset "$app" > /dev/null
start
down; down; up; up
for screen in cash_flow payments budgets goals; do open screen "$screen"; down; up; back; done
open recordType expense; back; back
start

phone am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE -n "$app/androidx.profileinstaller.ProfileInstallReceiver" > /dev/null
sleep 2
phone pm dump-profiles --dump-classes-and-methods "$app" > /dev/null
# Sorted, so a new one shows only what changed. The page to try the pieces of the design is in no published build.
phone cat "/data/misc/profman/$app-primary.prof.txt" | tr -d '\r' | grep -E '^[HSP]*L' |
  grep -vE 'Lcom/yourfinanceapp/app/(ComponentsActivity|DebugActivity|ShellPreviewActivity|SoundCandidates|Temporary)' | LC_ALL=C sort -u > "$out.new"
[[ -s "$out.new" ]] || { rm -f "$out.new"; echo "the phone gave no profile" >&2; exit 1; }
mv "$out.new" "$out"
echo "$(wc -l < "$out") rules in $out"
