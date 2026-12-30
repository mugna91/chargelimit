#!/system/bin/sh
# Applies the charging limit saved by the Charge Limit app after every reboot.
# The app installs this file as /data/adb/service.d/chargelimit.sh, where Magisk and
# KernelSU run it at boot. It deletes itself once the app is gone.
#
# /data/adb/charge_limit.conf:  line 1 = stop level, line 2 = start level (optional)
# Without a valid saved limit it changes nothing.
VERSION=1

PKG=de.irmo.chargelimit
CHG=/sys/devices/platform/google,charger
CONF=/data/adb/charge_limit.conf
TOUCHED=/dev/.charge_limit_touched   # created by the app; gone after a reboot

w() { { echo "$2" > "$CHG/$1"; } 2>/dev/null; }

# valid VALUE MIN MAX
valid() {
  case "$1" in ''|*[!0-9]*|0?*|????*) return 1 ;; esac
  [ "$1" -ge "$2" ] && [ "$1" -le "$3" ]
}

load() {
  a=; b=
  [ -f "$CONF" ] && { read -r a; read -r b; } < "$CONF"
  valid "$a" 5 100 || return 1
  STOP=$a
  if [ "$STOP" = 100 ]; then
    START=0                          # only 0/100 turns the driver's limit off
  elif valid "$b" 1 $((STOP - 1)); then
    START=$b
  else
    START=$((STOP - 1))
  fi
}

active() {
  [ "$(cat "$CHG/charge_stop_level" 2>/dev/null)" = "$STOP" ] &&
  [ "$(cat "$CHG/charge_start_level" 2>/dev/null)" = "$START" ]
}

# The kernel enforces start < stop on every write, so the order matters:
# raising -> stop first, lowering -> start first.
apply() {
  cur=$(cat "$CHG/charge_stop_level" 2>/dev/null)
  if [ "$STOP" -gt "${cur:-0}" ]; then
    w charge_stop_level "$STOP"; w charge_start_level "$START"
  else
    w charge_start_level "$START"; w charge_stop_level "$STOP"
  fi
}

# Does nothing once the app has taken over during this boot.
ensure() {
  [ -e "$TOUCHED" ] && exit 0
  load || return 0
  active && return
  apply
  if active; then r=ok; else r=FAILED; fi
  log -t charge_limit "$1: start=$START stop=$STOP $r"
}

i=0
while [ ! -e "$CHG/charge_stop_level" ] && [ $i -lt 60 ]; do
  sleep 1
  i=$((i + 1))
done
[ -e "$CHG/charge_stop_level" ] || { log -t charge_limit "charger nodes not found"; exit 0; }

ensure early

# System services can write their own values while starting, so check again.
i=0
while [ "$(getprop sys.boot_completed)" != 1 ] && [ $i -lt 300 ]; do
  sleep 1
  i=$((i + 1))
done

# Remove this script if the app was uninstalled. "pm path android" proves that the
# package manager answers, so a failing pm cannot be mistaken for a missing app.
if [ -n "$(pm path android 2>/dev/null)" ] && [ -z "$(pm path $PKG 2>/dev/null)" ]; then
  gone=1
  for d in /data/user_de/*/$PKG; do [ -d "$d" ] && gone=0; done
  if [ $gone = 1 ]; then
    log -t charge_limit "app not installed, removing the boot script"
    rm -f /data/adb/service.d/chargelimit.sh
    exit 0
  fi
fi

ensure boot
sleep 30
ensure boot+30s
sleep 90
ensure boot+2m
