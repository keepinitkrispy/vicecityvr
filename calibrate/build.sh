#!/data/data/com.termux/files/usr/bin/bash
# Builds calibrate.apk on the phone in Termux (javac, d8, aapt2, zipalign, apksigner, python3; no zip needed).
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK:-$HOME/android-sdk}"
JAR="$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1)"
[ -f "$JAR" ] || { echo "android.jar not found under $SDK/platforms"; exit 1; }
. ../tools/phone-key.sh   # this phone's own signing key
rm -rf build && mkdir -p build/classes build/dex
javac --release 11 -nowarn -cp "$JAR" -d build/classes $(find src -name '*.java')
d8 --release --min-api 26 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
aapt2 link -I "$JAR" --manifest AndroidManifest.xml -o build/unsigned.apk
python3 -c "import zipfile,sys; z=zipfile.ZipFile(sys.argv[1],'a'); z.write(sys.argv[2],'classes.dex'); z.close()" build/unsigned.apk build/dex/classes.dex
zipalign -f -p 4 build/unsigned.apk build/aligned.apk
apksigner sign --ks "$KS" --ks-key-alias "$KS_ALIAS" --ks-pass "pass:$KS_PW" --key-pass "pass:$KS_PW" --out calibrate.apk build/aligned.apk
apksigner verify calibrate.apk
echo "built $(pwd)/calibrate.apk"
