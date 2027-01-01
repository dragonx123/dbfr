#!/usr/bin/env bash
# Uses the app on an emulator the way a person would, and keeps a screenshot of every step in shots/.
# Usage: smoke.sh HiddenShot.apk [camera|photo|zoom]   (an emulator must be running)
# The live camera, opened photos and zooming are tested apart, so that three emulators can do it at the same time.
# The emulator's room can't be zoomed, so for zooming it has to have its other camera (-camera-back emulated).
set -u
apk=$1
part=${2:-camera}
app=dev.hiddenshot.app
mkdir -p shots
n=0
fail() { echo "FAILED: $1"; shot failed; adb logcat -d > shots/log.txt; grep -A15 'FATAL EXCEPTION' shots/log.txt | tail -60; grep ' W HiddenShot' shots/log.txt | grep -v '\sat ' | tail; grep HiddenShot shots/log.txt | tail -20; exit 1; }
shot() { n=$((n + 1)); adb exec-out screencap -p > "shots/$(printf %02d $n)-$1.png"; }
# Android gives up when the phone is busy, and then the last one is still there. So it asks again.
screen() {
  local i
  for i in 1 2 3 4; do adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1; adb shell ls /sdcard/ui.xml >/dev/null 2>&1 && break; sleep 2; done
  adb shell cat /sdcard/ui.xml | sed 's/>/>\n/g'
}
# The middle of the first thing whose text or description starts with this. With a $ at the end it has to be all of it.
where() {
  screen | grep -E "(text|content-desc)=\"${1/%\$/\"}" | head -1 | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' |
    { read -r l t r b && echo $(((l + r) / 2)) $(((t + b) / 2)); }
}
tap() {
  local i at
  for i in 1 2 3 4 5 6; do
    at=$(where "$1"); [ -n "$at" ] && { adb shell input tap $at; return 0; }
    sleep 1
  done
  fail "nothing on screen matches: $1"
}
sees() { screen | grep -qE "(text|content-desc)=\"${1/%\$/\"}"; }
# Waits, half a minute at most, until the button with this description can be tapped.
lit() {
  local i
  for i in $(seq 15); do screen | grep "content-desc=\"$1\"" | grep -q 'enabled="true"' && return 0; sleep 2; done
  return 1
}
# How red the wall above the television is, against its blue, in the last screenshot.
warmth() { convert "$(ls shots/*.png | tail -1)" -crop $((W * 39 / 100))x$((H * 14 / 100))+$((X + W * 52 / 100))+$((P + H * 6 / 100)) +repage -resize '1x1!' -format '%[fx:int(100*u.r/u.b)]' info:; }
# Left, top, width and height of the violet frame in the last screenshot, from the corner of the picture. The dot in the words has the
# same colour, so small spots don't count.
corners() {
  convert "$(ls shots/*.png | tail -1)" -crop ${W}x$H+$X+$P +repage -alpha off -fuzz 2% -fill black +opaque '#B79CFF' -fill white -opaque '#B79CFF' \
    -define connected-components:mean-color=true -define connected-components:area-threshold=180 -connected-components 8 -format '%@' info: | sed -E 's/([0-9]+)x([0-9]+)\+([0-9]+)\+([0-9]+)/\3 \4 \1 \2/'
}
# Puts the row with all the shots away, because one of them has a violet ring too. It may also go by itself.
# When that was inside the frame it zoomed in on it, and has to go back.
bare() {
  local i was
  for i in 1 2 3; do
    sees "Shot [0-9]+ of" || return 0
    was=$(touches); adb shell input tap $((X + W / 2)) $((P + 40)); sleep 1
    [ "$(touches)" = "$was" ] && continue
    closer in || continue
    sleep 2; adb shell input tap $((X + W / 2)) $((P + 40)); sleep 3; closer out || fail "a second tap doesn't zoom back out"
  done
}
# What the last touch on the frame did, and how many there were since the log was cleared.
closer() { adb logcat -d -s HiddenShot | grep "Closer:" | tail -1 | grep -q "$1"; }
touches() { adb logcat -d -s HiddenShot | grep -c "Closer:"; }
# Brings it back, and picks the shot with this number.
pick() {
  sees "Shot [0-9]+ of" || { tap "Another idea"; sleep 2; }
  local i; for i in 1 2 3; do sees "Shot $1 of" && break; adb shell input swipe 300 $((P + H - 130)) 900 $((P + H - 130)) 300; sleep 1; done
  shot "$2"; tap "Shot $1 of"; sleep 2
  screen | grep "content-desc=\"Shot $1 of" | grep -q 'selected="true"' || sees "Another idea" || fail "shot $1 can't be picked"
}
# How the phone is held, by what it feels along its short side, its long side and out of the screen.
hold() { adb emu sensor set acceleration "$1" | grep -v "^OK"; sleep 2; }
# Left, top, right and bottom of the first thing whose description starts with this.
bounds() { screen | grep "content-desc=\"$1" | head -1 | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p'; }
# Taps the slider with this description at its start or its end.
slide() {
  local at; at=$(bounds "$1"); [ -n "$at" ] || fail "no slider: $1"
  set -- $at "$2"
  if [ "$5" = start ]; then adb shell input tap $(($1 + 4)) $((($2 + $4) / 2)); else adb shell input tap $(($3 - 4)) $((($2 + $4) / 2)); fi
}
# Drags from one place in the picture to another.
drag() { adb shell input swipe $((X + $1)) $((P + $2)) $((X + $3)) $((P + $4)) 600; sleep 2; }
# The frame has to be here: left, top, width and height.
framed() {
  local a; a=$(corners); echo "$1: want $2 $3 $4 $5, got $a"
  set -- "$1" "$2" "$3" "$4" "$5" $a
  [ $# = 9 ] || fail "$1: can't see the frame"
  for d in $(($2 - $6)) $(($3 - $7)) $(($4 - $8)) $(($5 - $9)); do [ "${d#-}" -le 14 ] || fail "$1: the frame isn't where the finger left it"; done
}
# Moves the frame to the middle of the picture by its middle, then drags its lower right corner. Leaves its place in F.
finger() {
  bare; shot "$1-bare"; set -- "$1" $(corners); [ $# = 5 ] || fail "no frame to drag"
  local w=$4 h=$5 l t by=-120
  l=$((W / 2 - w / 2)) t=$((H / 2 - h / 2))
  drag $(($2 + w / 2)) $(($3 + h / 2)) $((W / 2)) $((H / 2)); shot "$1-moved"
  # A side that stuck out of the picture couldn't be seen before. The one across from it has to be where it should.
  set -- "$1" "$2" "$3" "$4" "$5" $(corners); [ $# = 9 ] || fail "the moved frame can't be seen"
  if [ $(($2 + $4)) -ge $((W - 1)) ]; then w=$8; elif [ "$2" -le 1 ]; then w=$((l + w - $6)) l=$6; fi
  if [ $(($3 + $5)) -ge $((H - 1)) ]; then h=$9; elif [ "$3" -le 1 ]; then h=$((t + h - $7)) t=$7; fi
  framed "$1, moved" $l $t $w $h
  sees "Your frame" || fail "the words don't say it's your frame"
  # The frame is in the middle now, so the ring has closed around the dot. It says so too.
  if [ "$1" = live ]; then
    c=$(convert "$(ls shots/*.png | tail -1)" -crop 8x8+$((X + l + w / 2 - 4))+$((P + t + h / 2 - 4)) +repage -alpha off -resize '1x1!' -format '%[hex:u.p{0,0}]' info:)
    echo "In the ring: $c"; adb logcat -d -s HiddenShot | grep -q "Ring: closed" || fail "the ring didn't close"
    [ "${c:0:6}" = B79CFF ] || fail "no dot in the middle of the frame"
    screen | grep -qE "Shoot|shoot now|round button" || fail "the words don't say that it's the moment to shoot"
  fi
  { [ $w -gt 400 ] && [ $h -gt 460 ]; } || by=80
  drag $((l + w - 5)) $((t + h - 5)) $((l + w - 5 + by)) $((t + h - 5 + by)); shot "$1-resized"
  framed "$1, resized" $l $t $((w + by)) $((h + by))
  F="$l $t $((w + by)) $((h + by))"
}
# How colourful the middle of the picture is, 0 to 100, on the screen or in a saved photo.
colourful() {
  local f=${1:-$(ls shots/*.png | tail -1)} at="-crop $((W * 4 / 10))x$((H / 3))+$((X + W * 3 / 10))+$((P + H / 3))"
  [ "${f%.jpg}" = "$f" ] || at="-gravity center -crop 40%x20%+0+0"
  convert "$f" $at +repage -resize 60x60 -colorspace HSL -channel G -separate -format '%[fx:int(100*mean)]' info:
}
K=0
# There has to be a new photo within a quarter of a minute.
more() {
  local i now
  for i in $(seq 15); do now=$(saved); [ "$now" -gt $K ] && { K=$now; return 0; }; sleep 1; done
  fail "$1"
}
# The newest photo, copied here.
newest() { adb shell "ls -t '/sdcard/Pictures/Hidden Shot/'*.jpg | head -1" | tr -d '\r' | { read -r f; adb pull "$f" newest.jpg >/dev/null </dev/null; }; }
# Every saved photo has to be there down to the two bytes that end one.
complete() {
  local all; all=$(adb shell 'cd "/sdcard/Pictures/Hidden Shot" && for f in *.jpg; do echo "$f $(stat -c %s "$f") $(tail -c 2 "$f" | xxd -p)"; done' </dev/null | tr -d '\r')
  echo "$all"; echo "$(echo "$all" | grep -c 'ffd9$') of $(echo "$all" | grep -c jpg) photos are whole"
  echo "$all" | grep jpg | grep -v 'ffd9$' && fail "a photo isn't whole"
  return 0
}
saved() { adb shell "ls '/sdcard/Pictures/Hidden Shot' 2>/dev/null" | grep -c jpg; }
# Two fingers on a line through the middle of the picture, going from this far apart to that far. Leaves the zoom in Z.
pinch() {
  local dev; dev=$(adb shell getevent -pl | tr -d '\r' | grep -B1 'multi_touch_1"' | sed -n 's/.*: \(\/dev.*\)/\1/p')
  [ -n "$dev" ] || fail "no touch screen for two fingers"
  adb shell "d=$dev; y=$(((P + H / 2) * 32767 / 2400)); a=$1; b=$2"'; n=10; i=0
    e() { sendevent $d $1 $2 $3; }
    x() { echo $(((540 + $1) * 32767 / 1080)); }
    e 3 47 0; e 3 57 901; e 3 53 $(x -$((a / 2))); e 3 54 $y; e 3 58 1024; e 1 330 1; e 0 0 0
    e 3 47 1; e 3 57 902; e 3 53 $(x $((a / 2))); e 3 54 $y; e 3 58 1024; e 0 0 0
    sleep 0.2
    while [ $i -lt $n ]; do i=$((i + 1)); h=$(((a + (b - a) * i / n) / 2))
      e 3 47 0; e 3 53 $(x -$h); e 3 47 1; e 3 53 $(x $h); e 0 0 0; done
    e 3 47 1; e 3 57 -1; e 0 0 0; e 3 47 0; e 3 57 -1; e 1 330 0; e 0 0 0'
  sleep 3
  # The camera may settle by a hair after it's done, which gets a line of its own.
  zoomed=$(adb logcat -d -s HiddenShot | grep 'Zoom:' | grep -vE 'from ([0-9.]+) to \1 ' | tail -1 | tr -d '\r'); echo "$1 to $2 apart: ${zoomed#*: }"
  set -- $(echo "$zoomed" | sed -n 's/.*from [0-9.]* to \([0-9.]*\) in \([0-9]*\) steps, the biggest \([0-9.]*\).*/\1 \2 \3/p')
  Z=0; [ $# = 3 ] || { fail "two fingers don't zoom"; return; }
  # In hundredths.
  Z=$(echo "$1" | tr -d .); Z=$((10#$Z)); s=$(echo "$3" | tr -d .)
  [ "$2" -ge 12 ] && [ $((10#$s)) -le 1120 ] || fail "the zoom isn't smooth"
}
alive() { adb shell pidof $app >/dev/null || fail "the app crashed at: $1"; }

adb install -r "$apk" || fail "install"
if [ $part = photo ]; then
  # A phone that has never seen it: first the instructions, and only then Android's question about the camera.
  adb shell am start -W -n $app/.MainActivity; sleep 6; shot first
  sees "How it works" && sees "Got it" || fail "Android's question comes before the instructions"
  tap "Got it"; sleep 3; shot asks; sees "[Ww]hile using the app" || fail "it doesn't ask for the camera"
  adb shell pm clear $app
fi
adb shell pm grant $app android.permission.CAMERA
adb logcat -c
adb shell am start -W -n $app/.MainActivity
sleep 8
# The first time it explains itself.
sees "How it works" || fail "no instructions the first time"
shot how; for i in 1 2 3; do adb shell input swipe 540 1700 540 500 300; sleep 1; done; shot how-more
sees "Hidden Shot $(adb shell dumpsys package $app | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')" || fail "the instructions don't say which version this is"
tap "Got it"; sleep 2; sees "Got it" && fail "the instructions stay"
shot open; alive open
sees "Find a shot" || fail "no Find a shot button"
set -- $(bounds "The picture"); [ $# = 4 ] || fail "can't tell where the picture is"
X=$1 P=$2 W=$(($3 - $1)) H=$(($4 - $2)); echo "The picture is $W x $H, at $X $P"

tap "Take a photo"; sleep 5; shot whole; alive whole
more "the whole photo wasn't saved"

if [ $part = zoom ]; then
# Two fingers zoom, evenly, and the frame goes along with the scene. The photo has the same zoom.
for i in 1 2 3; do adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; adb shell id | grep -q 'uid=0' && break; done
size() { identify -format '%w %h' newest.jpg; }
newest; whole=$(size)
pinch 300 420; shot zoomed; alive zoomed
[ $Z -ge 135 ] && [ $Z -le 145 ] || fail "fingers going 1.4 times as far apart zoomed $Z hundredths"
pinch 600 300; shot zoomed-back; alive zoomed-back; [ $Z = 100 ] || fail "it didn't zoom all the way out: $Z"
# A frame that's found with the zoom on, and a photo of exactly that.
pinch 300 420; [ $Z -ge 135 ] && [ $Z -le 145 ] || fail "the second pinch zoomed $Z hundredths"
adb logcat -c; for i in $(seq 30); do adb logcat -d -s HiddenShot | grep -q "Ready: [1-9]" && break; sleep 2; done
tap "Find a shot"; lit "Another idea" || fail "no shot found"; sleep 3; adb logcat -d -s HiddenShot | grep -E "Things|Ready" | cut -c7-90 | tail -4
bare; shot framed; set -- $(corners); [ $# = 4 ] && [ $3 -gt 0 ] || fail "can't see the frame"
convert "$(ls shots/*.png | tail -1)" -crop $(($3 - 40))x$(($4 - 40))+$((X + $1 + 20))+$((P + $2 + 20)) +repage -alpha off -resize '64x64!' seen.png
tap "Take what"; more "the zoomed photo wasn't saved"; newest; set -- $3 $4 $(size) $whole
convert newest.jpg -shave $((20 * $3 / $1))x$((20 * $4 / $2)) +repage -resize '64x64!' got.png; off=$(compare -metric MAE seen.png got.png null: 2>&1 | sed 's/.*(\(.*\))/\1/' | awk '{ print int(1000 * $1) }')
echo "Zoomed frame $1 x $2, photo $3 x $4, a whole one $5 x $6, $off thousandths apart"
d=$((1000 * $1 / $2 - 1000 * $3 / $4)); [ "${d#-}" -le 60 ] || fail "the zoomed photo isn't what was in the frame"
# As many pixels as that part of a whole photo has: the camera did the zooming, and not only the screen.
d=$((1000 * $1 / W - 1000 * $3 / $5)); [ "${d#-}" -le 60 ] || fail "the zoomed photo has the wrong size"
[ "${off:-999}" -le 120 ] || fail "the zoomed photo shows something else than the frame"

# A touch on the frame zooms in on it until it fills the screen, evenly, and another one goes back. First it goes to the middle.
bare; shot sideways; set -- $(corners); [ $# = 4 ] || fail "can't see the frame"; drag $(($1 + $3 / 2)) $(($2 + $4 / 2)) $((W / 2)) $((H / 2)); sleep 2
shot middle; set -- $(corners)
# Small enough to have somewhere to zoom to.
drag $(($1 + $3 - 5)) $(($2 + $4 - 5)) $(($1 + 390)) $(($2 + 490)); shot smaller; set -- $(corners); drag $(($1 + $3 / 2)) $(($2 + $4 / 2)) $((W / 2)) $((H / 2)); sleep 2
bare; shot ready; set -- $(corners); a="$*"; small=$3
# This camera draws its scene in large blocks that hop about, which look alike one step further. So it gets a second try.
for try in 1 2; do
  adb logcat -c; adb shell input tap $((X + W / 2)) $((P + H / 2)); sleep 7; shot closer; alive closer; closer in || fail "a touch on the frame does nothing"
  set -- $(corners); echo "Touched, try $try: frame from $a to $*"
  # Pushed to the side by a block or two it can't quite fill the screen.
  [ $# = 4 ] && { [ $3 -ge $((W * 65 / 100)) ] || [ $4 -ge $((H * 65 / 100)) ]; } && [ $((10 * $3)) -ge $((16 * small)) ] && break
  [ $try = 1 ] || fail "it doesn't zoom in on the frame"
  # The words stay where they are, and Back always zooms out first.
  adb shell input keyevent BACK; sleep 5; sees "Clear" || fail "Back took the frame away"; shot again; set -- $(corners)
  drag $(($1 + $3 / 2)) $(($2 + $4 / 2)) $((W / 2)) $((H / 2)); sleep 2; shot ready-again; set -- $(corners); a="$*"; small=$3
done
set -- $(corners)
adb logcat -d -s HiddenShot | grep "Zoom:" | tail -2
convert "$(ls shots/*.png | tail -1)" -crop $(($3 - 40))x$(($4 - 40))+$((X + $1 + 20))+$((P + $2 + 20)) +repage -alpha off -resize '64x64!' seen.png
tap "Take what"; more "the photo from nearby wasn't saved"; newest; set -- $3 $4 $(size)
convert newest.jpg -shave $((20 * $3 / $1))x$((20 * $4 / $2)) +repage -resize '64x64!' got.png; off=$(compare -metric MAE seen.png got.png null: 2>&1 | sed 's/.*(\(.*\))/\1/' | awk '{ print int(1000 * $1) }')
echo "From nearby: frame $1 x $2, photo $3 x $4, $off thousandths apart"; [ "${off:-999}" -le 120 ] || fail "the photo from nearby shows something else than the frame"
sleep 4; adb shell input tap $((X + W / 2)) $((P + H / 2)); sleep 7; shot away-again; closer out || fail "a second touch doesn't zoom out"
# In this scene of blocks the frame may be a step to the side by now, but the zoom has to be the one from before.
set -- $(corners); echo "And back: $*"; adb logcat -d -s HiddenShot | grep "Zoom:" | tail -1 | grep -q "to 1.40 in" || fail "it doesn't zoom out to where it was"

# A tap on the picture is for what should be sharp, and brings a slider for the light.
tap "Clear"; sleep 2; adb logcat -d -s HiddenShot | grep "Camera: "
light() { convert "$(ls shots/*.png | tail -1)" -crop $((W * 8 / 10))x$((H / 2))+$((X + W / 10))+$((P + H / 4)) +repage -colorspace Gray -format '%[fx:int(1000*mean)]' info:; }
shot before; a=$(light)
adb shell "input tap $((X + W / 3)) $((P + H / 3)); sleep 0.6; screencap -p /data/local/tmp/spot.png"; s=$(bounds "Brightness slider")
n=$((n + 1)); adb pull /data/local/tmp/spot.png "shots/$(printf %02d $n)-spot.png" >/dev/null
adb logcat -d -s HiddenShot | grep -q "Spot: set" || fail "a tap on the picture does nothing"
if [ -n "$s" ]; then
  # It only stays a few seconds, and looking for things on the screen takes about as long here.
  set -- $s; y=$((($2 + $4) / 2)); at() { adb shell "input tap $((X + W / 3)) $((P + H / 3)); sleep 0.5; input tap $1 $y"; sleep 1.5; }
  at $(($3 - 4)); shot lighter; b=$(light); at $(($1 + 4)); shot darker; c=$(light); echo "Light: $a, at most $b, at least $c"
  sees "−" || fail "the slider doesn't say how dark"
else adb logcat -d -s HiddenShot | grep -q "lighter by 0.0" || fail "no slider for the light"; fi
sleep 7; sees "Brightness slider" && fail "the slider for the light stays"
# The volume buttons, and the timer, which they also stop.
newest; adb shell input keyevent VOLUME_DOWN; more "the volume button took no photo"; sleep 5
tap "Self-timer, off"; sleep 1; shot timer; sees "Self-timer, 3 seconds" || fail "the timer doesn't turn on"
adb shell input keyevent VOLUME_UP; sleep 1; [ "$(saved)" = $K ] || fail "the timer didn't wait"; shot counting
more "the timer took no photo"; sleep 4
tap "Self-timer, 3"; sleep 1; adb shell input keyevent VOLUME_UP; sleep 2; shot counting-ten; adb shell input keyevent VOLUME_UP; sleep 12
[ "$(saved)" = $K ] || fail "the timer can't be stopped"
tap "Self-timer, 10"; sleep 1; sees "Self-timer, off" || fail "the timer doesn't turn off"
# The front camera: the screen is a mirror and the photo isn't, but it's what was in the frame all the same.
adb logcat -c; tap "Front or back"; sleep 5; shot front; alive front; adb logcat -d -s HiddenShot | grep "Camera: front" || fail "the front camera didn't open"
newest; adb shell input keyevent VOLUME_UP; more "the front camera took no photo"; newest
mae() { compare -metric MAE "$1" "$2" null: 2>&1 | sed 's/.*(\(.*\))/\1/' | awk '{ print int(1000 * $1) }'; }
convert "$(ls shots/*front.png | tail -1)" -crop $((W - 80))x$((H * 6 / 10))+$((X + 40))+$((P + H * 2 / 10)) +repage -alpha off -resize '64x64!' seen.png
set -- $(size); convert newest.jpg -crop $(($1 * (W - 80) / W))x$(($2 * 6 / 10))+$(($1 * 40 / W))+$(($2 * 2 / 10)) +repage -resize '64x64!' got.png
convert got.png -flop flop.png; a=$(mae seen.png flop.png); b=$(mae seen.png got.png); echo "Front, all of it: $a thousandths apart as in a mirror, $b as it is"
[ "$a" -lt "$b" ] && [ "$a" -le 120 ] || fail "the front camera's photo is the wrong way around"
for i in $(seq 30); do adb logcat -d -s HiddenShot | grep -q "Ready: [1-9]" && break; sleep 2; done
tap "Find a shot"; lit "Another idea" || fail "no shot found with the front camera"; sleep 3; bare; shot front-framed; set -- $(corners); [ $# = 4 ] && [ $3 -gt 0 ] || fail "can't see the frame"
convert "$(ls shots/*.png | tail -1)" -crop $(($3 - 40))x$(($4 - 40))+$((X + $1 + 20))+$((P + $2 + 20)) +repage -alpha off -flop -resize '64x64!' seen.png
tap "Take what"; more "the front camera's shot wasn't saved"; newest; set -- $3 $4 $(size)
convert newest.jpg -shave $((20 * $3 / $1))x$((20 * $4 / $2)) +repage -resize '64x64!' got.png; a=$(mae seen.png got.png); echo "Front, frame $1 x $2, photo $3 x $4: $a thousandths apart"
[ "$a" -le 120 ] || fail "the front camera's photo shows something else than the frame"
tap "Clear"; sleep 2; tap "Front or back"; sleep 4; shot back-again; alive back-again

elif [ $part = camera ]; then

# It scans on its own, without showing it. Once that's done, a tap must bring the frame straight away.
for i in $(seq 30); do adb logcat -d -s HiddenShot | grep -q "Ready: [1-9]" && break; sleep 2; done
adb logcat -d -s HiddenShot | grep "Ready:" || fail "it didn't scan by itself"
shot scanned; sees "Find a shot" || fail "the scan shows on the screen"
tap "Find a shot"; sleep 2; shot found; alive found
sees "Another idea" || fail "no shot found in the emulator's room"
# The camera isn't moving, so no frame may move away either. An idea is often the television, which plays a
# scrolling checkerboard. It used to tug the frame along.
for idea in one two three; do
  # It may take a new careful look first. The button is dim until the frame has moved.
  tap "Another idea"; sleep 2; lit "Another idea" || fail "no other idea came"; sleep 2; bare; shot "another-$idea"; a=$(corners); alive another
  sleep 10; shot "still-there-$idea"; b=$(corners)
  echo "Frame $idea: $a, 10 seconds later $b"
  set -- $a $b
  # Without any violet the size is 0.
  [ $# = 8 ] && [ "$3" -gt 0 ] && [ "$7" -gt 0 ] || fail "can't see the frame"
  for d in $(($1 - $5)) $(($2 - $6)) $(($3 - $7)) $(($4 - $8)); do [ "${d#-}" -le 12 ] || fail "the frame slipped"; done
done
# All the shots at once: a tap on the picture brings them back, and a tap on one moves the frame there.
if [ "$(adb logcat -d -s HiddenShot | sed -n 's/.*Ready: \([0-9]*\).*/\1/p' | tail -1)" -ge 2 ]; then
  pick 1 shots; bare; shot picked-one; a=$(corners); pick 2 shots-one; bare; shot picked-two; b=$(corners); alive picked
  echo "Shot 1 at $a, shot 2 at $b"; [ "$a" != "$b" ] || fail "the frame didn't go to the other shot"
fi
adb logcat -d -s HiddenShot | grep "Things:" || fail "the recognition model didn't run"
# How many pictures went on the screen together with their own frame.
glued=$(adb logcat -d -s HiddenShot | sed -n 's/.*Glued: \([0-9]*\) .*/\1/p' | tail -1); echo "Glued: ${glued:-0} of 150"
[ "${glued:-0}" -ge 100 ] || fail "the frame isn't drawn with its picture"
shot plain; a=$(warmth)
tap "Films and recipes"; sleep 2; sees "Golden Hour\." || fail "it didn't open on the group in use"
tap "Films$"; sleep 2; shot films; alive films
for f in Dark Drama Editorial; do sees "$f\." || fail "no film $f in the drawer"; done
tap "Recipes"; sleep 1; tap "Golden Hour\."; sleep 2; shot recipes
adb shell input keyevent BACK; sleep 1
sees "Golden Hour\." && fail "Back didn't close the drawer"
sees "Another idea" || fail "Back dropped the frame too"
shot recipe; alive recipe; b=$(warmth)
echo "Warmth: $a, with Golden Hour $b"; [ "$b" -gt $((a + 10)) ] || fail "the live picture didn't take on the recipe"
# None of the recipe is the plain picture, and all of it is the recipe.
tap "Films and recipes"; sleep 2; slide "Strength of Golden Hour" start; sleep 2; shot strength; alive strength
sees "0$" || fail "the slider doesn't say 0"
adb shell input keyevent BACK; sleep 1; shot weak; c=$(warmth); echo "With none of it: $c"
[ "$c" -lt $((a + 8)) ] && [ "$c" -gt $((a - 8)) ] || fail "a recipe of 0 still changes the picture"
tap "Films and recipes"; sleep 2; slide "Strength of Golden Hour" end; sleep 1
adb shell input keyevent BACK; sleep 1; shot strong; c=$(warmth); echo "With all of it: $c"
[ "$c" -gt $((b - 8)) ] || fail "the recipe doesn't come back"
tap "Take what"; sleep 1; shot taking; sleep 4; shot taken; alive taken
more "the framed photo wasn't saved"
# The frame can be put right by hand. It stays there, and the photo has its shape.
finger live; alive finger; sleep 8; shot live-later; framed "8 seconds later" $F
tap "Take what"; more "the corrected frame wasn't saved"; newest; set -- $F $(identify -format '%w %h' newest.jpg)
echo "Frame $3 x $4, photo $5 x $6"
d=$((1000 * $3 / $4 - 1000 * $5 / $6)); [ "${d#-}" -le 60 ] || fail "the photo isn't what was in the frame"
sleep 4
# By itself: first the dot goes into the ring, then the phone is held straight, and then it takes one photo. No more than that.
hold 0.95:9.7:0.8; tap "Shoot by itself"; sleep 1; set -- $(corners)
if [ $# != 4 ]; then shot by-itself; set -- $(corners); fi
drag $(($1 + $3 / 2)) $(($2 + $4 / 2)) $((W / 2)) $((H / 2)); sleep 2; shot crooked; alive crooked
screen | grep -q "Straighten the phone" || fail "it doesn't say that the phone is crooked"
sleep 2; [ "$(saved)" = $K ] || fail "it took a crooked photo"
# Looking down on a table there's no level, however it's held.
tap "Shoot by itself"; hold 0.95:6.2:7.5; for i in $(seq 8); do sees "You shoot" || break; sleep 1; done; shot down; alive down; screen > down.xml; grep -q "How it works\|Another idea" down.xml || fail "can't read the screen"
grep -q "You shoot" down.xml && fail "the note stays"
grep -q "Straighten the phone" down.xml && fail "it wants the phone straight while it looks down"
hold 0.95:9.7:0.8; tap "Shoot by itself"; sleep 2; [ "$(saved)" = $K ] || fail "it took a crooked photo after all"
# The line goes around in a second, so the phone itself takes the pictures of it, and doesn't spend time on making them small.
# The one with the most white around the ring counts.
adb shell 'date +%s.%N; for i in 1 2 3 4 5 6 7 8 9 10 11 12; do screencap /data/local/tmp/still$i; done; date +%s.%N' & sleep 0.5
adb emu sensor set acceleration 0:9.78:0.8 >/dev/null; wait $!
white() { convert "$1" -crop "160x160+$((X + W / 2 - 80))+$((P + H / 2 - 80))" +repage -alpha off -fuzz 6% -fill black +opaque white -format "%[fx:round(mean*w*h)]" info:; }
best=0; least=99999; n=$((n + 1))
for i in $(seq 12); do
  adb pull /data/local/tmp/still$i still.raw >/dev/null
  # First come 16 bytes that say how large it is.
  convert -size "$(od -An -tu4 -N8 still.raw | awk '{ print $1 "x" $2 }')+16" -depth 8 rgba:still.raw -alpha off still.png; a=$(white still.png); [ "$a" -lt "$least" ] && least=$a
  [ "$a" -gt "$best" ] && { best=$a; cp still.png "shots/$(printf %02d $n)-hold-still.png"; }
done
adb shell "rm -f /data/local/tmp/still*"
echo "White around the ring: $best, without the line $least"; [ $((best - least)) -gt 400 ] || fail "no line fills up around the ring"
more "it didn't take the photo by itself"; shot by-itself-taken; sleep 5; [ "$(saved)" = $K ] || fail "it took the same photo twice"
tap "Shoot by itself"; sleep 4
tap "Another idea"; sleep 2; lit "Another idea" || fail "no other idea after a correction"
sees "Your frame" && fail "Another idea kept the old frame"
tap "Clear"; sleep 1

# The shutter works with the drawer open, and the note that says "Tap to open" can be tapped next to it.
here() { adb shell dumpsys activity activities | grep -i -m1 resumedactivity | grep -q $app; }
tap "Films and recipes"; sleep 2; tap "Take a photo"
for i in $(seq 40); do [ "$(saved)" -gt $K ] && break; sleep 0.2; done; K=$(saved)
# In the middle of what the drawer leaves free, near the bottom of the picture. The note goes after 3.5 seconds.
sleep 0.3; adb shell input tap 361 $((P + H - 90)); sleep 3; shot note-tapped
if here && ! sees "Golden Hour\."; then fail "tapping the note closed the drawer"; fi
for i in 1 2 3; do here || { adb shell input keyevent BACK; sleep 2; }; done
here || fail "can't get back from the gallery"
sees "Golden Hour\." || fail "the drawer didn't stay open"
adb shell input tap 361 $((P + 500)); sleep 2; sees "Golden Hour\." && fail "a tap on the picture didn't close the drawer"
sleep 3

# Opening a photo in the middle of a search must not leave the search button stuck.
screen > ui.txt
at() { sed -n "s/.*text=\"$1\".*bounds=\"\[\([0-9]*\),\([0-9]*\)\].*/\1 \2/p" ui.txt | head -1; }
# One right after the other: a moment later the frame is there, and Photos has turned into Clear.
find=$(at "Find a shot"); photos=$(at "Photos"); [ -n "$find" ] && [ -n "$photos" ] || fail "no buttons"
set -- $find $photos
# When the scan was ready already, the second tap hits Clear. After that a new scan has just begun, so then it works.
for i in 1 2 3; do
  gap=$(adb shell "a=\$(date +%s%N); input tap $(($1 + 40)) $(($2 + 40)); input tap $(($3 + 40)) $(($4 + 40)); echo \$(((\$(date +%s%N) - a) / 1000000))" | tr -d '\r'); sleep 1
  here || break
  # That close together, the second tap was meant for Photos and may not take the new frame away.
  echo "Two taps in $gap ms, and the frame came in between"
  if [ "$gap" -lt 400 ] && ! sees "Clear"; then fail "a tap meant for Photos cleared the new frame"; fi
  if sees "Clear"; then tap "Clear"; fi
done
sleep 5; tap "(Photo taken|HiddenShot_|Media taken)"; sleep 6
tap "Back"; sleep 4
screen | grep -E 'text="Find a shot"' | grep -q 'enabled="true"' || fail "Find a shot is stuck"

# Leaving and coming back must bring the live picture back.
adb shell input keyevent HOME; sleep 2
adb shell am start -W -n $app/.MainActivity; sleep 5; shot back; alive back

else
# The same look as in the other half.
tap "Films and recipes"; sleep 2; tap "Golden Hour\."; sleep 1; adb shell input keyevent BACK; sleep 3

tap "Photos"; sleep 5; shot picker
tap "(Photo taken|HiddenShot_|Media taken)"; sleep 6; shot photo; alive photo
sees "Back" || fail "the photo didn't open"
if sees "Another idea"; then tap "Another idea"; sleep 1; shot photo-another; fi
tap "Save"; sleep 5; shot photo-saved; alive photo-saved
more "the photo's shot wasn't saved"
# The other shots in it, to pick from.
if sees "Shot 2 of"; then pick 2 photo-shots; pick 1 photo-picked; fi
sees "Another idea" && finger photo

# Touching the frame shows it from nearby here too, and going back shows all of the photo.
set -- $(corners); a="$*"; adb shell input tap $((X + $1 + $3 / 2)) $((P + $2 + $4 / 2)); sleep 3; shot photo-closer; set -- $(corners); echo "Touched: frame from $a to $*"
[ $# = 4 ] && { [ $3 -ge $((W * 85 / 100)) ] || [ $4 -ge $((H * 85 / 100)) ]; } || fail "a touch doesn't zoom in on the photo"
adb shell input keyevent BACK; sleep 2; shot photo-away; b=$(corners); [ "$a" = "$b" ] || fail "going back shows $b"

# Editing: every tool on the picture itself, back to how it was, and into the photo that's saved.
a=$(colourful)
tap "Edit the photo"; sleep 2; shot edit; alive edit
sees "Light" || fail "no tools to edit with"
# The photo changes while the finger is still on its way.
tap "Colour"; sleep 1; set -- $(bounds "Colour slider"); [ $# = 4 ] || fail "no Colour slider"
adb shell "input swipe $((($1 + $3) / 2)) $((($2 + $4) / 2)) $(($1 + 60)) $((($2 + $4) / 2)) 5000 & sleep 4; screencap -p /data/local/tmp/slide.png; wait"
adb pull /data/local/tmp/slide.png slide.png >/dev/null; b=$(colourful slide.png); echo "Colour: $a, with the slider on its way down $b"
[ "$b" -lt $((a * 7 / 10)) ] || fail "the photo doesn't change while the slider moves"
slide "Colour slider" start; sleep 2; shot edit-grey; b=$(colourful)
adb shell "input swipe 540 $((P + 300)) 540 $((P + 300)) 3000 & sleep 1.5; screencap -p /data/local/tmp/hold.png; wait"
adb pull /data/local/tmp/hold.png hold.png >/dev/null; c=$(colourful hold.png)
echo "Colour: $a, without any $b, held $c"
[ "$b" -le 6 ] || fail "Colour at its least isn't grey"
[ "$c" -gt $((b + 3)) ] || fail "holding the picture doesn't show it without edits"
set -- $(bounds "Colour"); y=$((($2 + $4) / 2)); adb shell input swipe 900 $y 150 $y 400; sleep 1
tap "Turn"; sleep 2; adb shell input keyevent BACK; sleep 2; shot edit-turned; alive turned
# On its side the photo no longer reaches the top of the screen's picture.
d=$(convert "$(ls shots/*.png | tail -1)" -crop 200x60+440+$((P + 60)) +repage -alpha off -format '%[fx:int(100*mean)]' info:); [ "$d" -le 6 ] || fail "the photo didn't turn"
set -- $(corners); [ $# = 4 ] && [ "$3" -gt 0 ] || set -- 0 0 4 3
tap "Save"; more "the edited photo wasn't saved"; newest
set -- $3 $4 $(identify -format '%w %h' newest.jpg) $(colourful newest.jpg); echo "Edited: frame $1 x $2, photo $3 x $4, colour $5"
d=$((1000 * $1 / $2 - 1000 * $3 / $4)); [ "${d#-}" -le 90 ] || fail "the edited photo isn't what was in the frame"
[ "$5" -le 3 ] || fail "the edits aren't in the photo"
sleep 4; tap "Edit the photo"; sleep 2; tap "Straighten"; sleep 1; slide "Straighten slider" end; sleep 2; shot edit-straighten; alive straighten
adb shell input swipe 900 $y 150 $y 400; sleep 1; tap "Reset"; sleep 3; shot edit-reset; c=$(colourful); echo "After Reset: $c"
[ "$c" -gt $((b + 3)) ] || fail "Reset didn't bring the colours back"
adb shell input keyevent BACK; sleep 1; sees "Straighten" && fail "Back didn't close the tools"
sees "Edit the photo" || fail "Back closed the photo too"
# Edits that aren't in a photo yet don't get lost without a word.
tap "Edit the photo"; sleep 1; tap "Shadows"; sleep 1; slide "Shadows slider" end; sleep 2; adb shell input keyevent BACK; sleep 1
tap "Back"; sleep 1; shot ask; sees "Save your edits" || fail "Back threw the edits away"
tap "Keep editing$"; sleep 1; sees "Edit the photo" || fail "it didn't go on editing"
tap "Back"; sleep 1; tap "Save a copy"; more "the edits weren't saved on the way out"; sleep 4; complete
sees "Find a shot" && sees "Shoot by itself" || fail "the photo stayed open after it was saved"
tap "Photos"; sleep 5; tap "(Photo taken|HiddenShot_|Media taken)"; sleep 6
tap "Back"; sleep 4; shot camera-again; alive end

# A row of small faces, like people across a room: the phone's own detector has to see them.
if [ -f crowd.jpg ]; then
  adb push crowd.jpg /sdcard/Pictures/crowd.jpg >/dev/null
  # A pushed file keeps its old date. The picker shows the newest first.
  adb shell touch /sdcard/Pictures/crowd.jpg
  adb shell content call --uri content://media/external/file --method scan_volume --arg external_primary >/dev/null
  sleep 3
  adb shell content query --uri content://media/external/images/media --projection _display_name:date_modified | tail -5
  # Leaves the drawer on the other group, with the room in its little pictures.
  tap "Films and recipes"; sleep 3; tap "Films$"; sleep 2; adb shell input keyevent BACK; sleep 1
  tab=$(where "Films and recipes")
  tap "Photos"; sleep 5; shot crowd-picker; it=$(where "(Photo taken|crowd|Media taken)")
  [ -n "$tab" ] && [ -n "$it" ] || fail "no photo to pick"
  # The moment the photo opens, while the app is still looking for shots in it, the drawer must show this photo.
  adb shell "from=\$(date '+%m-%d %H:%M:%S.000'); input tap $it; n=0
    until logcat -d -s HiddenShot -T \"\$from\" | grep -q 'Photo: open' || [ \$n -gt 100 ]; do n=\$((n + 1)); sleep 0.1; done
    input tap $tab; sleep 0.7; screencap -p /data/local/tmp/drawer.png"
  n=$((n + 1)); pic="shots/$(printf %02d $n)-photo-drawer.png"; adb pull /data/local/tmp/drawer.png "$pic" >/dev/null
  # The top of this photo is one plain brown.
  screen > ui.txt
  # The words beside the drawer have two spaces between them. Their left side has to be on the screen.
  left=$(sed -n 's/.*text="[^"]*[^ "]  [^ "][^"]*".*bounds="\[\([0-9]*\),.*/\1/p' ui.txt | head -1); echo "The words start at ${left:-nowhere}"
  [ "${left:-0}" -ge 40 ] || fail "the words are cut off beside the drawer"
  set -- $(sed -n 's/.*content-desc="Natural\..*bounds="\[\([0-9]*\),\([0-9]*\)\].*/\1 \2/p' ui.txt | head -1)
  [ $# = 2 ] || fail "no Natural in the drawer"
  top=$(convert "$pic" -crop 140x28+$(($1 + 98))+$(($2 + 38)) +repage -colorspace sRGB -format '%[fx:int(255*mean.r)] %[fx:int(255*mean.b)] %[fx:int(255*standard_deviation)]' info:)
  echo "Top of the photo in the drawer: $top"; set -- $top
  [ "$1" -gt 118 ] && [ "$1" -lt 158 ] && [ "$2" -gt 84 ] && [ "$2" -lt 124 ] && [ "$3" -lt 8 ] || fail "the drawer doesn't show the photo"
  adb shell input keyevent BACK; sleep 12; shot crowd; alive crowd
  seen=$(adb logcat -d -s HiddenShot | sed -n 's/.*Faces: \([0-9]*\).*/\1/p' | tail -1); echo "Faces seen: ${seen:-none}, of 4"
  adb logcat -d -s HiddenShot | grep -v beginning | cut -c1-200
  adb logcat -d -s HiddenShot | grep "Things:" | tail -1 | grep -q person || fail "the people weren't recognised"
  [ "${seen:-0}" -ge 3 ] && [ "$seen" -le 4 ] || fail "the faces weren't found"
fi

adb pull "/sdcard/Pictures/Hidden Shot" shots/saved >/dev/null

# A short screen with large text: everything must still be there, down to the last look in the drawer.
adb shell wm size 1080x1920; adb shell settings put system font_scale 1.3
adb shell am force-stop $app; adb shell am start -W -n $app/.MainActivity; sleep 8; shot small; alive small
for b in "Photos" "Take a photo" "Find a shot" "Films and recipes"; do sees "$b" || fail "$b isn't on a short screen"; done
tap "Films and recipes"; sleep 1; tap "Films$"; sleep 1
for i in 1 2 3 4 5; do adb shell input swipe 900 900 900 300 300; done; sleep 1; shot small-films
sees "Warm\." || fail "the last film can't be reached"
set -- $(bounds "Strength of"); [ $# = 4 ] && [ $(($3 - $1)) -ge 280 ] || fail "no room for the slider on a short screen: $*"
tap "Warm\."; adb shell input keyevent BACK; sleep 1
# The narrowest place for a slider: an opened photo, with the largest text.
adb shell settings put system font_scale 2.0; adb shell wm density 480
adb shell am force-stop $app; adb shell am start -W -n $app/.MainActivity; sleep 8
tap "Photos"; sleep 5; shot small-picker; tap "(Photo taken|crowd|HiddenShot_|Media taken)"; sleep 8
tap "Edit the photo"; sleep 2; shot small-edit; alive small-edit
set -- $(bounds "Light slider"); [ $# = 4 ] && [ $(($3 - $1)) -ge 320 ] || fail "no room for the slider with large text: $*"
adb shell wm density reset; adb shell settings put system font_scale 1.3
adb shell am force-stop $app; adb shell am start -W -n $app/.MainActivity; sleep 8
# With every shot deleted, Photos goes back to its icon.
last() { adb logcat -d -s HiddenShot | sed -n 's/.*Last shot: //p' | tail -1 | tr -d '\r'; }
[ "$(last)" = shown ] || fail "Photos doesn't show the last shot"
complete; adb shell "rm '/sdcard/Pictures/Hidden Shot/'*.jpg"
adb shell content call --uri content://media/external/file --method scan_volume --arg external_primary >/dev/null
adb shell input keyevent HOME; sleep 1; adb shell am start -W -n $app/.MainActivity; sleep 4; shot no-shots; alive no-shots
[ "$(last)" = none ] || fail "Photos still shows a deleted shot"
adb shell wm size reset; adb shell settings put system font_scale 1.0
fi

adb logcat -d > shots/log.txt
grep -E "FATAL EXCEPTION|HiddenShot" shots/log.txt | head
echo "All steps worked."
