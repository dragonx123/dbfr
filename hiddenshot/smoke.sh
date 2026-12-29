#!/usr/bin/env bash
# Uses the app on an emulator the way a person would, and keeps a screenshot of every step in shots/.
# Usage: smoke.sh HiddenShot.apk   (an emulator must be running)
set -u
apk=$1
app=dev.hiddenshot.app
mkdir -p shots
n=0
fail() { echo "FAILED: $1"; shot failed; adb logcat -d > shots/log.txt; grep -A15 -E 'FATAL EXCEPTION|HiddenShot' shots/log.txt | tail -60; exit 1; }
shot() { n=$((n + 1)); adb exec-out screencap -p > "shots/$(printf %02d $n)-$1.png"; }
screen() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | sed 's/>/>\n/g'; }
# Taps the thing whose text or description matches.
tap() {
  local i at
  for i in 1 2 3 4 5 6; do
    at=$(screen | grep -E "(text|content-desc)=\"$1" | head -1 | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
    if [ -n "$at" ]; then set -- $at; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); return 0; fi
    sleep 1
  done
  fail "nothing on screen matches: $1"
}
sees() { screen | grep -qE "(text|content-desc)=\"$1"; }
# Left, top, width and height of the yellow frame in the last screenshot.
corners() {
  convert "$(ls shots/*.png | tail -1)" -crop 1080x1400+0+370 +repage -alpha off -fuzz 2% -fill black +opaque '#FFC44D' \
    -fill white -opaque '#FFC44D' -format '%@' info: | sed -E 's/([0-9]+)x([0-9]+)\+([0-9]+)\+([0-9]+)/\3 \4 \1 \2/'
}
saved() { adb shell "ls '/sdcard/Pictures/Hidden Shot' 2>/dev/null" | grep -c jpg; }
alive() { adb shell pidof $app >/dev/null || fail "the app crashed at: $1"; }

adb install -r "$apk" || fail "install"
adb shell pm grant $app android.permission.CAMERA
adb logcat -c
adb shell am start -W -n $app/.MainActivity
sleep 8
shot open; alive open
sees "Find a shot" || fail "no Find a shot button"

tap "Take a photo"; sleep 5; shot whole; alive whole
[ "$(saved)" = 1 ] || fail "the whole photo wasn't saved"

tap "Find a shot"; sleep 1; shot looking; sleep 9; shot found; alive found
sees "Another idea" || fail "no shot found in the emulator's room"
# The camera isn't moving, so no frame may move away either. An idea is often the television, which plays a
# scrolling checkerboard. It used to tug the frame along.
for idea in one two three; do
  # It may take a new careful look first.
  tap "Another idea"; sleep 7; shot "another-$idea"; a=$(corners); alive another
  sleep 10; shot "still-there-$idea"; b=$(corners)
  echo "Frame $idea: $a, 10 seconds later $b"
  [ -n "$a" ] && [ -n "$b" ] || fail "can't see the frame"
  set -- $a $b
  for d in $(($1 - $5)) $(($2 - $6)) $(($3 - $7)) $(($4 - $8)); do [ "${d#-}" -le 12 ] || fail "the frame slipped"; done
done
adb logcat -d -s HiddenShot | grep "Things:" || fail "the recognition model didn't run"
tap "Golden Hour"; sleep 1; shot recipe; alive recipe
tap "Take what"; sleep 5; shot taken; alive taken
[ "$(saved)" = 2 ] || fail "the framed photo wasn't saved"
tap "Clear"; sleep 1

# Opening a photo in the middle of a search must not leave the search button stuck.
tap "Find a shot"; tap "Photos"; sleep 5; tap "(Photo taken|HiddenShot_|Media taken)"; sleep 6
tap "Back"; sleep 4
screen | grep -E 'text="Find a shot"' | grep -q 'enabled="true"' || fail "Find a shot is stuck"

# Leaving and coming back must bring the live picture back.
adb shell input keyevent HOME; sleep 2
adb shell am start -W -n $app/.MainActivity; sleep 5; shot back; alive back

tap "Photos"; sleep 5; shot picker
tap "(Photo taken|HiddenShot_|Media taken)"; sleep 6; shot photo; alive photo
sees "Back" || fail "the photo didn't open"
if sees "Another idea"; then tap "Another idea"; sleep 1; shot photo-another; fi
tap "Save"; sleep 5; shot photo-saved; alive photo-saved
[ "$(saved)" = 3 ] || fail "the photo's shot wasn't saved"
tap "Back"; sleep 4; shot camera-again; alive end

# A row of small faces, like people across a room: the phone's own detector has to see them.
if [ -f crowd.jpg ]; then
  adb push crowd.jpg /sdcard/Pictures/crowd.jpg >/dev/null
  # A pushed file keeps its old date. The picker shows the newest first.
  adb shell touch /sdcard/Pictures/crowd.jpg
  adb shell content call --uri content://media/external/file --method scan_volume --arg external_primary >/dev/null
  sleep 3
  adb shell content query --uri content://media/external/images/media --projection _display_name:date_modified | tail -5
  tap "Photos"; sleep 5; shot crowd-picker
  tap "(Photo taken|crowd|Media taken)"; sleep 14; shot crowd; alive crowd
  seen=$(adb logcat -d -s HiddenShot | sed -n 's/.*Faces: \([0-9]*\).*/\1/p' | tail -1); echo "Faces seen: ${seen:-none}, of 4"
  adb logcat -d -s HiddenShot | grep -v beginning | cut -c1-200
  adb logcat -d -s HiddenShot | grep "Things:" | tail -1 | grep -q person || fail "the people weren't recognised"
  [ "${seen:-0}" -ge 3 ] && [ "$seen" -le 4 ] || fail "the faces weren't found"
fi

adb pull "/sdcard/Pictures/Hidden Shot" shots/saved >/dev/null
adb logcat -d > shots/log.txt
grep -E "FATAL EXCEPTION|HiddenShot" shots/log.txt | head
echo "All steps worked."
