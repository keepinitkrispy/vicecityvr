# Security notes

Background: a defensive review of this repo in December 2026 found that several pieces trusted a *name* as if it were
an identity (a port, a URL parameter, a package name, a public signing key, a short commit hash, a branch pattern).
The code fixes are in this repo. The steps below need you, because they involve secrets or your devices.

## 1. Signing: no key on GitHub
Android only installs signed apps, and an app can only be updated by an APK signed with the same key. The repo used to
contain that key (`stream/vcvr-debug.keystore`, password `android`), so anyone could make an "update" that kept the
stream app's PS5 pairing or the bridge's permissions. It has been removed and nothing replaces it on GitHub:

- CI publishes the stream app **unsigned** (`vicecityvr-stream-unsigned.apk` on the `stream-latest` release).
- The phone makes its own key once (`tools/phone-key.sh`, stored in Termux's private home) and signs with it:
  `bash tools/install-stream.sh` downloads, checks the hash, signs and installs. `bridge/build.sh` and
  `calibrate/build.sh` use the same key. There are no secrets to set up and nothing to rotate.
- If the phone is reset and the key is lost, the scripts make a new one; uninstall and reinstall the apps once.

Once, to switch over (Android won't let a new key update an app signed with the old one):
1. Uninstall the old stream app and bridge, then run `bash tools/install-stream.sh` and `bash bridge/build.sh` and install.
2. Pair the PS5 again in the stream app. On the PS5, remove the old registration (the old app was debuggable, so its
   pairing could have been copied).

The old key stays readable in git history, but once your apps are signed with the phone's key it can't update them.

## 2. GitHub settings
- Protect `main` (require a pull request). Releases are now published only from `main`.
- Other branches, including AI-agent branches (`ccr-*`, `codex/psvr-*`), build an artifact but no release.

## 3. On the phone
- If Termux holds a GitHub token or SSH key with write access to this repo, replace it with a fine-grained token that
  can't change workflows, or remove it.
- psvrd only answers requests addressed to `127.0.0.1:<port>` / `localhost:<port>`, refuses browser requests from other
  sites, and refuses `/proxy` for requests another site started.
- **LAN mode** (`--bind 0.0.0.0 --allow-host <phone-LAN-IP>`): every device on your Wi-Fi can reach psvrd, so it then
  requires a token. psvrd prints `http://<phone-ip>:8765/?k=<token>` at start; open that once on the other device (the
  token is then kept in a same-site cookie). A new token is made each time psvrd starts. For a page served elsewhere that
  uses `?ws=`, also add `--allow-host <that page's host:port>`.

## 4. Known limits (accepted trade-offs)
- Any app installed on the phone can still talk to psvrd on 127.0.0.1 without a browser. The rate limits bound what it
  can do to the wearer (one headset command per 2 s, one recenter per s, one recalibration per 5 s, remote settings
  at most 4 changes per second in the renderer, brightness slew-limited), but it can still change settings and read the
  pose stream. Only install apps you trust on the phone you use as the headset processor.
- A steady head turn slower than ~3°/s that lasts longer than 30 s while the headset is worn is eventually treated as
  gyro drift (no sensor can tell those apart without a magnetometer); recenter fixes it.
- `?ws=` accepts any local-network address, so a hostile device on your LAN that you link the renderer to can drive the
  view.
- The renderer still loads onnxruntime-web from jsDelivr (pinned version, no integrity hash).
