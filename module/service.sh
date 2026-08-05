#!/system/bin/sh
# Charging limit for Pixel — value is read from /data/adb/charge_limit.conf
# so it can be changed at runtime by the Charge Limit app.
# Falls back to 80 if the conf is missing or invalid.
MODDIR=${0%/*}

CHG=/sys/devices/platform/google,charger
CONF=/data/adb/charge_limit.conf
DEFAULT=80

# wait for the charger sysfs to appear (max ~60s)
i=0
while [ ! -f "$CHG/charge_stop_level" ] && [ $i -lt 60 ]; do
  sleep 1
  i=$((i + 1))
done
[ -f "$CHG/charge_stop_level" ] || exit 0

STOP=$DEFAULT
if [ -f "$CONF" ]; then
  read -r v < "$CONF"
  case "$v" in
    ''|*[!0-9]*) ;;                                   # not a number, keep default
    *) [ "$v" -ge 5 ] && [ "$v" -le 100 ] && STOP=$v ;;
  esac
fi
START=$((STOP - 1))

# The kernel enforces charge_start_level < charge_stop_level, so the write
# order matters: raising -> stop first, lowering -> start first.
cur=$(cat "$CHG/charge_stop_level" 2>/dev/null || echo 0)
if [ "$STOP" -gt "$cur" ]; then
  echo "$STOP"  > "$CHG/charge_stop_level"
  echo "$START" > "$CHG/charge_start_level"
else
  echo "$START" > "$CHG/charge_start_level"
  echo "$STOP"  > "$CHG/charge_stop_level"
fi

log -t charge_limit "applied start=$START stop=$STOP (conf=${v:-unset})"
