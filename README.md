# Charge Limit

[![Build & Release](https://github.com/irmo-de/chargelimit/actions/workflows/release.yml/badge.svg)](https://github.com/irmo-de/chargelimit/actions/workflows/release.yml)
[![Latest release](https://img.shields.io/github/v/release/irmo-de/chargelimit)](https://github.com/irmo-de/chargelimit/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

A small root app that lets you **change the battery charging limit on Google Pixel devices at runtime**, without editing scripts or rebooting.

**[⬇ Download the latest release](https://github.com/irmo-de/chargelimit/releases/latest)**

<p align="center">
  <img src="docs/screenshot.png" width="360" alt="Charge Limit app">
</p>

---

## Why you'd want this

Lithium-ion cells age fastest when they sit at a high state of charge. Keeping a phone pinned at 100% — which is what happens every night on a charger — measurably accelerates capacity loss. Holding the ceiling at 80% instead is one of the single most effective things you can do for long-term battery health, and it's why most manufacturers now ship some form of "charge optimisation".

There are already Magisk modules that clamp charging to 80%. The problem is that they're **static**: the limit is hard-coded in a shell script that runs at boot, so changing it means editing the module and rebooting.

That's awkward, because there are legitimate reasons to want the full range back temporarily:

- **Fuel-gauge calibration.** The percentage your phone reports is an *estimate* produced by a coulomb counter that drifts. If the battery never reaches a known reference point, the estimate slowly desynchronises from reality — you get sudden jumps, or a phone that dies at "15%". Charging to a full 100% every month or two gives the gauge a fixed upper reference to re-sync against.
- **Travel days.** Sometimes you just want every last percent before a long trip.
- **Experimenting.** Trying 70% or 85% to see how it fits your routine shouldn't require a reboot cycle each time.

This project makes the limit a runtime setting: pick a value in the app, it applies immediately and persists across reboots.

---

## How it works

Pixel kernels expose the charge thresholds through two sysfs nodes:

```
/sys/devices/platform/google,charger/charge_start_level   # resume charging at this %
/sys/devices/platform/google,charger/charge_stop_level    # stop charging at this %
```

- **The app** writes both nodes (as root) so the change takes effect immediately, and records the chosen value in `/data/adb/charge_limit.conf`.
- **The boot script** re-applies that value after every reboot. The app installs it as `/data/adb/service.d/chargelimit.sh`, a folder whose scripts Magisk and KernelSU run at boot, so no module is needed. It does nothing if no limit was saved, and deletes itself on the first reboot after the app is uninstalled.

`charge_limit.conf` holds the stop level on the first line and, optionally, the start level on the second. Files written by v1.1 still work. The app reads both levels back after writing and saves only what the kernel accepted. The boot script re-checks 30 seconds and 2 minutes after boot, unless the app has been used in the meantime.

100% is written as start 0 / stop 100: the driver ignores its limits only for that exact pair, so 99/100 would still be a limit.

### The ordering constraint

The kernel enforces `charge_start_level < charge_stop_level` and silently rejects any write that would violate it. That means the write order matters and a naive implementation breaks:

```
# raising the limit  -> write stop first, then start
echo 100 > charge_stop_level
echo   0 > charge_start_level

# lowering the limit -> write start first, then stop
echo  79 > charge_start_level
echo  80 > charge_stop_level
```

Writing them in the wrong order leaves you with a partially-applied limit and no error message. Both the app and the boot script branch on this.

---

## Requirements

- A **Google Pixel** exposing `/sys/devices/platform/google,charger/` (verified on Pixel 7 Pro, Android 14; the same nodes exist on Pixel 6/7/8 generations)
- **Root** — Magisk or KernelSU
- Android 8.0+ (API 26)

---

## Install

Install `ChargeLimit.apk` from the artifacts of the latest **[Actions build](https://github.com/mugna91/chargelimit/actions)** of this fork, open it and grant superuser access. If you deny it by accident, re-grant it in your root manager and reopen the app.

The boot script is installed the first time the app opens with root. The **Apply at boot** switch removes it or puts it back.

**Coming from a version with the module:** open the new app once, then remove the module in your root manager and reboot. The saved limit is kept. If you use another charge-limit module, remove that too: two of them writing the same nodes will fight.

---

## Releases and CI

Every push builds the APK and uploads it as a workflow artifact. Pushing a `v*` tag additionally publishes a GitHub release with it attached:

```sh
git tag v1.1 && git push origin v1.1
```

### Signing

By default CI signs with a **throwaway key generated per build**, which means consecutive builds have different signatures and Android will refuse an in-place update — you'd have to uninstall first. To get stable, updatable builds, add a persistent key as repository secrets:

```sh
base64 -w0 your-release.jks          # paste into the KEYSTORE_B64 secret
```

| Secret | Purpose |
|---|---|
| `KEYSTORE_B64` | base64 of your `.jks` keystore |
| `KS_PASS` | keystore/key password |
| `KEY_ALIAS` | key alias |

The workflow falls back to a debug key when these are absent and annotates the run with a warning, so a fork still builds without any setup.

---

## Usage

Open the app and tap a preset — 60, 70, 80, 85, 90 or 100% — or use the slider for any value from 50 to 100%. A second slider sets where charging resumes, from 1 to 20 points below the limit. The change applies instantly; no reboot needed.

The gauge shows the configured limit, and the small amber tick on the ring marks your **current** battery level, so you can see at a glance how close you are to the ceiling.

### Charging meter

While charging, the app shows power, voltage and the estimated time to the active limit, refreshed every 2 seconds while it is open. Values are measured at the battery, so they are lower than what the charger delivers. The estimate uses the average current of the last ~30 seconds and allows for the slowdown above 80%.

While plugged in, a separate line shows the charger type and the maximum voltage, current and power that Android reports for it. These are limits, not the power being drawn at that moment.

### Charge to 100% once

The button in the app, or the **100% once** Quick Settings tile, lifts the limit for a single charge. The saved limit is untouched and comes back seconds after the phone has been full and is unplugged. It also ends after 24 hours, on reboot, or when you cancel it or pick another limit. Unplugging before the phone is full does not end it.

It waits for the unplug because above the stop level the phone runs down the battery even while connected.

### Alarm-based charging

With **Follow my alarm** on, the phone waits at a lower level overnight (50% by default) and then charges to your limit, aiming to finish 10 minutes before the alarm.

- It starts 10 hours before the alarm, but not before 21:00. Only alarms between 3:00 and noon count.
- Only alarms from clock apps count. Android reports just the next alarm, so when Tasker or another app has set an earlier one, the app reads the full list with root to find the real one.
- If the phone is plugged in above the waiting level, it stays where it is instead of draining.
- Without an alarm, or if it is cancelled, the phone charges normally. Tap your limit to charge right away.
- The first nights use a cautious estimate (2 minutes per point wired, 4 wireless); the app then learns the real speed.
- The waiting level is never saved, so a reboot brings the normal limit back. A force-stopped app cannot resume charging until it is opened again.

### Automatic calibration

Every 14 days by default (7 to 60), the app charges to 100% once and then returns to the limit. Any real full charge restarts the count.

### Usage statistics

Android restarts "since last full charge" only when the phone is unplugged at a real 100%, which never happens with a limit. **Reset now** fixes that by making Android report a full, just unplugged battery for about 25 seconds (`dumpsys battery`), then restoring the real values. Actual charging is not affected, but the current usage history is lost and other apps briefly see 100%. An optional switch, off by default, does it seconds after the limit was reached and the phone unplugged.

To notice the unplug, a small service runs while the phone is plugged in, only when the automatic reset is on or a one-time full charge is pending. If Android stops it, the periodic check does the job within about 15 minutes. From Android 13 its notification stays hidden, as the app does not ask for the notification permission.

### Suggested routine

- Leave it at **80%** for daily use.
- Every month or two, use **Charge to 100% once** to re-sync the battery percentage.

---

## Building from source

No Gradle required — the app is plain Android SDK with no external dependencies.

```sh
SDK=/path/to/android-sdk
BT=$SDK/build-tools/35.0.0
AJ=$SDK/platforms/android-34/android.jar

$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link --manifest AndroidManifest.xml -I $AJ -A assets -R build/res.zip \
    -o build/base.apk --java build --min-sdk-version 26 --target-sdk-version 34

javac -source 8 -target 8 -bootclasspath $AJ -cp $AJ -d build/classes \
    src/de/irmo/chargelimit/*.java build/de/irmo/chargelimit/R.java

jar cf build/classes.jar -C build/classes .
$BT/d8 --min-api 26 --lib $AJ --output build/ build/classes.jar

# add classes.dex to the apk, then zipalign + apksigner
```

A `build.sh` is included that runs the whole sequence.

> Note: `d8` from build-tools **34.0.0** fails on the anonymous inner classes emitted by JDK 21 with an internal `NullPointerException`. Use build-tools **35.0.0** or newer.

---

## Tests

`test/run.sh` runs the root scripts and the boot script against a fake charger that enforces the same ordering rule. It needs a JDK, `mksh` and `busybox`.

---

## Notes and caveats

- The app has **no permanent background service and no network access**. A check every ~15 minutes runs only while a one-time full charge is pending or an automatic feature is on.
- Pixels have their own "Limit to 80%" since Android 15 QPR1. Turn the system charging optimization off when using this app, as the two may conflict. If only 80% is needed, the system option is enough. The app warns when the active limit differs from the saved one.
- The limit does not apply while the phone is charging switched off: neither Android nor the boot script is running then.
- A wider gap between stop and resume means fewer top-up cycles but a larger visible swing.
- The percentage shown by Android is the *gauge's estimate*. Calibration improves it; it will never be perfect.

---

## Credits

The original static 80% module was **LimitCharging80** by *foobar66_and_kk*. This project extends that idea with a runtime-configurable value and a UI.

## License

MIT
