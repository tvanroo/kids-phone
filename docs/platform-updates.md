# Updating the agent and launcher together

Use only disposable devices with synthetic data. The installed agent and the Home Assistant integration must already support paired updates. Earlier previews need a manual upgrade of both apps following the [deployment guide](../DEPLOYMENT.md). Keep a matching offline backup of Home Assistant and the emulator before changing anything.

## Prepare a test pair

Build both APKs in the same checkout with the same signing identity as the installed pair. The following example uses the Gradle installation described in the deployment guide. Start at the repository root with Android SDK build tools available and use a new private output directory outside source control.

```sh
set -e
export KIDS_PHONE_PLATFORM_DIR="$(mktemp -d)"
out="$KIDS_PHONE_PLATFORM_DIR"
(cd android && gradle -PkidsPhoneVersionCode=2 :agent:assembleDebug :launcher:assembleDebug)
for app in agent launcher; do
  cp "android/$app/build/outputs/apk/debug/$app-debug.apk" "$out/$app.apk"
done
python3 scripts/platform_descriptor.py "$out/agent.apk" "$out/launcher.apk" "$out/update.json"
```

The tool checks both signatures and package names and requires matching version codes, version names, debug flags and signing certificates. The descriptor contains the target code, two file hashes and the signer fingerprint. It does not establish publisher trust. Independently check those values against the trusted build records. Keep debug builds in the lab.

## Approve and apply

1. Sync the phone and check its identity and both reported version codes in Home Assistant. Sign in as a designated parent with manage, profiles, updates and devices permissions.
2. Open **Update agent and launcher together** on that phone. Select **update.json** and review the two file hashes, certificate and target code. It must exceed both installed codes. Confirm **Approve paired update**. The dashboard reads the file locally. It does not transfer the APKs.
3. Within 15 minutes, open parent access on the phone and sync. Choose the agent and launcher files from local storage. Select **Verify and update both apps**. Stay with the phone through any Android prompts. Ordinary installs require Android installation consent and have weaker controls.
4. Both processes can restart. Reopen the agent and sync. Check both installed versions on the phone and both fresh dashboard reports. Reboot the emulator and repeat the [kiosk checks](../DEPLOYMENT.md). A consumed approval alone tells you nothing about installation success.

For 30 days, parents with all four installation permissions can see the last consumed target and time. This record contains no file hashes or credentials. A missing or stale report leaves the result unconfirmed. If both apps still report an older code, look for a pending prompt or failure. If both report a newer code, verify where the update came from. A matching report cannot attest the installed files. Mixed version codes require investigation even without a previous approval.

Only one app or paired approval can be active per phone. Use **Cancel paired update** before submission. A policy change, removal of the issuer's required permissions or revocation invalidates the approval. The agent requires a live one-time claim after staging both files. Android receives one multi-package session. Cancellation cannot recall a committed install.

If a response is lost, check both versions before reapproving. If the versions diverge, controls fail, or either signer is unexpected, keep the phone out of use. Restore the paired lab snapshots following the deployment guide or evaluate a verified higher-code repair build. Never force a downgrade on live data.

## Repeat the automated drill

After creating the target above, rebuild the default version 1 baseline before packaging.

```sh
(cd android && gradle :agent:assembleDebug :launcher:assembleDebug :agent:assembleDebugAndroidTest :launcher:assembleDebugAndroidTest)
bundle="$(python3 scripts/package_preview.py)"
python3 scripts/package_preview.py --verify "$bundle"
export KIDS_PHONE_ZIP="$PWD/$bundle/kids_phone-0.1.0.zip"
```

Follow the [two-emulator setup](validation.md) with fresh KidsPair instances. Install both baseline APKs and instrumentation APKs on each and assign the agent as Device Owner only on port 5586. Keep the directory and ZIP variables above in the same shell.

```sh
KIDS_PHONE_GUARD_TEST=1 KIDS_PHONE_PAIR_TEST=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The test supplies the files directly to the installer. It checks a damaged second file, a lost response after consumption, fresh approval, both installed hashes on both phones, renewed sync, version reporting and revocation. It does not exercise the Android file picker, ordinary-mode confirmation, power loss or recovery from incompatible data migrations. Discard the disposable instances after the run.

### Check automatic return during replacement

Use a separate pair of fresh disposable KidsPair emulators. This variant enrolls the first emulator in the agent's actual app preferences so the Android replacement receiver can see the same parent session used to install the pair. The test refuses existing preferences on that emulator. After setting up the baseline and version 2 directory as above, run the following command.

```sh
KIDS_PHONE_GUARD_TEST=0 KIDS_PHONE_UPDATE_RELOCK=1 KIDS_PHONE_PAIR_TEST=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The agent prepares the managed kiosk in an active three-minute parent session. After both package hashes change, the host checks for Android lock task mode and the resumed Kids Phone Home activity before starting another instrumentation step. The test then checks that the session was explicitly closed and both safeguards are present. It releases the managed kiosk for teardown. Discard both emulators even if a check fails. This checks the resulting state and cannot exclude a brief unprotected interval during process replacement.
