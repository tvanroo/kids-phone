# Updating the agent and launcher together

Use only disposable devices with synthetic data. The installed agent and the Home Assistant integration must already support paired updates. Earlier previews need a manual upgrade of both apps following the [deployment guide](../DEPLOYMENT.md). Keep a matching offline backup of Home Assistant and the emulator before changing anything.

## Check compatibility

Use this workflow only when the agent reports paired update support. Earlier agents that report only version codes must first be replaced using a compatible manually verified pair. The support flag describes a platform capability. Check the phone for the separate Android install permission.

| Phone | In-app paired update |
| --- | --- |
| Device Owner, Android 12 or later | Supported by the agent. Tested on Android 12 and 16 emulators. |
| Ordinary, Android 12 or 12L | Disabled. Keep a matching pair installed. Use an offline lab snapshot and a parent-supervised replacement of both apps for maintenance. Check both versions before returning the device. |
| Ordinary, Android 13 or later | Requires permission to request installs and system confirmation. Tested on Android 16. Other versions and vendor installers still need verification. |

On the ordinary Android 12 emulator, Android reported no child sessions for verification even though the parent listed two children. The [Android 12 implementation](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-12.0.0_r1/services/core/java/com/android/server/pm/PackageInstallerSession.java#L2300-L2345) and [12L implementation](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-12.1.0_r1/services/core/java/com/android/server/pm/PackageInstallerSession.java#L2300-L2345) omit children awaiting consent from that verification list. The [Android 13 implementation](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-13.0.0_r1/services/core/java/com/android/server/pm/PackageInstallerSession.java#L2113-L2118) routes requests through the parent receiver. The agent checks child membership before presenting those prompts and accepts completion only for the pair. It does not fall back to separate automatic installs.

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

## Check available storage

Leave space for both APKs in the agent cache and another copy in the Android installer. The agent checks free space as files arrive, before opening installer sessions, before claiming approval and again just before asking Android to commit. If storage falls below the reserve during the approval request, the Agent abandons the install and the parent must approve a new attempt. It aims to leave at least 64 MiB available on the cache volume. This is a preview safeguard. Android may need additional space for installation. Another process can consume space between checks.

If the agent reports a storage problem, keep the phone with a parent. Check the installed versions, free space without clearing Kids Phone data and sync. Review the approval on the dashboard. A failure before the claim can leave the original approval available until expiry. If it was consumed or expired, verify both files again and obtain fresh approval. Confirm both versions and the kiosk state after retrying.

## Approve and apply

1. Sync the phone and check its identity and both reported version codes in Home Assistant. Sign in as a designated parent with manage, profiles, updates and devices permissions.
2. Open **Update agent and launcher together** on that phone. Select **update.json** and review the two file hashes, certificate and target code. It must exceed both installed codes. Confirm **Approve paired update**. The dashboard reads the file locally. It does not transfer the APKs.
3. Within 15 minutes, open parent access on the phone and sync. Choose the agent and launcher files from local storage. Select **Verify and update both apps**. Stay with the phone through any Android prompts. For ordinary installations, review each Android prompt for Kids Phone or Kids Phone Agent. Cancel if any label or publisher is unexpected. A cancellation requires new approval. Turn off permission to install unknown apps for the agent after maintenance.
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

The test supplies the files directly to the installer. It checks a damaged second file, a lost response after consumption, fresh approval, both installed hashes on both phones, renewed sync, version reporting and revocation. It does not exercise the Android file picker, power loss or recovery from incompatible data migrations. Discard the disposable instances after the run.

### Check automatic return during replacement

Use a separate pair of fresh disposable KidsPair emulators. This variant enrolls the first emulator in the agent's actual app preferences so the Android replacement receiver can see the same parent session used to install the pair. The test refuses existing preferences on that emulator. After setting up the baseline and version 2 directory as above, run the following command.

```sh
KIDS_PHONE_GUARD_TEST=0 KIDS_PHONE_UPDATE_RELOCK=1 KIDS_PHONE_PAIR_TEST=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The agent prepares the managed kiosk in an active three-minute parent session. After both package hashes change, the host checks for Android lock task mode and the resumed Kids Phone Home activity before starting another instrumentation step. The test then checks that the session was explicitly closed and both safeguards are present. It releases the managed kiosk for teardown. Discard both emulators even if a check fails. This checks the resulting state and cannot exclude a brief unprotected interval during process replacement.

### Interrupt an approved update before Android commit

Follow the automatic return setup above with a fresh disposable KidsPair pair and a version 2 target. The test restarts **only** the account-free owner emulator on port 5586. Keep the packaged ZIP and target directory variables set.

```sh
KIDS_PHONE_GUARD_TEST=0 KIDS_PHONE_UPDATE_RELOCK=1 KIDS_PHONE_UPDATE_REBOOT=1 KIDS_PHONE_PAIR_TEST=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The Android instrumentation stops its own process twice after Home Assistant consumes an approval and both child sessions are written, just before the parent session commits. The first recovery starts Home on the same boot. The second reboots the emulator. The host checks locked Home, unchanged APK hashes on both devices and cleanup before instrumentation resumes. The Agent checks both kiosk guards, all three installer session IDs and the absence of a reusable approval. A fresh approval then exercises the paired upgrade and version report.

For an interrupted update, keep the phone with a parent. Confirm both versions, sync, and review the latest claim before approving again. A consumed approval cannot be replayed. If versions differ or the kiosk fails to return, follow the recovery precautions above. This exercise does not interrupt Android while it writes the committed pair to storage.

### Check interruption between debug replacements

This lab check uses separate ADB installs to reproduce a partially updated pair. Family updates still require the approved paired installer. Use a fresh disposable KidsPair emulator on port 5586 with no accounts. Install earlier compatible debug APKs (tested with `7fdae19`), the current Agent test APK and the debug install fixture. Set the Agent as Device Owner only on this emulator. Grant exact alarm and usage access as in the [timer test](validation.md). Build both candidate debug APKs using the original signing key and leave them in the normal Gradle output directories.

From the repository root, run `python3 scripts/check_managed_update.py`. The script checks that Android rejects both attempts during kids mode, then exercises a temporary parent session with Settings in front. It replaces the Launcher, checks the earlier Agent remains installed, replaces the Agent and observes locked Home before running any further instrumentation. It verifies the dialer remains permitted and releases the test kiosk. Discard the emulator regardless of outcome. This checks the resulting state. It cannot exclude a short gap during replacement or prove recovery from power loss.

### Test ordinary installation consent

Use two fresh, English-language, disposable API 36 KidsPair emulators with no owner, accounts or household data. Install the same baseline apps and test APKs on both. Leave the screen unlocked. In Android settings on port 5586 allow **Kids Phone Agent** to install unknown apps for this rehearsal. Keep the ZIP and platform directory environment variables set.

```sh
KIDS_PHONE_GUARD_TEST=0 KIDS_PHONE_UPDATE_RELOCK=0 KIDS_PHONE_UPDATE_CONSENT=1 KIDS_PHONE_PAIR_TEST=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

This test clicks Android's own Cancel and Update buttons for the synthetic APKs on the first emulator. It verifies both installed hashes remain unchanged after cancellation, requests a new approval and checks both hashes and Home Assistant reports after confirmation. The second emulator stays on the baseline. Discard both instances even on failure.

### Leave consent open through expiry and reboot

Use the ordinary Android 16 consent setup above, including the two disposable emulators and the version 2 directory. Build the disposable app with `gradle -PwithInstallFixture :fixture:assembleDebug` in the Android directory. Leave the fixture uninstalled. Run from the repository root with the Android SDK and signing tools available.

```sh
KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_UPDATE_CONSENT=1 KIDS_PHONE_UPDATE_CONSENT_REBOOT=1 KIDS_PHONE_INSTALL_FIXTURE=1 KIDS_PHONE_DIRECT_APK=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The test leaves the single APK prompt open through a one-minute parent session. It then lets a separate session expire between the first and second Android update prompts. It checks that Android removed the pending installer sessions and taps any stale positive buttons on the identified system installer for these disposable packages. The fixture must remain absent and both installed hashes must remain unchanged.

The next attempt reboots the ordinary emulator after the first confirmation while Android reports the paired session committed. Recovery must leave both versions unchanged, remove the sessions and require a fresh approval. The final retry verifies both target hashes, the unchanged sibling and the version report. This tests an interruption during system consent. It does not simulate loss of power during file replacement.

When testing by hand, dismiss leftover prompts with **Cancel**. Check installed versions, sync and request a fresh approval. Keep the phone with a parent until every prompt is gone. Android can delay timer delivery, and the Agent cannot recall an installation that Android has already applied.
