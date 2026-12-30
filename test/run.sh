#!/usr/bin/env bash
# Tests the root scripts against a fake charger that enforces start < stop, as the
# kernel does. Needs a JDK and mksh (Android's shell).
set -euo pipefail
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/classes" "$T/chg"
javac -d "$T/classes" src/de/irmo/chargelimit/Policy.java test/PolicyTest.java
pol() { java -cp "$T/classes" de.irmo.chargelimit.PolicyTest "$@"; }
pol

cat > "$T/fake.sh" <<'S'
w() {
  a=$(cat "$CHG/charge_start_level"); b=$(cat "$CHG/charge_stop_level")
  [ -e "$T/reject" ] && return 1
  case $1 in charge_start_level) a=$2 ;; *) b=$2 ;; esac
  if [ "$a" -lt "$b" ] && [ "$b" -le 100 ]; then echo "$2" > "$CHG/$1"
  else echo "$1=$2" >> "$T/invalid"; fi
}
sleep() { :; }
log() { :; }
id() { echo 0; }
getprop() { echo 1; }
setsid() { :; }
am() { echo "am" >> "$T/bat"; }
dumpsys() { echo "$*" >> "$T/bat"; [ "$DIE" = 1 ] && [ "$2" = unplug ] && kill -TERM $$; return 0; }
S
# point a script at the sandbox and swap in the fake kernel write
sandbox() {
  sed -e "s#/sys/devices/platform/google,charger#$T/chg#g" -e "s#/data/adb#$T#g" \
      -e "s#/dev/\.charge#$T/.charge#g" -e '/^w() {/d' > "$T/body.sh"
  { echo "T='$T'"; cat "$T/fake.sh" "$T/body.sh"; } > "$T/s.sh"
  mksh "$T/s.sh"
}
live() { echo "$(cat "$T/chg/charge_start_level")/$(cat "$T/chg/charge_stop_level")"; }
put()  { echo "$1" > "$T/chg/charge_start_level"; echo "$2" > "$T/chg/charge_stop_level"; }
is()   { [ "$2" = "$3" ] || { echo "FAIL $1: want '$2', got '$3'"; exit 1; }; }

# every transition between limits, from every starting point
P="0/100 99/100 79/80 60/80 50/51 40/60 89/90"
for from in $P; do for to in $P; do
  put "${from%/*}" "${from#*/}"
  pol save "${to#*/}" "${to%/*}" | sandbox > "$T/out"
  is "$from->$to" "$to" "$(live)"
  is "$from->$to saved" "${to#*/} ${to%/*}" "$(tr '\n' ' ' < "$T/charge_limit.conf" | sed 's/ $//')"
done; done
[ ! -e "$T/invalid" ] || { echo "FAIL illegal writes:"; cat "$T/invalid"; exit 1; }

# a rejected value must not overwrite the saved one
printf '80\n75\n' > "$T/charge_limit.conf"; put 75 80; touch "$T/reject"
out=$(pol save 60 55 | sandbox); rm "$T/reject"
is "rejected" "applied=0 saved=0" "$(grep -E 'applied|saved' <<<"$out" | xargs)"
is "conf kept" "80 75" "$(xargs < "$T/charge_limit.conf")"

# one-time charge leaves the saved limit alone
pol once 100 0 | sandbox > /dev/null
is "once live" 0/100 "$(live)"; is "once conf" "80 75" "$(xargs < "$T/charge_limit.conf")"
out=$(pol read | sandbox)
is "read" "uid=0 nodes=1 start=0 stop=100 conf_stop=80 conf_start=75 module=0" "$(xargs <<<"$out")"

# statistics reset: real battery values always come back, even if killed halfway
is "stats" "uid=0 done=1" "$(pol stats | sandbox | xargs)"
is "stats order" "battery set ac 1|battery set level 100|battery set status 5|battery unplug|am|battery reset|battery reset" "$(paste -sd'|' "$T/bat")"
rm "$T/bat"; out=$(pol stats | DIE=1 sandbox || true)
is "stats killed" "uid=0" "$(xargs <<<"$out")"
is "stats killed restores" "battery reset" "$(tail -1 "$T/bat")"

# root present, unsupported device
mv "$T/chg" "$T/gone"
is "unsupported" "uid=0 nodes=0" "$(pol read | sandbox | head -2 | xargs)"
mv "$T/gone" "$T/chg"

# boot service: conf contents -> expected levels
boot() { rm -f "$T/.charge_limit_touched"; put 0 100; sandbox < module/service.sh; is "boot $1" "$2" "$(live)"; }
c="$T/charge_limit.conf"
printf '80\n75\n' > "$c"; boot "80,75" 75/80
echo 70 > "$c";           boot "old format" 69/70
printf 85 > "$c";         boot "no newline" 84/85
echo 100 > "$c";          boot "100" 0/100
printf '60\n90\n' > "$c"; boot "start>stop" 59/60
echo abc > "$c";          boot "garbage" 79/80
echo 080 > "$c";          boot "leading zero" 79/80
echo 99999999999 > "$c";  boot "huge" 79/80
: > "$c";                 boot "empty" 79/80
rm "$c";                  boot "missing" 79/80
touch "$T/.charge_limit_touched"; put 0 100; sandbox < module/service.sh
is "app took over" 0/100 "$(live)"
echo "all tests passed"
