#!/system/bin/sh
# The kernel levels reset by themselves on reboot; only the saved choice is left.
rm -f /data/adb/charge_limit.conf /data/adb/charge_limit.conf.tmp
