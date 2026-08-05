#!/usr/bin/env bash
# Builds ChargeLimit.apk and chargelimit-module.zip.
#
#   ANDROID_SDK=/opt/android-sdk ./build.sh
#
# Signing: set KEYSTORE / KS_PASS / KEY_ALIAS to use your own key. If unset, a
# throwaway debug keystore is generated in build/ (fine for personal use, but
# you must uninstall any previously-installed copy signed with a different key).
set -euo pipefail

SDK="${ANDROID_SDK:-/opt/android-sdk}"
BT="$SDK/build-tools/35.0.0"          # 34.0.0's d8 chokes on JDK21 inner classes
AJ="$SDK/platforms/android-34/android.jar"

KEYSTORE="${KEYSTORE:-build/debug.jks}"
KS_PASS="${KS_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-k}"

[ -x "$BT/aapt2" ] || { echo "build-tools 35.0.0 not found at $BT" >&2; exit 1; }
[ -f "$AJ" ]       || { echo "android.jar not found at $AJ" >&2; exit 1; }

rm -rf build
mkdir -p build/classes

echo "==> resources"
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link --manifest AndroidManifest.xml -I "$AJ" -R build/res.zip \
    -o build/base.apk --java build --min-sdk-version 26 --target-sdk-version 34 \
    --auto-add-overlay

echo "==> java"
javac -nowarn -source 8 -target 8 -bootclasspath "$AJ" -cp "$AJ" -d build/classes \
    src/de/irmo/chargelimit/*.java $(find build/de -name '*.java')

echo "==> dex"
jar cf build/classes.jar -C build/classes .
"$BT/d8" --min-api 26 --lib "$AJ" --output build/ build/classes.jar

echo "==> package"
cp build/base.apk build/app-unsigned.apk
python3 - <<'PY'
import zipfile
z = zipfile.ZipFile('build/app-unsigned.apk', 'a', zipfile.ZIP_DEFLATED)
z.write('build/classes.dex', 'classes.dex')
z.close()
PY

if [ ! -f "$KEYSTORE" ]; then
    echo "==> generating throwaway keystore at $KEYSTORE"
    keytool -genkeypair -keystore "$KEYSTORE" -alias "$KEY_ALIAS" \
        -storepass "$KS_PASS" -keypass "$KS_PASS" \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=ChargeLimit"
fi

"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" \
    --key-pass "pass:$KS_PASS" --out build/ChargeLimit.apk build/app-aligned.apk
"$BT/apksigner" verify build/ChargeLimit.apk

echo "==> module zip"
( cd module && zip -qr ../build/chargelimit-module.zip . ) 2>/dev/null || \
python3 - <<'PY'
import zipfile, os
z = zipfile.ZipFile('build/chargelimit-module.zip', 'w', zipfile.ZIP_DEFLATED)
for root, _, files in os.walk('module'):
    for f in files:
        p = os.path.join(root, f)
        z.write(p, os.path.relpath(p, 'module'))
z.close()
PY

echo
echo "built:"
ls -la build/ChargeLimit.apk build/chargelimit-module.zip
