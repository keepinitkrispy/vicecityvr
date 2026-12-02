#!/usr/bin/env bash
# Builds vcvr-bridge.apk (desktop Linux or Termux). Needs: android.jar + build-tools, the ONNX Runtime Android AAR,
# and the Depth Anything V2 Small model. Downloads the last two on first run.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK:-$([ -d "$HOME/sdk" ] && echo "$HOME/sdk" || echo "$HOME/android-sdk")}"
JAR="$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)"
case "${PREFIX:-}" in
  *com.termux*) T=1 ;;   # Termux: the SDK's build-tools are x86 binaries, use Termux's own packages
  *) T= ; BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)" ;;
esac
D8="${D8:-${T:+d8}}"; D8="${D8:-$BT/d8}"
AAPT2="${AAPT2:-${T:+aapt2}}"; AAPT2="${AAPT2:-$BT/aapt2}"
ZIPALIGN="${ZIPALIGN:-${T:+zipalign}}"; ZIPALIGN="${ZIPALIGN:-$BT/zipalign}"
APKSIGNER="${APKSIGNER:-${T:+apksigner}}"; APKSIGNER="${APKSIGNER:-$BT/apksigner}"
# Every download is pinned by sha256 (checked against Maven's own .sha1 when pinned, 2026-12-02); a changed file stops the build.
fetch() {  # fetch <file> <url> <sha256>
  [ -f "$1" ] || curl -fsSL -o "$1.part" "$2" && { [ -f "$1" ] || mv "$1.part" "$1"; }
  echo "$3  $1" | sha256sum -c --quiet - || { echo "checksum mismatch: $1 (delete it to re-download)" >&2; exit 1; }
}
mkdir -p deps assets
fetch deps/ort.aar https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.20.0/onnxruntime-android-1.20.0.aar \
  07a8f71ef890afed8c6087a56220e6d558a492804276ee2dd7cb7f6262242027
fetch deps/shizuku-api.aar https://repo1.maven.org/maven2/dev/rikka/shizuku/api/13.1.5/api-13.1.5.aar \
  4def9bde498ef8626614c2fc5db9af4749c86f16f6c33e3f5658d35e70bab59b
fetch deps/shizuku-provider.aar https://repo1.maven.org/maven2/dev/rikka/shizuku/provider/13.1.5/provider-13.1.5.aar \
  b0f18cd9812464ec171c53cac93a819fe411718a3965c311f01eb4de265381b3
fetch deps/shizuku-shared.aar https://repo1.maven.org/maven2/dev/rikka/shizuku/shared/13.1.5/shared-13.1.5.aar \
  4659642c9339be0a26e9c65bb8648f7ad6d8f4a465f557993ccbc78802381635
fetch deps/shizuku-aidl.aar https://repo1.maven.org/maven2/dev/rikka/shizuku/aidl/13.1.5/aidl-13.1.5.aar \
  33fe7191cdd69fcb66d649264f3b0c47acb2f3d6343afc05b98dbbff6f221963
# same model revision and hash as stream/apply.py
fetch assets/depth.onnx https://huggingface.co/onnx-community/depth-anything-v2-small/resolve/4472b7362082ad9968fee890ca0f1e5aca36b93d/onnx/model_quantized.onnx \
  fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d
rm -rf build && mkdir -p build/classes build/dex build/ort build/apk/lib/arm64-v8a
(cd build/ort && python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall('.')" ../../deps/ort.aar)
LIBS=build/ort/classes.jar
for a in api provider shared aidl; do
  mkdir -p build/shz-$a && (cd build/shz-$a && python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall('.')" ../../deps/shizuku-$a.aar)
  LIBS="$LIBS:build/shz-$a/classes.jar"
done
javac --release 11 -nowarn -cp "$JAR:$LIBS" -d build/classes $(find src -name '*.java')
"$D8" --release --min-api 30 --lib "$JAR" --output build/dex $(find build/classes -name '*.class') ${LIBS//:/ }
"$AAPT2" compile --dir res -o build/res.zip
"$AAPT2" link -I "$JAR" --manifest AndroidManifest.xml build/res.zip -A assets -0 onnx -o build/unsigned.apk
cp build/ort/jni/arm64-v8a/*.so build/apk/lib/arm64-v8a/
cp build/dex/classes.dex build/apk/
python3 - <<'PY'
import zipfile, os
z = zipfile.ZipFile('build/unsigned.apk', 'a')
z.write('build/apk/classes.dex', 'classes.dex', zipfile.ZIP_DEFLATED)
for f in os.listdir('build/apk/lib/arm64-v8a'):
    z.write('build/apk/lib/arm64-v8a/' + f, 'lib/arm64-v8a/' + f, zipfile.ZIP_DEFLATED)
z.close()
PY
"$ZIPALIGN" -f -p 4 build/unsigned.apk build/aligned.apk
# Sign with this device's own key (made on first run, never in the repo); see tools/phone-key.sh.
. ../tools/phone-key.sh
"$APKSIGNER" sign --ks "$KS" --ks-key-alias "$KS_ALIAS" --ks-pass "pass:$KS_PW" --key-pass "pass:$KS_PW" --out vcvr-bridge.apk build/aligned.apk
"$APKSIGNER" verify vcvr-bridge.apk
echo "built $(pwd)/vcvr-bridge.apk ($(du -h vcvr-bridge.apk | cut -f1))"
