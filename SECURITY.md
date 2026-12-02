# Security notes

Background: a defensive review of this repo in December 2026 found that several pieces trusted a *name* as if it were
an identity (a port, a URL parameter, a package name, a public signing key, a short commit hash, a branch pattern).
The code fixes are in this repo. The steps below need you, because they involve secrets or your devices.

## 1. Replace the public signing key (stream app and bridge)
`stream/vcvr-debug.keystore` (password `android`) is public, so anyone can sign an APK that Android accepts as an
update to the stream app or the bridge. The update keeps the app's data (the stream app holds your PS5 Remote Play
pairing) and the bridge's granted permissions.

On a machine you trust (not in this repo):
```
keytool -genkeypair -v -keystore vcvr-release.keystore -alias vcvr -keyalg RSA -keysize 4096 -validity 10000
keytool -list -v -keystore vcvr-release.keystore -alias vcvr | grep SHA256      # note the fingerprint
base64 -w0 vcvr-release.keystore > keystore.b64
```
In GitHub → Settings → Secrets and variables → Actions:
- secrets `VCVR_KEYSTORE_B64` (contents of keystore.b64), `VCVR_KEYSTORE_PW`, `VCVR_KEY_ALIAS` (`vcvr`), `VCVR_KEY_PW`
- variable `VCVR_CERT_SHA256`: the SHA256 fingerprint, lowercase, without colons

Until these exist, CI still signs with the old key and prints a warning.

Then, once:
1. Uninstall the old stream app and the bridge (a new key can't update them), and install the new builds.
2. Re-register the PS5 in the stream app. If the PS5 lists the old registration, remove it there, since the old app was
   debuggable and its pairing could have been copied.
3. For the bridge, build with `VCVR_BRIDGE_KEYSTORE=/path/to/key VCVR_BRIDGE_KS_PW=... bash bridge/build.sh`, and after
   installing run `appops reset vcvr.bridge` (via Shizuku/adb) so the old grants don't linger.
4. After that, delete `stream/vcvr-debug.keystore` from the repo (its history stays public; it just stops being used).

## 2. GitHub settings
- Protect `main` (require a pull request). Releases are now published only from `main`.
- Other branches, including AI-agent branches (`ccr-*`, `codex/psvr-*`), build an artifact but no release.

## 3. On the phone
- If Termux holds a GitHub token or SSH key with write access to this repo, replace it with a fine-grained token that
  can't change workflows, or remove it.
- psvrd now refuses requests addressed to any host except `127.0.0.1:<port>` / `localhost:<port>`, and browser requests
  from other origins. To open the renderer from another device, start psvrd with
  `--bind 0.0.0.0 --allow-host <phone-LAN-IP>` (and, for a page served elsewhere that uses `?ws=`, `--allow-host
  <that page's host:port>`).
