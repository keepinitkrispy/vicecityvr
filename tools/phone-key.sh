# Sourced by the build/install scripts. Makes sure this device has its own signing key and sets KS, KS_ALIAS, KS_PW.
# The key is created once, here, and never leaves the device; nothing about it is in the repo or on GitHub.
# Its protection is that Termux's home folder is private to Termux, so the password can stay simple.
# If the key is ever lost (phone reset), run the script again: it makes a new key, and you uninstall and reinstall the
# apps once. Back it up only if you want to avoid that: cp "$KS" somewhere private.
KS="$HOME/.config/psvr-control/debug.jks"   # same key calibrate/build.sh already uses
KS_ALIAS=psvr
KS_PW=android
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  ( umask 077; keytool -genkeypair -keystore "$KS" -storepass "$KS_PW" -keypass "$KS_PW" -alias "$KS_ALIAS" \
      -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=psvr-control" >/dev/null )
  echo "made this device's signing key: $KS" >&2
fi
