#!/data/data/com.termux/files/usr/bin/bash
# Runs ON the phone (Termux). Downloads the stream app from the stream-latest release, signs it with this phone's own
# key (tools/phone-key.sh) and installs it. Needs: curl, keytool, apksigner (pkg install openjdk-17 apksigner).
# The release APK is unsigned on purpose: no signing key exists on GitHub, so nobody else can make an update that
# Android would accept over your installed app.
set -euo pipefail
. "$(dirname "$0")/phone-key.sh"
REL="${VCVR_RELEASE:-https://github.com/keepinitkrispy/vicecityvr/releases/download/stream-latest}"
APK=vicecityvr-stream-unsigned.apk
D=$(mktemp -d); trap 'rm -rf "$D"' EXIT
curl -fsSL -o "$D/$APK" "$REL/$APK"
curl -fsSL -o "$D/$APK.sha256" "$REL/$APK.sha256"
(cd "$D" && sha256sum -c "$APK.sha256")
OUT="$HOME/vicecityvr-stream.apk"
apksigner sign --ks "$KS" --ks-key-alias "$KS_ALIAS" --ks-pass "pass:$KS_PW" --key-pass "pass:$KS_PW" --out "$OUT" "$D/$APK"
apksigner verify "$OUT"
echo "signed: $OUT"
export RISH_APPLICATION_ID="${RISH_APPLICATION_ID:-com.termux}"
if command -v rish >/dev/null; then
  r=$(rish -c "pm install -r -S $(stat -c %s "$OUT")" < "$OUT" 2>&1 || true)
  echo "$r"
  case "$r" in
    *Success*) exit 0 ;;
    *UPDATE_INCOMPATIBLE*)
      echo "The installed stream app is signed with the old public key. Uninstall it once (Settings > Apps, or"
      echo "  rish -c 'pm uninstall io.github.keepinitkrispy.vicecityvr'), run this again, and pair the PS5 again."
      exit 1 ;;
  esac
fi
echo "Shizuku install didn't work; opening the Android installer instead."
termux-open "$OUT"
