# Development validation

## Scanner retry rehearsal

On API 36, three parser tests covered endpoint order, malformed documents and invalid origins. The Agent pairing screen handled a stale session, cancellation and a numeric ticket without persisting enrollment state. The same screen then accepted a QR image from the packaged integration and completed pairing after server approval. Both hosted and self-hosted pairing use the same ticket issuer. This run used isolated Home Assistant and simulated scanner callbacks. Camera access, rotation and a live hosted enrollment remain separate checks. A correctly formatted QR still requires a trusted source and a reachable server.

The initial observations below cover one disposable API 36 emulator. Later sections record multi-device and isolated server rehearsals with synthetic data. It establishes individual behaviors only. The build remains unsuitable for a child’s phone.

| Check | Observation |
| --- | --- |
| Build | Agent and launcher debug APKs and agent instrumentation APK built. Three JVM tests covered approval changes, parent expiry and budget boundaries. |
| Device roles | The emulator granted the SMS and Home roles. Its development provisioning command accepted the agent as Device Owner. This provides no evidence of production enrollment eligibility. |
| Offline access | The initial test set and verified a generated PIN, ended the session and rejected an older policy. A later test exercised device-proof storage and rejection of a mismatched device ID. |
| SMS | The emulator stored two synthetic inbound messages with read and seen flags. The approved text appeared in kids mode. Parent mode showed both texts. After approving the other sender, a new text appeared while the old one stayed hidden. |
| Session timeout | On the final launcher build the one-minute emulator parent session showed lock task state NONE. At expiry the launcher displayed kids mode and Android reported LOCKED. |
| Startup | Early builds briefly presented the stock launcher before entering lock task mode. A persistent Home assignment alone still showed that gap. With direct boot support and automatic lock task entry, the first sample after reboot and dismissal of the emulator keyguard showed Kids Phone locked. Polling cannot rule out shorter gaps. |
| Home Assistant | The integration registration test exercised initial administrator claim, child creation, QR rendering and rejection of missing device credentials. HTTP and panel registration used test doubles. An isolated local server responded, without a real household or device pairing. |
| Repository | Tests rejected prohibited content in staged files and in an intermediate outgoing commit. The commit message hook also rejected an identity without a GitHub noreply address. |

## Remaining acceptance work

* Repeat enrollment and QR pairing over trusted HTTPS with two disposable phones. Verify the full panel, user permissions, expired approvals, revocation and recovery when the server is unavailable.
* Measure the first visible screen on cold boot, after OS updates and with a secure keyguard. Confirm policy and SMS delivery before first unlock. Check the dialer, incoming calls, system notices and emergency access under supervision without placing test calls to emergency services.
* Verify expiry while another app is foregrounded, process death, time changes and loss of Home or SMS roles. Check notifications, badges, share sheets, Bluetooth, wearables and other apps with SMS access.
* Before any family pilot, test the remaining enforcement features and the complete recovery procedure on a dedicated spare device. Keep ordinary installation clearly identified as limited.

## Reproducing the two-phone pairing test

Use two fresh, disposable Android emulators on the same API level (31 or 36) named KidsPair on ports 5586 and 5588. If a port is in use, choose `KIDS_PHONE_PAIR_PORTS=5590,5588` or `KIDS_PHONE_PAIR_PORTS=5586,5590`. The test checks both targets for emulator identity, zero accounts and only the expected test packages before forwarding connections. Install the debug agent and its Android test APK on each. Install trustme 1.2.1 in the local Python test environment. Run the following from the repository root with adb on PATH.

```sh
KIDS_PHONE_PAIR_TEST=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The test starts a temporary Home Assistant instance and installs the integration ZIP through the config flow. It verifies the panel module is available over loopback HTTPS and uses an authenticated parent WebSocket to claim the household, generate QR images and apply policies. A guest connection is denied. A temporary certificate authority is trusted only in each instrumentation step. ADB reverse forwarding is scoped to the two test emulators. The harness passes the QR image through app-private test storage and decodes it with ZXing. It reads the separate confirmation code from the test-only app and submits it over the parent connection. This excludes the physical camera, browser sign-in and production certificate chain.

For an independent clean install and restart check, run `.venv/bin/python tests/live_home.py` with the same dependencies. Both tests can use `KIDS_PHONE_ZIP` to specify the packaged ZIP. The harness checks its bytes against the current source and uses a fresh temporary directory. An isolated local run verified a synthetic child survived the restart.


The two-emulator run passed. It verified refusal of a reused QR, separate pairing, parent confirmation, family approval delivery, a profile change with a preserved sibling override, one-time application of an approved parent session, and continued access for the other phone after revocation. The disconnected device retained its cached policy.

## Contact approval across two phones

Use the setup above on two ordinary test emulators with the matching debug apps, Agent instrumentation and integration ZIP. Set `KIDS_PHONE_ZIP` to the archive in the verified preview bundle. Add `KIDS_PHONE_DIRECTORY_TEST=1` to the pairing command.

First the test discards the HTTP response after Home Assistant stores a request. Decline it before the Agent retries in a new process. Verify the local draft clears, the request stays gone and the number has no texting rights.

The first phone then submits the same number in national format. Verify that the phone records a pending contact with no texting grant, the sibling has no entry and the parent sees the normalized request. After private approval through the Home Assistant WebSocket, the first Agent must receive the decision through its background contact listener without an explicit sync. The remaining checks request sync on both phones to verify a country change, sharing with the family, removal, retained rights for an unrelated number and fresh app reports on the next exchange.

To check the entry screen separately, use an ordinary KidsPair emulator with no account or pairing. Run `OfflineTest` once on a fresh Agent, then run `ContactPrivacyTest#countryChangeDuringContactEntry` with `-e contactDraft yes`. The test changes the home country during entry, clears the number to pick up the new region, then changes it again before saving. It checks the queued international destination without contacting a server or sending SMS. Discard the emulator afterward.

## Shared policy delivery

Run the two-phone pairing rehearsal on fresh disposable KidsPair emulators with `KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_STUDIO_TEST=1` and the matching integration ZIP. This variant ends after verifying the assigned phone, sibling isolation, the report and the disconnected projection. Run the normal pairing suite separately. Set `KIDS_PHONE_STUDIO_TEST=1` for the separate `tests/browser_home.py` mobile assignment workflow.

## Server rollback while Android stays enrolled

Run the two-phone test with `KIDS_PHONE_RESTORE_TEST=1` and `KIDS_PHONE_PAIR_TEST=1` using the current packaged pair and ZIP. Run separately from platform replacement. A third server process restores a saved household from before a protected profile change and revocation. The test exercises the real agent request in a synthetic parent session, confirms the selected phone over the owner WebSocket, checks policy advancement and fresh messaging periods, discards the retired registration and verifies its sync remains denied. It does not interactively type a PIN or inspect actual retained SMS.

Run `tests/restore_home.py` and `tests/browser_restore.py` separately as described in [deployment](../DEPLOYMENT.md#reproduce-the-server-tests). These exercise a disposable household store and owner login. Add `KIDS_PHONE_CORE_BACKUP=encrypted` to the two-phone test to use the protected Core archive path. The harness creates the archive before the policy change, requests recovery after revocation, extracts into an empty sibling directory and starts the third server from that directory. It requires the automatic marker, no manual marker and the original fixture identity. Supervisor, a physical phone and a production network remain untested.

## Device Owner network test

A disposable API 36 emulator verified that changes require parent access, rejected a host differing from the saved policy, applied the Cloudflare Families Private DNS host, read back the strict mode and DNS/VPN settings restrictions, then restored automatic DNS. The opt-in NetworkTest requires a dedicated emulator provisioned with the test agent as Device Owner and the instrumentation argument networkTest set to yes.

After a parent applies a network setup, each managed kiosk reconciliation compares the saved setup with the current policy and Android settings. If they differ or the check fails, kids mode limits lock task to the Agent, Launcher and dialer. The Agent also attempts to suspend eligible prepared foreground apps. Required background services and protected roles are exempt from this additional suspension. Parent mode remains available to review and restore the setup. A policy download alone does not enroll the phone in network enforcement.

The PeriodAppsTest emulator fixture simulates a lost strict DNS setting using a local recovery record and actual automatic DNS. Check that the prepared app loses lock-task permission and Android suspends it. Enter parent mode, verify the warning, then return to kids mode without releasing settings. The app must pause again. After explicit parent recovery the app must return with its original local approval. This check runs at reconciliation, so it cannot rule out traffic between checks or replace Android VPN lockdown.

To try this manually on a disposable Device Owner emulator, keep a verified offline recovery PIN. Start with automatic DNS and no always-on VPN. Select the provider in the household profile and sync. During a parent session check the hostname and optional installed VPN package, then choose Apply test network settings. Check connectivity and select Restore network settings before changing the provider. Existing non-default settings cause setup to stop. The dashboard receives a configuration check on a subsequent sync.

Android settings readback does not prove packet filtering. Applications with their own resolvers, direct IP connections, captive portals, cellular transitions and VPN outages still need coverage. The optional lockdown configuration requests an exemption for the management agent. Android may exempt system apps. The Companion exception, a trusted filtering VPN and outage recovery remain unverified. Do not depend on the agent for emergency internet access.

## Launch schedule and zone tests

On an ordinary API 36 emulator, TimeLimitsTest exercised the Android usage service with access denied and allowed. Missing access suppressed timed shortcuts. With permission, a synthetic unused package had the expected individual minutes and was paused outside the schedule. The JVM tests reconstructed synthetic events across lock, unlock, midnight, restart and delayed pause. A separate test checked location age and uncertainty at a zone edge.

The two-emulator HTTPS test also delivered an artificial zone boundary to both devices. The integration exports only the selected zone ID, latitude, longitude and radius. No real location or GPS transition was tested. The launcher checks a last known fix when visible and has no background location permission. Ongoing app termination, notification escape paths and multi-device totals remain open.

Run the panel tests with Node and jsdom 26.1.0 available using `node --test tests/panel.cjs`. They exercise first-parent setup and child overrides with a simulated Home Assistant connection.

## Parent request lifetime

The phone binds each online unlock request to a boot count and a two-minute elapsed-time window. It checks the device, request ID, decision kind, server expiry and session duration before consumption. Starting or ending a parent session clears the request. Offline PIN recovery and relocking use a separate lock from network transport. The two-phone test simulates an invalid boot count, confirms the abandoned request is rejected, accepts a fresh approval, and verifies that ending the session prevents reuse.

## Device health and parent recovery

The live two-emulator test created synthetic tracker and sensor registry entries under the mobile app platform, linked the tracker to the first phone and checked that the tracker was recent while its sensor was unavailable. Coordinates did not appear in the device summary. This exercises the integration only. Companion installation, real sensor reporting, permissions and background delivery remain physical pilot tasks.

The Device Owner emulator test removed a managed app, made sure a later policy addition alone could not reinstate it, and started Android Settings in a parent session. With three seconds left in a compressed session, Android returned to the locked launcher. The test released the allowlist afterwards. This covers a running agent. Process death, long idle periods and the inexact alarm fallback require separate validation.

## First-parent browser workflow

Run `python tests/browser_home.py` with the test requirements, Playwright 1.58.0 and an installed Chromium browser. Set PLAYWRIGHT_CHROMIUM to its executable path if needed. This test starts an ephemeral, already-onboarded Home Assistant installation and creates a disposable local user. Test credentials stay inside the temporary fixture. The browser context is restricted to the loopback server. Its local certificate exception is confined to this test.

The local browser run logged in through the Home Assistant sign-in screen, designated the first parent, added a child, saved an override and verified the server received it. It opened the pairing image at 375 pixels wide and checked that the main content did not overflow. This does not validate a camera, screen reader or a production login provider.

## Recovering administrative access

If all users with the full Kids Phone permission set have been deactivated or deleted, the active Home Assistant owner can open Kids Phone and explicitly recover access. Recovery rechecks the directory under the household lock and records the action. Previously confirmed phones retain access. The panel preserves active delegated users and removes inactive grants and their pending enrollment records. Tests cover changed directory state and two simultaneous attempts.

## Two addresses and offline recovery

The HTTPS exercise forwards two emulator ports independently to one isolated Home Assistant instance. The phone saved the initial limit, lost both routes while a parent changed the policy and kept the initial limit offline. Restoring only the second route delivered the new limit. Restoring the first route and removing the second kept sync working. Both emulators still used loopback. Real Wi-Fi, cellular, external routing and captive portals remain unverified.

Set KIDS_PHONE_ZIP to the checked integration archive to also compare the installed agent and launcher APKs on each disposable emulator against the sibling package files before pairing. Install those exact APKs first, then the agent instrumentation APK from the same debug build. A fresh Gradle build can produce different debug bytes.

## Matched preview run

Both emulators were reinstalled from the same versioned debug bundle after an initial file comparison failed to confirm a launcher match. On-device SHA-256 checks matched all four installed files to the paired APKs. The subsequent two-phone test rechecked those hashes and passed enrollment, independent profiles, offline retention, route recovery, Companion freshness, one-time unlock and revocation. The browser and restart tests used the same integration archive. An assertion checks each imported component module resides in the temporary installation.

A separate run of the packaged launcher with the emulator SMS role retained both synthetic texts. The child saw one, the parent saw both, and after approval the child saw the new text without the previously hidden one. The offline PIN test rejected an immediate retry after a failed check. It accepted the correct PIN after the full elapsed-time delay.

## Single-use reward rehearsal

Use the fresh disposable owner setup in the package-specific test below, substituting `-e budgetTest reward`. Run before other fixture usage. Wait for startup and SIM setup to settle first. A system prompt interrupting the fixture stops foreground accounting. If the initial minute times out, check the resumed activity and usage events before repeating on a settled device. The test spends a real one-minute shared allowance, checks the app is excluded, then supplies a local test response with 20 seconds left on a one-minute reward. It reopens the app, repeats the delivery and waits offline for the original deadline. Inspect the dialer eligibility, lock task state and return to the launcher. This test isolates Android enforcement. Run the paired test separately to verify delivery from Home Assistant and withdrawal on sync.

The [household test](../tests/households.py) reuses a synthetic phone ID on two isolated servers and assigns two phones to one child on the first server. It also removes and restores a delegated parent's location right before attempting a zoned child's reward.

## Automated pause rehearsal

Follow the package limit setup below on a fresh disposable owner emulator. Substitute `-e budgetTest pause` for the package mode. This delivers a pause with 20 seconds remaining to the real kiosk while its optional activity is open, then checks locked Home, continued dialer eligibility and offline restoration. The separate `org.kidsphone.agent.AppPauseTest` checks malformed deliveries, cancellation, repeated IDs and restart calculations. The paired test uses the actual Home Assistant action and two phone identities. Keep those ephemeral pairing runs separate from the standalone foreground fixture.

## Package-specific budget rehearsal

Use a fresh, disposable Device Owner emulator with both debug apps, both instrumentation APKs and the optional fixture built with `-PwithInstallFixture :fixture:assembleDebug`. Keep the screen awake. The test uses the next full minute of recorded fixture usage, a shared day of 1440 minutes and no default per-app cap. It verifies the fixture reached the foreground and the launcher returned after expiry, with the dialer still eligible. The same test checks that 15 extra shared minutes cannot reopen the app. Run before pairing because the test refuses enrolled devices.

```sh
adb -s "$ANDROID_SERIAL" shell appops set org.kidsphone.agent GET_USAGE_STATS allow
adb -s "$ANDROID_SERIAL" shell am instrument -w -e class org.kidsphone.agent.LiveBudgetTest -e budgetTest package org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
for mode in deny allow; do
  adb -s "$ANDROID_SERIAL" shell appops set org.kidsphone.launcher GET_USAGE_STATS "$mode"
  adb -s "$ANDROID_SERIAL" shell am instrument -w -e class org.kidsphone.launcher.TimeLimitsTest -e usage "$mode" org.kidsphone.launcher.test/androidx.test.runner.AndroidJUnitRunner
done
```

## Foreground timer and extra-time requests

On an API 36 disposable Device Owner emulator running the Android changes from `731d64f`, the synthetic optional activity was in the foreground with a one-minute individual cap. The instrumentation test observed the remaining time reach zero, removal from lock task packages, continued lock task, and retention of the dialer and launcher. A separate denial run checked optional app removal without usage access. Approval history and parent expiry from Settings passed again.

Repeat on an empty disposable Device Owner emulator with the launcher, agent and agent debug test APK installed. Use the emulator selection checks in [deployment](../DEPLOYMENT.md). Keep the screen awake. These tests reject non-emulator models and non-fixture preferences. Do not run them on an enrolled phone.

```sh
for mode in deny allow; do
  adb -s "$ANDROID_SERIAL" shell appops set org.kidsphone.agent GET_USAGE_STATS "$mode"
  adb -s "$ANDROID_SERIAL" shell am instrument -w \
    -e class org.kidsphone.agent.LiveBudgetTest -e budgetTest "$mode" \
    org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
done
```

Expect two one-test passes. The allowed run can take over a minute. Delayed alarms, multiple windows, clock changes and physical app behavior remain open.

The HTTPS pairing test requests extra time, approves five minutes and checks that the same phone receives the bonus without opening an adult session. It verifies a second sync cannot increase the deadline, then simulates expiry by advancing the fixture to the end of the grant. The phone stays in kids mode. Event sharing starts off and a guest cannot turn it on. After the parent opts in, the server emits one event containing only the request kind.

## Configured app controls

Run the mobile panel rehearsal in `tests/browser_home.py`. The test sends a synthetic report with a permitted app and an unlocked kiosk, then changes just the lock state. The allowlist label must stay the same. Only a recent report for the current revision with Device Owner, managed kids mode, default Home, an active lock, no recorded interruption and both guards may show the matching safeguards message. The browser checks the expanded list at mobile width. These reports exercise dashboard interpretation. Verify actual launches separately on Android.

On the isolated API 36 emulators, install both debug applications and both debug test APKs. The launcher test APK contains a launchable test activity independent of the launcher. Use a fresh ordinary emulator and a separate fresh Device Owner emulator. For each, follow the serial selection checks in [deployment](../DEPLOYMENT.md), then run these tests before enrollment.

```sh
for suite in ParentAppsTest AppBlocksTest; do
  adb -s "$ANDROID_SERIAL" shell am instrument -w \
    -e class "org.kidsphone.agent.$suite" -e parentAppsTest yes -e appBlocks yes \
    org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
done
```

Both suites passed on both emulators. The owner run checked package suspension through Android's package manager, parent restoration, reapplication, Hide, preservation of a pre-existing suspension and dialer access. The ordinary run checked that the requested block left the test app unsuspended. The app details action resolved to an explicit system target only during a valid parent session for an eligible configured package. The emulator image supplied a license checker without a Play listing handler. A store installation, uninstallation, publisher verification and third-party behavior remain separate tests.

### Temporary app overrides and removal

Use a separate fresh, unpaired KidsPair Device Owner emulator with both debug apps, the Agent instrumentation APK and the disposable fixture. Select its serial using the checks above, enable exact alarms and keep the screen awake away from midnight. The test uses an accelerated period and real Android time.

```sh
(cd android && gradle -PwithInstallFixture :fixture:assembleDebug)
adb -s "$ANDROID_SERIAL" install -r android/fixture/build/outputs/apk/debug/fixture-debug.apk
adb -s "$ANDROID_SERIAL" shell appops set org.kidsphone.agent SCHEDULE_EXACT_ALARM allow
adb -s "$ANDROID_SERIAL" shell am instrument -w -e periodApps disposable \
  -e class org.kidsphone.agent.PeriodAppsTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Require one passing test. Use English for the Launcher text checks. The fixture starts with a local opening time six seconds ahead and no active period. Check that Home displays the pause notice, Android lifts the suspension at opening and the shortcut returns before the 15-second retry. A subsequent background assignment during closed hours must keep the fixture outside the allowlist and unsuspended. Check that a temporary Required list suspends the inherited app and that the app returns when the period ends without another policy update. Removing the last assignment must suspend the eligible app in kids mode. A permanent exclusion must clear local approval. The test also checks re-adding, local preparation, parent access and release.

### Automatic reports at period changes

Start a fresh, disposable, account-free KidsPair emulator on port 5586 for each run. Use the debug Agent as Device Owner, install its matching instrumentation APK, Launcher and disposable fixture, and enable exact alarms as above. Leave the Agent unpaired with an empty data directory. Use the repository Python test environment with ADB on the path.

```sh
PYTHONPATH=. KIDS_PHONE_PERIOD_REPORT=1 python tests/hosted_android.py
# Discard the first emulator and repeat setup on a fresh image.
PYTHONPATH=. KIDS_PHONE_PERIOD_REPORT=offline python tests/hosted_android.py
```

Leave Phone permission ungranted. The harness pairs with a temporary TLS service and sets School to begin at the next minute boundary. It first requires a report showing uninstall blocked for the Everyday app and checks that Android resumed the fixture in a locked task. Run away from midnight because the fixture uses a 00:00–23:59 access window. With the same revision, it then waits for Android suspension, removal from lock-task permissions and an automatic School report. In the offline run, it removes both management routes, enables airplane mode and checks Android suspension and return to the locked launcher before restoring only the secondary route and the radios. The dialer must retain lock-task permission. The server must receive the changed status without a manual sync.

The parent readback must initially show a working dialer with Phone permission missing. In the online run, wait for the School report with Phone permission still missing. Grant access while locked Home is visible. Within the eight-second polling window, require a positive parent readback without another period change, policy edit or manual sync. In the offline run, grant permission after disconnecting both routes. Require the server to retain its last confirmed state during disconnection and confirm the grant after reconnecting through the secondary route. Cleanup revokes the fixture grant and verifies the result. Discard the emulator after each run, including on failure.

### Weekly app break from hosted management

Use the same fresh setup as the period test above. Run `PYTHONPATH=. KIDS_PHONE_PERIOD_REPORT=weekly python tests/hosted_android.py` at least five minutes before midnight. The hosted parent assigns the required fixture for Everyday and saves a weekly break beginning at the next minute boundary. Require an initial support report, a foreground fixture under lock task and then automatic suspension and locked Home. The policy revision and Everyday assignment must remain unchanged. Verify that removal stays blocked and the dialer remains permitted. Discard the emulator afterward.

## Low storage during installation

Prepare the two [paired update emulators](platform-updates.md#prepare-a-test-pair), including the version 1 APKs, target pair directory, ZIP and Device Owner on port 5586 only. Build the fixture and run from the repository root.

```sh
(cd android && gradle -PwithInstallFixture :fixture:assembleDebug)
KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_GUARD_TEST=1 KIDS_PHONE_INSTALL_FIXTURE=1 \
  .venv/bin/python -m pytest -q tests/test_pairing.py
```

Keep `KIDS_PHONE_PLATFORM_DIR` and `KIDS_PHONE_ZIP` set. The agent copies a verified fixture APK to Android, flushes the write and ends parent access before claiming approval. Cleanup must leave the active file and installer session intact while the submitting process owns them. The instrumentation process then stops itself. The server must retain the approval and the fixture app must remain absent. A different process checks that startup reconciliation removes the staged file and recorded unfinished session before retrying.

Run the same rehearsal on a fresh pair with the following flags to include the managed recovery check. Keep the fixture, target directory and ZIP from above. The reboot step restarts only the account-free owner emulator.

```sh
KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_INSTALL_FIXTURE=1 KIDS_PHONE_UPDATE_RELOCK=1 KIDS_PHONE_UPDATE_REBOOT=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The single APK exercise also stops the Agent after the server consumes approval and before Android commit. Verify that Home returns to lock task before the next test process starts, both guards are active, the old parent session is closed, the installer session and staged file are gone and the fixture is absent on both devices. The Agent must have no remaining approval after sync. Issue a new approval for the retry. The paired upgrade then repeats its own interruption and reboot checks.

The fixture overrides only the free-space reading for three attempts per path. One drops below the 64 MiB reserve after data reaches the cache, during the second file for paired updates. The second drops after Android opens the installer sessions. Both must report a storage failure, leave no new sessions or staged APKs, and preserve approval for a retry. The third drops after Home Assistant consumes the approval. Both paths must save the storage message, abandon all new sessions, remove staged files and show no reusable approval after sync. The host verifies the fixture is absent and both phones retain the original platform hashes before issuing fresh approvals. The successful retry uses real Android installation and isolated Home Assistant approvals. A separate assertion checks nested ENOSPC error handling. These checks do not fill the disk or reproduce flash failure.

## Local APK installation rehearsal

Use only the disposable two-phone setup above, with the first emulator provisioned as Device Owner and the second an ordinary install. Start with no fixture installed. The optional Gradle project builds an unrelated, no-permission application. The preview bundle excludes it.

```sh
(cd android && gradle --no-daemon -PwithInstallFixture :fixture:assembleDebug)
KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_INSTALL_FIXTURE=1 .venv/bin/python -m pytest -q tests/test_pairing.py
```

The test derives the fixture fingerprints locally with apksigner and SHA-256. This is synthetic test evidence only. Parents must verify publisher information independently as described in [the installation guide](local-apk.md). The harness delivers bytes through instrumentation and enters a synthetic parent session. It does not exercise the file picker or enter a real recovery PIN. The child requests a catalog app. The server approves the request, then the harness confirms the phone has neither an APK approval nor an installed package. A separate approval for the exact file includes the reviewed request ID. An altered file, wrong signer and wrong version fail. Android must confirm installation and the launch rule must remain restricted. It verifies the second device never receives the app. Start fresh disposable emulators for a repeat run.

Repeat on fresh emulators with `KIDS_PHONE_DIRECT_APK=1` in addition to both flags above to cover the independent parent-directed Hide workflow. The same archive and signer checks apply.

On the ordinary emulator with no fixture installed, run the following after the pairing harness. Use a disposable, English-language test image with no personal data. The first command prepares local synthetic preferences. The second taps the request controls, supplies a local synthetic decision without a network connection and tests the parent screen, wrong request ID and deadline expiry. It does not open a store.

```sh
adb -s emulator-5588 shell am instrument -w -e class org.kidsphone.agent.OfflineTest org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5588 shell am instrument -w -e installUi yes -e class 'org.kidsphone.agent.AppRequestUiTest#installationReviewDoesNotAllowLaunch' org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Require one passing test from each command. Discard the emulator afterwards.

The request and exact file approval rehearsal passed on Android 12 and 16. Android 12 also passed the independent parent-directed variant. Both ordinary installation UI runs passed. The isolated mobile browser verified that cancelling the file approval left the review window intact. These tests used a disposable APK, without a real Play account or purchase.

## Incoming calls under lock task

Use a fresh disposable English-language KidsPair API 36 emulator with one simulated modem, Google Phone as the default dialer, no accounts, no paired household and the standard Agent as Device Owner. Install the matched Agent, Launcher and Agent test APK. Leave Agent Phone permission ungranted. Run `python3 scripts/check_incoming_call.py 5590` for emulator-5590.

The harness temporarily grants Phone access, prepares a synthetic kiosk and injects two calls using only the emulator modem. It checks the foreground dialer and actual incoming control before swiping, verifies the modem goes off-hook on Answer, simulates remote hangup, then tests Decline. Require locked Home after each call, release of the kiosk and restoration of the permission. Discard the emulator afterward, including after failures.

For all nine calls, start with a fresh read-only emulator without a screen lock. Install the inert fixture APK built with `-PwithInstallFixture :fixture:assembleDebug` from the Android project. Run `python3 scripts/check_incoming_call.py 5590 --extended --interruptions --secure` once in place of the basic command.

* `--extended` stops the background Agent with the approved fixture in front. Verify a new Agent process during ringing and return to the fixture after Decline. On the next answered call a local test policy withdraws the fixture. Verify suspension, continued call and return to locked Home. Then check that a call wakes the sleeping display.
* `--interruptions` revokes and restores Phone permission while the kiosk is locked. Check the Agent's local report and the warning below Phone on Home at both transitions. Require the Phone button to remain visible. Answer after restoration and use Google Phone's End call control. Both idle state and Home must be observed before the host cleans up the call. Then cancel a ring while Home is still visible and another after the dialer appears. Sample locked Home for three seconds after each cancellation to detect a delayed call screen.
* `--secure` creates a random Android PIN inside instrumentation. Verify the keyguard stays locked during ringing, Answer and remote hangup, then unlock to kiosk Home. The PIN remains configured. Discard the emulator even on failure and use a fresh image for each run.

This exercises local policy application. Verify remote delivery and carrier behavior separately. The emulator accepted a second ring command during an active call, but Android Telecom still reported just one active call. Leave call waiting open until two distinct calls are observed.

On the API 36 image, the original kiosk hid the heads-up call banner. Calling Telecom immediately at broadcast delivery also left Home visible. Waiting 1.2 seconds and checking that ringing continued exposed the system controls. Two complete runs passed with the final harness. This timing may vary with the dialer and handset. No carrier or emergency call was placed.

## Kiosk protection

Use an otherwise unconfigured disposable owner emulator with both debug applications and both instrumentation APKs installed. Check the serial and owner before running. The test temporarily sets and restores the outgoing-call restriction, verifies that kiosk preparation refuses it, then opens the dialer from the Launcher without dialing. Require locked mode in both the default Phone app and Home after returning. The ordinary Launcher test also checks for an empty dial intent with no extras.

```sh
adb -s emulator-5586 shell am instrument -w -e kioskGuards yes \
  -e class org.kidsphone.agent.KioskGuardTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5588 shell am instrument -w \
  -e class org.kidsphone.launcher.HandlerTest \
  org.kidsphone.launcher.test/androidx.test.runner.AndroidJUnitRunner
```

The owner test passed on a freshly enrolled emulator and an upgraded one after reboot. It opened an external activity in parent mode, checked removal of the old parent task on relock and saw Android's blocked-app activity on a new attempt. It verified the dialer opened while locked, repaired a removed installation restriction and preserved a pre-existing VPN restriction on restoration. HandlerTest checked package classification on the ordinary emulator. These tests leave real calls, secure lock screen previews, vendor UI and third-party apps unverified.

Set `KIDS_PHONE_GUARD_TEST=1` alongside `KIDS_PHONE_PAIR_TEST=1` in the two-phone rehearsal to request Settings as an allowed app and verify the integration receives a reserved result, both protections and locked kids mode. Run only on fresh test profiles. The combined installation and protection run passed with the packaged integration. This temporarily sets a persistent Home preference on the first emulator and releases the test kiosk before revocation.

## Read-only contacts and calendar

Use a fresh KidsPair emulator with no accounts, in child mode with the test kiosk released. Install both apps and the launcher test APK. The opt-in test adds synthetic local records and grants read access to the launcher. Discard the ephemeral emulator after the test.

```sh
serial=emulator-5586
adb -s "$serial" emu avd name | tr -d '\r' | grep -qx KidsPair || exit 1
adb -s "$serial" shell dumpsys account | grep -q 'Accounts: 0$' || exit 1
# Start with empty Agent data and the debug instrumentation APK for each app.
adb -s "$serial" shell am instrument -w -e workspaceTest disposable \
  -e class org.kidsphone.agent.WorkspaceFixture \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$serial" shell am instrument -w -e workspaceTest disposable \
  -e class org.kidsphone.launcher.WorkspaceTest \
  org.kidsphone.launcher.test/androidx.test.runner.AndroidJUnitRunner
```

The test passed on both owner and ordinary emulators. The owner emulator started without either read permission. The ordinary emulator already had contact access through its SMS role. Missing access led to the parent setup prompt. After dropping fixture setup privileges, the test checked that the launcher had neither write permission. It read the child screen through Android accessibility and verified the contact name and number and the event title. Those rows were static and the separate contact email, event description and location were absent.

The expanded checks require the second phone number to remain visible without its email-like name, private and confidential events to show Busy, a public title with an address to show Calendar event and a public all-day event to keep its label. Hidden calendars and canceled events must stay absent. While each view is open, a synthetic provider edit must replace the old number or remove the former event title within eight seconds. Other free text remains visible. These checks use local provider data. Workspace account synchronization, parent editing and the contents of other apps still need separate verification.

### Calendar write permissions

Use a separate, fresh KidsPair emulator with zero accounts, no owner, both debug apps and their instrumentation APKs. Confirm the target with the checks above. The synthetic policy grants editing on Demo and read access on Reference. Both local calendars grant owner access at the provider level.

```sh
serial=emulator-5586
for permission in READ_CALENDAR WRITE_CALENDAR; do
  adb -s "$serial" shell pm grant org.kidsphone.launcher android.permission.$permission
done
adb -s "$serial" shell am instrument -w -e calendarWrite disposable -e class 'org.kidsphone.agent.WorkspaceFixture#calendarPolicy' org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$serial" shell am instrument -w -e calendarWrite disposable -e class 'org.kidsphone.launcher.WorkspaceTest#allowedEvent' org.kidsphone.launcher.test/androidx.test.runner.AndroidJUnitRunner
```

Require one pass per command. Verify creation, duration-preserving edits, rejection of stale edits, read-only access, address-like title rejection and title-free reminders. Adding a guest must remove the event from the edit list and invalidate the earlier selection while keeping the event readable. Discard the emulator. This covers the Android local provider only.

### Read-only lists in locked kids mode

Use a separate fresh KidsPair emulator with no accounts, a newly provisioned Device Owner and both matching apps. Install the agent instrumentation APK. Leave the launcher process running. Starting instrumentation against the launcher directly can stop the task under test. The agent test first exercises [managed offline recovery](#managed-offline-unlock-and-immediate-return), then observes the launcher through Android accessibility.

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e managedPin yes -e workspaceTest locked \
  -e class org.kidsphone.agent.ManagedPinTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell dumpsys activity activities | grep -E 'mLockTaskModeState|ResumedActivity.*kidsphone'
```

The agent-driven rehearsal passed on Android 12 and 16. Require one passing test and locked Home at the end. The test checks Android lock task state and absence of a parent session while reading both lists and after both provider edits. The ordinary launcher test additionally checks all-day formatting and the full set of returned calendar rows. Both tests use temporary shell privileges only to write synthetic fixtures. Neither release app requests permission to write those records. Discard the disposable emulator after each run.

## VPN outage and local rollback

Run `python3 scripts/check_vpn_outage.py` only on a disposable API 31 or 36 KidsPair emulator at emulator-5590. Select `--port 5586` or `--port 5588` for a disposable owner on either alternative port. Run one emulator test at a time because all instances share a fixed host endpoint. Install both debug apps and their instrumentation APKs. Provision the agent as Device Owner with no accounts, pairing, kiosk or existing network policy. Start with automatic Private DNS and no VPN. The test requires the Cloudflare Families provider to be reachable and loopback port 18468 free for both TCP and UDP on the host. It changes actual Android network policy on the emulator. Discard the disposable instance if interrupted.

Add `--reboot` to restart that emulator while the test VPN has no tunnel. After confirming a different boot and completed startup, the fixture checks the saved setup and both traffic paths before opening a parent session. It then releases the setup and checks recovery. Android 16 once signaled boot completion before a route existed. Only the first post-boot UDP connect can retry a missing route (ENETUNREACH) for up to 15 seconds before sending. Denials, timeouts and missing replies still fail. The extra Agent probe must reach the host on both protocols. This samples the post-boot state and leaves traffic during startup, live tunnel reconnection and cellular transitions unverified.

Use `--tunnel` in a separate run to bring up an Android VPN interface for the Launcher test UID, close it under lockdown and bring it back. The test service answers a single fixed UDP marker at the documentation addresses `192.0.2.1` and `2001:db8::1` on port 18469. It discards all other traffic and never forwards packets. Both echoes must work on each connection and both must fail after close. Route readiness has a bounded wait on connection only. The Agent must still reach the host over TCP and UDP in all three states. After the final close, the test disables the VPN service component while leaving the provider package installed. Require an Android VPN assignment, a failed setup match, blocked ordinary traffic and working Agent traffic. Parent rollback must still work. The host must see exactly eleven connections and eleven datagrams across the full run.

For a separate managed rehearsal use a fresh, unpaired owner emulator with empty Agent preferences. Install the disposable fixture before starting. Substitute the selected disposable emulator port if needed.

```sh
(cd android && gradle -PwithInstallFixture :fixture:assembleDebug)
adb -s emulator-5586 install android/fixture/build/outputs/apk/debug/fixture-debug.apk
python3 scripts/check_vpn_outage.py --port 5586 --managed
```

The managed test permits the fixture, enters kids mode and confirms the fixture is the resumed activity in lock task before disabling the VPN service. It samples Android lock task, parent access and dialer permission with a 50 ms pause between reads. Require at least ten samples. The measured samples cannot rule out interruptions between reads. The test waits up to 12 seconds for Android to suspend the fixture and remove its lock-task permission. Only the Agent, Launcher and dialer may remain permitted. The Launcher must resume locked Home and stay there when permission returns. Compare the Agent’s app and guard reports against Android before, during and after suspension. After restoring the component, wait up to 12 seconds for the fixture to return. The host requires both timing observations from Android. Each measures from the component change request through the first successful check and includes any intervening traffic probes. No manual sync or forced policy check is used. These are test timeouts, not guarantees of reaction speed. The setup check covers service availability and Android settings. An enabled service can still have a disconnected tunnel.

The agent test APK leaves its VPN disconnected unless the signed Agent explicitly starts this fixture. A bound service in the launcher test APK runs under a separate app UID. It requires the signature permission and verifies the agent UID and signer on every Binder call. Neither the service nor the disconnected VPN fixture is included in the deployable apps. The two clients use TCP and UDP with a fixed one-byte test response on host loopback through the Android emulator network. The test uses the [emulator host alias](https://developer.android.com/studio/run/emulator-networking) without DNS or ADB port forwarding.

In the recovery regression, the test temporarily replaces the expected DNS name in the disposable agent's local recovery record while Android retains the original provider. A restore attempt must preserve the provider, settings restrictions and existing VPN lockdown. The fixture restores its record before normal rollback. The separate NetworkTest checks refusal during a kiosk guard transition. Android 12 and 16 passed both tests. This models a mismatch without asking Android to connect to a second provider.

On Android 12 and 16 both clients reached the endpoint initially. The agent applied strict DNS and always-on lockdown through the parent workflow. During the outage the ordinary test app failed all three attempts on each protocol and the management agent succeeded three times on each. After local rollback Android reported automatic DNS and no managed VPN. Both clients connected again. In each run the host independently counted seven TCP connections and seven UDP datagrams. The datagrams identified the two test clients, so the host also checked the exact order and absence of ordinary traffic during the outage. Each emulator passed twice.

Host checks use IPv4 TCP and UDP to a single endpoint. The exception applies to the entire agent package. It does not limit the agent to specific hosts. This run cannot establish filtering quality, third-party VPN reconnection, continuous coverage between probes, system exemptions, external IPv6 routing or carrier behavior.

## Enrollment recovery

The two-phone run injects a single HTTP 503 after Home Assistant commits a pending device. The other address sees a consumed ticket. A second emulator cannot redeem it. The harness shuts down Home Assistant and starts a new process from the same test directory. Another Android instrumentation process resumes using the original agent preferences. A test run identifier selects those preferences. The server receives no copy of the phone's local credential from the harness.

The agent refuses replacement outside a parent session. Ordinary sync returns pending without a code. The test unlocks a synthetic parent session, requests a replacement, checks that an ordinary sync leaves it valid and enters the replacement through the parent WebSocket. After confirmation the original phone receives its assigned policy. The local directory and Android test profiles are disposable.

The browser test uses a generated in-memory ticket and the real HTTPS phone endpoint. It checks malformed input, one wrong code, remaining attempts, clearing the input, an uppercase retry and subsequent policy delivery. Separate integration tests cover storage failure, disabled issuer, legacy error responses and removal after the last attempt. These tests do not exercise the camera or recovery after loss of the Android Keystore key.

## Untrusted server and missing credential

The two-phone rehearsal changes a weekday budget from 60 to 40 minutes while the first phone still has the older policy. With both HTTPS routes live, it trusts an unrelated temporary certificate authority for one sync. It then hides the stored enrollment proof using a test-only Android preferences wrapper, checks both parent and child responses and verifies that an enrolled phone cannot restart pairing or issue a replacement code.

The harness counts calls to the real household phone handler without retaining arguments. It expects zero calls across both failures. It then disconnects both routes and checks the original policy again. Reconnecting the secondary route with the original credential and trust settings must deliver the new policy in one call. This simulates an unreadable proof. It does not remove or invalidate an Android Keystore key.

## Household isolation

Run `python tests/households.py` with the same dependencies as the isolated Home Assistant test. It starts two independent Home Assistant processes with separate temporary configuration directories, identity stores, TLS authorities and parent sessions. Each installs the packaged integration. The clients use synthetic identities over HTTPS. This checks the server boundary independently of Android.

The first household enrolled two clients for the same child. The other enrolled a client with the same child name and one matching device identifier but a different credential. Each rejected the other household's tickets and credentials. A policy edit updated both clients in the first household and left the other household unchanged. The same unlock request identifier received opposing decisions on the two servers. The second phone in the first household could not retrieve its sibling device's approval. Revoking one client left both other clients able to sync.

## HACS custom repository

Run from a trusted checkout matching the public main branch, in a disposable Python 3.13 environment. For a pushed staging commit, set `export KIDS_PHONE_HACS_REF=$(git rev-parse HEAD)` to test that exact revision. The client registers the public repository and checks every installed component file against the local archive before loading it. The restart check verifies a child and assigned policies. This check reaches GitHub without a user token. It starts a temporary Home Assistant instance, uses the actual HACS repository client and installs only in the temporary configuration. It is opt-in because it downloads live public content and depends on GitHub availability and anonymous rate limits.

```sh
set -eu
python -m pip install -r tests/requirements.txt aiogithubapi==26.0.0 backoff==2.2.1
mkdir -p .lab
export HACS_TEST_ZIP="$PWD/.lab/hacs-2.0.5.zip"
curl -fsSL --retry 2 https://github.com/hacs/integration/releases/download/2.0.5/hacs.zip -o "$HACS_TEST_ZIP"
python tests/hacs_home.py
```

To check the actual integration ZIP from the [matched local bundle](../DEPLOYMENT.md#build-a-matched-local-bundle), run the following from the same shell after building. Keep the reviewed HACS client path in HACS_TEST_ZIP. The test rejects a different ZIP before comparing the downloaded files.

```sh
export KIDS_PHONE_HACS_REF="$(git rev-parse HEAD)"
candidate="$(realpath "$bundle"/kids_phone-*.zip)"
test -f "$candidate"
KIDS_PHONE_ZIP="$candidate" python tests/hacs_home.py
```

The script verifies the HACS client archive against the SHA-256 recorded from the tested HACS 2.0.5 release before extraction. Investigate a mismatch before running a new version. The expected results are `PASS HACS installed files`, `PASS HACS installation and active household` and `PASS restart and retained child`.

With Home Assistant 2026.2.3, HACS registered the public Kids Phone repository as an integration and downloaded main. Its installed files matched the integration ZIP generated from the checkout, including the icon and translations. Home Assistant completed the config flow, served the panel, accepted the first parent and saved a child override. A second Home Assistant process retained the override and one config entry. The test invokes the HACS client directly. It does not cover the HACS user interface, OAuth setup, default catalog inclusion, a tagged release or an upgrade through HACS.

## Android 12 compatibility and SMS role changes

Two API 31 Google APIs ARM64 emulators completed the packaged HTTPS pairing rehearsal with the installation fixture and kiosk checks enabled. The first was provisioned as Device Owner. The second used ordinary installation. Both passed app controls and read-only provider tests. The owner passed parent expiry, restricted activity blocking, dialer access while locked, denied usage access and foreground budget cutoff. The test identifies the Android block notice by its exact activity name under either supported foreground activity field in the system dump. The outage probe requires API 34 or later and was excluded from the API 31 run.

After pairing tests on the disposable **ordinary** emulator on port 5588, keep both debug apps and both instrumentation APKs installed. Use a fresh KidsPair AVD with no accounts, owner or personal messages. The following test replaces synthetic setup preferences, changes the default SMS role and injects synthetic inbound emulator texts. It leaves the launcher holding the SMS role on success. Discard this test instance afterwards.

```sh
python3 scripts/check_sms_role.py
```

For unapproved senders, disabled texting and excluded groups, the probe checks for one retained inbox row with both read and seen flags set. It compares active Android notification keys against a pre-delivery baseline until at least three seconds after observing retention. An unrelated new alert also fails the run, so use an idle emulator. Sampling can miss transient alerts or updates under existing keys. Badges, sound, vibrations, mirrors and lock-screen privacy require the [two-phone check](../PHYSICAL_DEVICE_TESTING.md#two-phone-texting-check).

Use `--port 5590` for an additional ordinary KidsPair emulator. The default is port 5588. The check uses the same authorization function as the SMS composer. It tests an approved number, a second number before and after approval, parent access, a multi-recipient string, invalid text and loss of the SMS role. It never calls the send operation.

The complete SMS role and recipient check passed on the API 31 and 36 ordinary emulators. The check reads launcher controls in memory. It requires a visible approved message, removes the SMS role while the inbox is open, checks the parent setup prompt and restores the role. Parent mode must show the earlier unapproved text. After approval, kids mode must show the new text and withhold the old one. This tests the launcher only. Another SMS app may handle messages and notifications during role loss. No carrier SMS is sent.

## Paired update acceptance

A clean local checkout of `9f94e0d` produced the same debug APKs, integration ZIP and checksum list as the working checkout with the same cached toolchain and debug signing identity. This checks local repeatability only. HACS 2.0.5 downloaded the public integration and the isolated server retained the test child after restart.

The [replacement test](platform-updates.md#check-automatic-return-during-replacement) passed on fresh API 31 and 36 pairs. Both reported the locked launcher before host verification, cleared the active parent session and retained both protections. On API 36, early provisioning sometimes failed while Android was starting, even with no listed accounts. A separate run failed during policy sync. The successful retry used fresh emulators, waited another 65 seconds after boot completion before installation and another 10 seconds after provisioning before running the test. Treat those delays as observations. Verify readiness and discard a disposable instance if provisioning fails. Never remove accounts or administrators to force this test onto a real phone.

On the ordinary API 36 sibling, recipient filtering, synthetic inbound SMS, role loss and recovery, approval history and the read-only provider checks passed after pairing. These checks do not establish real carrier delivery, Google Workspace sync or uninterrupted protection while Android replaces a running app.

## Weekly pauses and school-zone fallback

Use a fresh disposable Device Owner KidsPair emulator with no Android accounts, paired household or existing kiosk policy. Install both debug apps and the agent test APK. Build the disposable fixture with `(cd android && gradle -PwithInstallFixture :fixture:assembleDebug)`. With the screen unlocked, run the following from a shell with the disposable serial selected. Avoid starting within three minutes of local midnight or a clock change.

```sh
set -e
test "${ANDROID_SERIAL:?Select the disposable owner emulator}" = emulator-5586
adb -s "$ANDROID_SERIAL" emu avd name | tr -d '\r' | grep -qx KidsPair
adb -s "$ANDROID_SERIAL" shell dumpsys account | grep -q 'Accounts: 0$'
adb -s "$ANDROID_SERIAL" shell dpm list-owners | grep -q org.kidsphone.agent
adb -s "$ANDROID_SERIAL" install -r android/fixture/build/outputs/apk/debug/fixture-debug.apk
adb -s "$ANDROID_SERIAL" shell am instrument -w -e class org.kidsphone.agent.SchoolZoneTest -e schoolTest disposable org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell am instrument -w -e class org.kidsphone.agent.LiveBudgetTest -e budgetTest break org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Expect two separate one-test passes. The zone test uses an injected weekday clock and synthetic Android location samples. It observes a real foreground test activity leave the kiosk, checks that the launcher returns and verifies that missing, stale or uncertain observations restore eligibility. It does not test GPS acquisition. The weekly test uses the running phone clock and a real one-minute pause. It requires removal within ten seconds of the boundary, checks that extra minutes cannot open the app, and waits for eligibility to return without reapplying the policy. Discard the emulators after testing.

Both tests passed on Android 12. The paired HTTPS test checks the break on both phones and reports missing agent location permission on the owner. The mobile browser test saves a profile break, changes it for one child, then restores inheritance. These schedule and zone tests run without Usage access. Daily quotas are deferred. No real school or household is involved.

## Temporary schedule exceptions

Run the two-phone HTTPS exercise on fresh disposable KidsPair emulators. Use a current matched agent and launcher pair. The normal run checks the pending request, approval, repeated delivery and rejection after simulated boot identity loss. The extended run uses real agent preferences, requires Device Owner on port 5586 and leaves the second emulator as an ordinary installation. Select the empty emulators as in the pairing exercise, verify their names and boot state, dismiss the keyguard and keep the screens awake. Avoid the few minutes around midnight or a clock transition because those end the local interval. Use separate emulator sessions for installation and update tests.

```sh
(cd android && gradle --no-daemon -PwithInstallFixture :fixture:assembleDebug)
adb -s emulator-5586 install -r android/fixture/build/outputs/apk/debug/fixture-debug.apk
adb -s emulator-5586 shell appops set org.kidsphone.agent GET_USAGE_STATS allow
KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_EXCEPTION_TEST=1 .venv/bin/python -m pytest -q tests/test_pairing.py
adb -s emulator-5588 shell am instrument -w \
  -e class org.kidsphone.agent.ScheduleGrantTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

The test blocks the fixture during a break, requests a one-minute exception and disconnects the remaining management route after approval. It opens the app, observes its removal, checks dialer eligibility and requires a locked Kids Phone Home screen within five seconds of the offline test step returning. The host checks Android activity state separately from the agent. These samples cannot demonstrate continuous lock task. In one Android 12 run, the immediate lock check failed, then a separate activity inspection showed the launcher locked. A follow-up run exposed an earlier failure. Restarting agent instrumentation caused Android to kill Home because of a provider dependency. Home now uses a short-lived [unstable provider client](https://developer.android.com/reference/android/content/ContentResolver#acquireUnstableContentProviderClient(java.lang.String)) and falls back to a restricted empty snapshot if a policy read fails. The test now checks that Home is locked before and after the agent restart. Treat continuous confinement as an open validation item. The harness never places a call.

For the offline app exercise under forced deep idle, add `KIDS_PHONE_EXCEPTION_IDLE=1` to the same pairing command on a fresh pair. This simulates unplugging the managed emulator and turns its screen off after the fixture launches. The host checks the locked allowlist on idle entry and waits for the Agent's expiry and dialer assertions before waking it. The driver releases forced idle, resets simulated battery state and wakes the emulator. Discard the emulator if interrupted. Instrumentation runs during expiry, so this does not exercise process death.

On the Android 12 rerun at `0ce46f9`, the paired HTTPS exercise passed. The immediate removal sample reported locked and the launcher was observed 766 ms later. This is a single sample, not a latency guarantee.

On Android 16, a failed UiAutomation connection terminated the instrumented agent during the offline fixture. The fixture was still foreground about 24 seconds after the requested alarm deadline. A later check showed locked Home. The host now observes Android activity state independently, and policy provider startup reschedules local checks for an existing managed kiosk. This narrows the delay when Android restarts the process. If the agent stays down, delivery still depends on the system alarm. Repeat with process death, screen lock and battery restrictions before relying on time limits.

Two fresh local checkouts of `81681aa` produced identical debug APKs, integration archive and checksum manifest on the same workstation. Incremental APK bytes differed. The clean bundle passed the two-phone Android 16 exercise, including hash checks, interrupted enrollment, profile isolation, temporary access while disconnected, locked Home after withdrawal and revocation. The ordinary emulator passed both usage modes, local grant binding and synthetic SMS role tests. A preceding run failed the first policy sync after enrollment. The cause was not isolated. The passing run did not reproduce the original UiAutomation failure and cannot establish a maximum delay after a crash.

## Timer recovery after process death

Use a fresh, disposable, unlocked KidsPair emulator on port 5586 with no accounts. Follow the Device Owner setup in [deployment](../DEPLOYMENT.md). Install the agent, launcher, agent debug instrumentation and disposable fixture from the same checkout. Do not enroll a household. Keep the display awake and avoid midnight and clock transitions. The test changes real Android settings on this emulator. Discard the read-only emulator after the run.

```sh
(cd android && gradle -PwithInstallFixture :fixture:assembleDebug :agent:assembleDebugAndroidTest)
adb -s emulator-5586 install -r android/fixture/build/outputs/apk/debug/fixture-debug.apk
adb -s emulator-5586 install -r android/agent/build/outputs/apk/androidTest/debug/agent-debug-androidTest.apk
adb -s emulator-5586 shell appops set org.kidsphone.agent SCHEDULE_EXACT_ALARM deny
adb -s emulator-5586 shell am instrument -w \
  -e class org.kidsphone.agent.AlarmRecoveryTest -e timerPhase denied \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5586 shell appops set org.kidsphone.agent SCHEDULE_EXACT_ALARM allow
python3 scripts/check_alarm_recovery.py --reboot
python3 scripts/check_alarm_recovery.py --exit-test
python3 scripts/check_alarm_recovery.py --both
python3 scripts/check_alarm_recovery.py --both --parent
python3 scripts/check_alarm_recovery.py --idle-bedtime
python3 scripts/check_alarm_recovery.py --idle-period
python3 scripts/check_alarm_recovery.py --idle-grant app
python3 scripts/check_alarm_recovery.py --idle-grant schedule
python3 scripts/check_alarm_recovery.py --revoke parent
python3 scripts/check_alarm_recovery.py --revoke period
python3 scripts/check_alarm_recovery.py --revoke app
python3 scripts/check_alarm_recovery.py --revoke schedule
```

Run each idle command on its own fresh disposable owner emulator. The idle drills read the fixture’s Android package state separately from the kiosk allowlist. Require the package to be unsuspended at the start, suspended before wake and unsuspended again after release. The bedtime drill closes ordinary app hours after 50 seconds without shared periods or temporary approvals. The period drill keeps ordinary hours open so the shared period must cause the withdrawal. Port 5586 is the default. For a second independent KidsPair instance use `--port 5594`. The grant tests create a local pending request, apply a synthetic approval with 50 seconds remaining and launch the fixture. They check that the Agent and Launcher are absent shortly before expiry. The host checks the Android allowlist without starting the apps and requires removal while the device remains asleep in deep idle. An eight-second observation window is a test threshold, not a delivery guarantee. The separate paired test covers Home Assistant approval.

For overlapping approvals, install the ordinary fixture first. On a fresh owner emulator with the matching debug apps, instrumentation and exact alarms, install the second copy alongside it. The final build restores the default fixture output for subsequent exercises.

```sh
(cd android && gradle -PwithInstallFixture -PsecondFixture :fixture:assembleDebug)
adb -s emulator-5586 install -r android/fixture/build/outputs/apk/debug/fixture-debug.apk
(cd android && gradle -PwithInstallFixture :fixture:assembleDebug)
python3 scripts/check_alarm_recovery.py --idle-grant overlap
```

The second app needs both an app approval and a schedule exception. The foreground fixture needs only the exception. Both processes exit before the first cutoff. The host checks that the second app alone leaves lock task after 30 seconds, then the foreground app after 50 seconds. It checks locked Home and the dialer on wake.

These recovery tests need no Usage access. The idle case also runs independently with the fixture, Device Owner and exact alarms. Use a disposable emulator with no accounts. Allow up to two minutes away from midnight and clock changes. The fixture keeps ordinary hours open and starts a five-minute shared period at a whole minute. It ends both main processes, simulates battery use and forces deep idle. Require the test app in the locked allowlist before the cutoff and absent while still asleep afterward. The script restores power state, checks locked Home and dialer access and releases the test kiosk. Discard the emulator after any interrupted run.

Run the boundary tests with the installed Agent instrumentation APK.

```sh
adb -s emulator-5586 shell am instrument -w \
  -e class 'org.kidsphone.agent.StudioTest#wakeupAcrossClockChanges,org.kidsphone.agent.StudioTest#restrictionWakeups' \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Use a fresh emulator per scenario if a test is interrupted. The reboot case actually restarts the disposable emulator and checks for the locked fallback task and local cutoff. The exit case opens Settings before entering kids mode and terminates Home, then fails if it samples Settings or an unlocked state before Home recovers. The Android 12 test image disallowed the debug process signal. Use the reboot case there and keep process-death coverage separate. Never disable platform protections to run the test.

The four `--revoke` tests keep the screen on. The app and schedule variants exercise the same temporary approvals as the idle tests. Each requires an exact alarm, a separately scheduled fallback and an earlier check. The harness stops the main Launcher, revokes exact alarm access, checks that the Agent exited and the fallback survived, then watches for an Agent restart before expiry. For grants, require early withdrawal and refusal of new requests. For parent sessions and shared periods, require locked Home within ten seconds of the deadline. It restores exact access before checking the dialer and releasing the kiosk. These tests do not establish a maximum delay.

For the deep idle revocation checks, run each command on a fresh disposable owner emulator with exact access enabled.

```sh
python3 scripts/check_alarm_recovery.py --idle-revoke app
python3 scripts/check_alarm_recovery.py --idle-revoke schedule
python3 scripts/check_alarm_recovery.py --idle-revoke app --grant-seconds 180
python3 scripts/check_alarm_recovery.py --idle-revoke schedule --grant-seconds 180
python3 scripts/check_alarm_recovery.py --idle-revoke app --late-revoke
python3 scripts/check_alarm_recovery.py --idle-revoke schedule --late-revoke
```

Single app and schedule tests with `--idle-grant` or `--idle-revoke` accept `--grant-seconds` from 30 to 3600. The default is 50. Add `--late-revoke` to request revocation 15 seconds before expiry and check that the emulator is still idle and the fixture still allowed at that point. Leave enough time before midnight or a time-zone transition for the chosen duration. Overlap keeps the two fixed cutoffs.

The host revokes access after sleep starts, checks that Android removed the exact alarm and stopped the Agent, then observes lock-task permission. If still allowed eight seconds after expiry, it records recovery on wake and fails the cutoff check even if locked Home recovers. Do not count recovery as on-time removal.

The denied phase expects one passing test. It checks the native setting target, the child access gate and the agent report. The process-death checks require exact access and observe the scheduled alarm before terminating debug processes under their own Android identities. The two-process case targets the main launcher and agent. The separate restricted fallback activity can remain alive. They sample the foreground app, lock state and process list, require locked Home within six seconds of the original deadline and check dialer eligibility. The parent case starts a real one-minute parent session and opens Android Settings. The child case uses a synthetic local closing time 50 seconds ahead. Omitting `--both` leaves the launcher running, which can restart the agent through a policy read. This exercise covers process death with the screen on. The parent test allows an early Agent restart for its scheduled check. Force-stop, permission loss during deep idle and OEM battery policies still need separate checks.

Android 16 observed locked Home 1,120 ms after terminating its main launcher process with Settings behind the kiosk. No sampled frame showed Settings or a lock exit. With the main launcher and agent absent at pre-deadline samples, locked Home appeared 1,932 ms after the optional-app deadline and 607 ms after parent expiry. These are individual observations. Both cases verified dialer eligibility and a deliberate parent exit. The Android 16 reboot check passed, and the equivalent Android 12 manual reboot showed the fallback task at index zero, local withdrawal, dialer eligibility and authorized release. Neither image had a personal account or carrier service. Android 12 process termination was not verified.

## Temporary SMS approval

The isolated mobile browser test checks profile defaults, a child override and inheritance, approval for a specific number and withdrawal on policy revision. An unlock-only guardian could neither see the number nor decide the request. The HTTPS pairing test on two ordinary Android 12 emulators and a mixed Android 16 pair (Device Owner and ordinary) confirmed only the requesting phone received temporary access. Its permanent list stayed unchanged.

On unpaired Android 12 and Android 16 test emulators, `python3 scripts/check_sms_role.py` exercised the default SMS role and the launcher's submission gate without placing a carrier send. An unapproved synthetic message was visible in parent mode only. Temporary approval exposed a new message. Forcing the local deadline into the past closed the open inbox and withdrew recipient access. A later permanent approval showed neither the original private message nor the temporary one. The script checks the open screen before starting launcher instrumentation because starting instrumentation closes that activity. These checks do not establish real carrier delivery or notification privacy.

On Android 12 and 16, the opt-in ContactPrivacyTest used the real agent input and request button on the disposable SMS emulator. It compared text and accessibility descriptions for a number with private traffic and a second number without any messages. The pending screens matched after replacing the entered number. The test supplies an empty server list to prevent data leaving the emulator. The separate HTTPS pairing test covers server delivery.

Two fresh local checkouts of `d7f9cd0` produced identical debug APKs, integration ZIP and checksums using the same cached tools and signing identity. Both APKs differed from an incremental development build. The clean pair passed the Android 16 mixed-mode HTTPS test and the isolated SMS checks. HACS downloaded the public integration, matched the files and retained the test child on restart. The isolated upgrade and restore tests also passed. No production signing or carrier tests were performed.

## Temporary app access

Use the [two-phone schedule exception procedure](#temporary-schedule-exceptions) with the disposable app installed on the owner. The same test then changes its rule from Allow to Ask. It checks the app is unavailable until preparation and a specific parent decision. It verifies a school pause still gives zero available time, disconnects management, opens the fixture for a one-minute grant and checks its removal from lock task. It checks for a locked Home and a permitted dialer. Changing Ask back to Allow must leave the app unprepared.

The separate launcher TimeLimitsTest checks denied and allowed usage access, a nonmatching grant, hidden and blocked rules, a school pause and a scheduled break. The mobile panel exercise checks the package, child override and limited guardian permissions. The paired harness drives the agent methods directly. A separate ordinary-install test checks the child interface.

### Ordinary app request interface

Use an English disposable KidsPair emulator with no accounts or owner. The example uses port 5590. Verify it has no personal messages, pairing or household configuration. Install both debug apps and the agent instrumentation APK first. Build the disposable app as described above. The fixture creates synthetic local preferences. It cannot send requests to any server.

```sh
adb -s emulator-5590 install -r android/fixture/build/outputs/apk/debug/fixture-debug.apk
adb -s emulator-5590 shell appops set org.kidsphone.launcher GET_USAGE_STATS allow
adb -s emulator-5590 shell am instrument -w -e class org.kidsphone.agent.OfflineTest org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5590 shell am instrument -w -e appUi yes -e class 'org.kidsphone.agent.AppRequestUiTest#ordinaryRequestAndShortcut' org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Expect one passing test per command. The second test checks Settings and a missing package are excluded, taps the request button, verifies the pending state and supplies a synthetic one-minute response locally. It then opens Home and taps the time-limited shortcut. The fixture must reach the foreground without a parent session. Discard the emulator after testing. This tests neither ordinary-mode confinement nor third-party content restrictions.

The Android 12 ordinary request and shortcut test passed twice. The Android 12 and 16 mixed-mode HTTPS runs both passed the schedule and app grants, offline removal, locked Home checks and refusal to promote an Ask app to permanent access. The Android 16 run used clean local build `254efff`. The matching public HACS integration installed in isolation, retained the child after restart and passed separate upgrade, restore and household isolation exercises. These are point-in-time emulator observations. Continuous confinement between observations still needs verification.


### Management connection timing

On the Android 16 emulator during the dashboard access update, an agent loopback probe timed out reading the response during simulated VPN failure. A repeat passed all connection counts without changing the two-second read timeout. The cause remains unverified. Repeat under device load and with real network transitions before relying on management availability.

## Repair after a lost enrollment credential

Use the two disposable KidsPair emulators and the packaged APK and ZIP setup above. Add `KIDS_PHONE_REPAIR_TEST=1` to the paired test with `KIDS_PHONE_PAIR_TEST=1` and `KIDS_PHONE_RESTORE_TEST=1`. Keep real devices disconnected. The test refuses to damage a credential outside its private fixture preferences.

On phone B, the driver checks refusal with a healthy proof, outside a parent session and with an added server address. It makes the fixture's original and staged ciphertext unreadable by using a different associated identifier. It leaves Keystore keys intact. The agent must accept the selected phone's QR, retain policy through a new process before approval, tolerate both probe responses being lost after approval and promote the replacement on the next sync. The test compares phone identity, addresses, messaging periods and limits before proceeding to the server rollback rehearsal.

Run `tests/browser_home.py` separately to exercise the owner controls with an isolated household. The browser submits an incorrect code before the correct one and checks rejection of the old credential. Keep raw payloads and screens private. These checks use generated images and synthetic credentials. They do not exercise a physical camera or hardware key invalidation.

### Replace both APKs during enrollment and repair

Use fresh account-free KidsPair emulators. Install the baseline agent and launcher matching the APKs beside the archive selected by `KIDS_PHONE_ZIP`. Use an archive with the current integration source. Run the [test pair build](platform-updates.md#prepare-a-test-pair) with a higher version code and the same debug signer. Keep the baseline APKs separate. Build the current instrumentation APK with the same higher code and install it on both emulators before the test. The example assumes a baseline code of 1 and target code of 2.

```sh
set -e
(cd android && gradle -PkidsPhoneVersionCode=2 :agent:assembleDebugAndroidTest)
for port in 5586 5588; do
  serial="emulator-$port"
  adb -s "$serial" emu avd name | tr -d '\r' | grep -qx KidsPair
  adb -s "$serial" install -r android/agent/build/outputs/apk/androidTest/debug/agent-debug-androidTest.apk
done
export KIDS_PHONE_REPAIR_UPGRADE_DIR="${KIDS_PHONE_PLATFORM_DIR:?prepare the target pair first}"
unset KIDS_PHONE_PLATFORM_DIR
KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_REPAIR_TEST=1 KIDS_PHONE_RESTORE_TEST=1 \
  .venv/bin/python -m pytest -q tests/test_pairing.py
```

The harness compares the descriptor, signing identities and version codes. It uses ADB multi-package replacement on A after a lost enrollment reply and Home Assistant restart, then on B after owner approval and two lost probe replies. Before each replacement, the test streams both target APKs into separate child sessions, attaches them to a multi-package parent and abandons that parent before commit. Both installed hashes must remain unchanged. A fresh install session then replaces the pair. The test verifies both target hashes and both phones’ version reports. Private fixture digests compare A’s sealed proof and addresses and B’s identity, addresses, saved policy and SMS approval periods across replacement.

On B the fixture places the approved proof in reserve, simulates an unreadable primary, retries the consumed QR and then removes the synthetic primary. The test editor first exposes the replacement in memory while reporting a failed write. Both server addresses then lose the next probe response. The agent must keep the repair pending and Home Assistant must still have no ordinary status report. Another editor drops the write entirely. The phone must retain the reserve and cached restrictions.

After another successful HTTPS probe the test editor commits the primary to the fixture preferences, records the process ID separately and stops its own instrumentation process before cleanup. The harness requires Android to report the interrupted process. The next process checks the changed ID, identical primary and reserve values, unchanged policy and unchanged SMS approval periods. The server drops both probe replies again. No ordinary status report may arrive. The following sync must finish cleanup and recover without another owner decision.

A second repair on B loses both staged copies after approval. The test checks the child and parent error messages, retries the consumed QR and verifies that sync remains pending. The owner must issue a fresh QR and confirm the phone’s new challenge. A new process then syncs with the same identity, addresses, policy and message approval periods. All storage faults are confined to test preferences. It does not exercise actual power loss, failing flash storage or user confirmation in the installer. Run the [parent-approved update test](platform-updates.md) separately.

## Music access and limits

Run the packaged two-emulator pairing rehearsal with `KIDS_PHONE_MUSIC_TEST=1` and `KIDS_PHONE_PAIR_TEST=1`. Use disposable phones without a streaming account. The test sends a shared Allow with 15 minutes and an explicit Allow with 7 minutes for child B. It changes the profile to Block, confirms that only B retains access, clears B's override and checks that the Android rule evaluator now denies both and B inherits 15 minutes. The package name is real. No streaming client is installed or impersonated.

The browser test edits a hidden profile rule, child access and daily limits at mobile width, clears the overrides and checks the inherited phone payload. An unlock-only guardian cannot see the music controls or the configured package. The upgrade rehearsal starts with a historical component, preserves Hide through an upgrade, retires the old filter field on edit and restores the matching legacy store on rollback.

## Offline PIN restart and interruption

Install both debug apps and matching instrumentation packages on an otherwise fresh, unpaired, account-free KidsPair emulator. Before any PIN setup run `python3 scripts/check_pin_restart.py --port 5586` or use port 5588. This test **reboots the selected emulator**. Add `--clock` only on a disposable Device Owner emulator. It first seeds synthetic pending and approved requests in the empty Agent store, moves past opening time and into the next day, then restores the clock. It checks receiver cleanup, stale writes and an Android time-zone change that preserves the local date. It removes the fixtures before exercising the PIN and texting timers one hour forward and backward. Both tests restore elapsed-adjusted time and the original automatic time setting. The request test also restores the original zone and automatic zone setting. Discard the disposable emulator if interrupted.

The driver uses two isolated preference stores. One opens a seven-minute local session with a different online duration. The second seeds nine prior failures and makes a real wrong entry for the tenth. A new instrumentation process verifies the session and maximum retry delay. After a verified reboot the session is inactive and the retry delay remains. No test PIN is passed through ADB or stored as text.

On the same fresh target, run the following once, using the verified emulator serial.

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e pinUi yes -e class org.kidsphone.agent.PinUiTest org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell am instrument -w -e pinState yes -e class org.kidsphone.agent.PinStateTest org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Expect two one-test passes. The first puts the emulator display to sleep with both PIN fields populated, checks that the agent clears both fields and refuses submission while asleep, then wakes the display. The test separately invokes pause, resume and focus callbacks on the agent activity while the PIN calculation is outstanding. It also checks session changes clear entered digits, then unlocks in the foreground and returns to kids mode. The second uses private fixture preferences, supersedes a valid result with a session transition and simulates a failed grant write after the preferences have changed. These exercises do not measure hardware keyboard behavior, actual storage failure or first unlock with a secure keyguard.

## Core configuration restore

Run the [isolated server tests](../DEPLOYMENT.md#reproduce-the-server-tests). Use `KIDS_PHONE_CORE_BACKUP=1` for a plain Core configuration archive or `KIDS_PHONE_CORE_BACKUP=encrypted` for a protected one. Omit the variable for the manual store-only exercise. All material is synthetic. The private temporary directory includes authentication records, TLS files and, during encrypted restore, Core’s temporary instruction containing a generated password. Never log, publish or reuse it.

The harness waits for the owner and Kids Phone entry to reach disk. It checks that the source loses the temporary marker after backup, spends a parent grant and automation approvals, changes policy and revokes a registration. In encrypted mode, Core must reject both missing and wrong passwords without changing the household, requesting restart or writing restore instructions. A local callback intercepts the successful restart request. Core’s startup extractor receives an empty directory because it clears its destination.

Expect an identical household store, owner, entry and packaged integration files. The archive itself must contain `kids_phone_backup_hold`. A fresh server must consume it only after persisting the hold. The manual marker stays absent in this flow. Confirm old actions are blocked, the owner can resume just one phone and the other phone stays held through another restart. The mobile browser test checks the review, code entry, reconnection and discard controls with the same preparation.

The archive excludes the recorder database, add-ons and extra folders. These tests do not cover Supervisor, remote storage, production certificates or Companion recovery.

## Texting modes and approval history

With both test APKs installed, run the SMS role rehearsal on a fresh ordinary emulator. On Android 12 the launcher kept existing approved history readable without a composer in Receive only. Off hid Messages and retained synthetic incoming SMS for parent review. The launcher excluded earlier rows after a new approval period. No carrier traffic was sent. The mobile browser rehearsal also exercised the starter profile, child override, return to inheritance and delivery to a client without mode support.

For mixed-version checks, use a separate, unpaired ordinary emulator with the current debug agent and its instrumentation APK. Install the debug launcher built at `4cf94ce`, replace it with the current build and then reinstall the previous build. Use the same signing identity and preserve app data. After each install run the following with `PHASE` set to `legacy`, `current` and `rollback` respectively.

```sh
adb -s "$EMULATOR" shell am instrument -w -e textingPhase "$PHASE" \
  -e class org.kidsphone.agent.TextingCompatibilityTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

All three stages passed on Android 12. The agent accepted the newly supported recipient list at the same revision, rejected unrelated changes and withheld periods immediately on launcher rollback, before the next policy exchange. This checks launcher replacement with a current agent only.

Run `KIDS_PHONE_PAIR_TEST=1 KIDS_PHONE_TEXT_OVERRIDE_TEST=1 python -m pytest -q tests/test_pairing.py` on two fresh ordinary KidsPair emulators with the debug Agent, Launcher and Agent test APK installed. The isolated service assigns a one-minute send-only override to one phone and a receive-only override to its sibling. Both routes are withdrawn. Each phone must revert to the opposite scheduled direction without ever permitting both. No SMS is sent.

Run `TextPlanTest` for delayed replies, missing timing data and repeated delivery. The disposable owner `check_pin_restart.py --port 5586 --clock` exercise also checks the saved override through process restart, both clock shifts and reboot.

Add `KIDS_PHONE_TEXTING_TEST=1` to the two-phone pairing rehearsal. Check that one child can follow Receive only while the other keeps two-way texting. Remove the override during Off, skip that exchange on the second phone and verify both receive fresh access on reconnect. This simulates missing policy exchanges without interrupting the network.

On Android 12 and 16 the two-phone run passed with one Device Owner and one ordinary installation against isolated Home Assistant. The second device skipped the Off revision and received a different approval period. Both runs also included installation of a synthetic fixture, credential repair, application guards, music policy and encrypted Core backup recovery. On Android 16 the clean packages also passed the separate VPN outage probe for ordinary and management traffic over TCP and UDP.

For the texting build, two separate clean checkouts using the same workstation, development signer and Gradle dependencies produced identical APKs, integration ZIP and checksum manifest. The incremental build produced a different pair of APKs. Use the verified clean bundle for the whole rehearsal. The HACS download test installed the integration into isolated Home Assistant and retained the synthetic child after restart.

The Android 16 SMS role run used the clean APK pair. It populated an unsent body with no recipient before SMS role withdrawal and before switching to Receive only. Neither transition exposed the draft on the checked launcher screens. After a force-stop and cold start in Off, Messages stayed hidden. Parent review still showed the retained incoming text. Returning to approved texting exposed a new message and none of the earlier test rows. This covers the launcher UI and local submission checks only. Keyboard history, notification mirrors, carrier behavior and other apps require separate checks.

## Managed offline unlock and immediate return

Use a fresh KidsPair Device Owner emulator with no accounts, no pairing and no existing agent data. Install the matching agent, launcher and agent instrumentation APK as in the [offline PIN checks](#offline-pin-restart-and-interruption). Wait for startup to settle. Use this emulator only for this test. It ends with kiosk management enabled and no saved copy of the random PIN.

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e managedPin yes \
  -e class org.kidsphone.agent.ManagedPinTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell dumpsys activity activities | grep -E 'mLockTaskModeState|ResumedActivity.*kidsphone'
```

Require one passing test, `org.kidsphone.launcher/.Home` resumed and `mLockTaskModeState=LOCKED`. Discard the disposable emulator after checking the result.

The test presses Parent access from Home, populates the PIN inside the agent process and puts the display to sleep. It checks that wake leaves the entry empty and the kiosk locked. It simulates focus loss during verification and requires a charged retry with no parent session. A successful retry must open a three-minute session, release lock task and expose Return to kids mode without navigation through the stock launcher. Pressing that button must restore locked Home with Phone and Parent access visible and the dialer still eligible. No phone call is placed. The test does not exercise a vendor keyboard, a secure device credential or automatic expiry.

### Secure Android screen lock during parent access

Use **only** a fresh, read-only, disposable KidsPair emulator with snapshots disabled. The test sets a random Android screen credential on the emulator and discards it. Never run this on a phone or a persistent AVD. Start with the managed PIN setup above, no screen credential, a dismissed lock screen, no accounts and empty Agent data. Enable Alarms & reminders for the Agent for the timeout variants. Use a fresh emulator for each mode.

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e managedPin yes -e secureScreen idle \
  -e class org.kidsphone.agent.ManagedPinTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
python3 scripts/check_locked_home.py 5586
```

Use the actual disposable emulator port for the second command. Require `OK (1 test)` and the four locked Home observations. Discard the emulator even after failure. The short-lived screen credential and the separate Kids Phone PIN stay inside the emulator. Only the instrumentation package contains this setup code.

| Value for `secureScreen` | Required observations |
| --- | --- |
| `yes` | Secure keyguard locks with a populated recovery field. Submission while locked is refused. Unlocking Android leaves an empty field and the kiosk active. An interrupted verification charges one retry. The correct PIN opens parent access and manual return restores locked Home. |
| `expiry` | After the same interruption checks, the test opens Settings in a one-minute parent session and locks Android. Both system and activity guards and lock task must be active before wake. Unlocking Android returns to Home with the dialer permitted. |
| `idle` | As for expiry, with simulated battery unplug and Android deep idle observed before and after the deadline. The test restores battery reporting and exits forced idle before wake. |

These observations do not cover vendor keyboards, a real incoming call, first unlock after a cold boot or every screen frame between samples.

### Observe secure boot before the first unlock

After the secure screen test above and the locked Home readback, reboot **only the disposable KidsPair emulator**. Wait for `sys.boot_completed` to report `1`. Leave the keyguard untouched and run the following with its port.

```sh
python3 scripts/check_locked_home.py 5586 --before-unlock
```

Expect four samples with the Android user locked, the secure keyguard showing, Kids Phone Home resumed behind it and lock task inactive. The script also checks the crash buffer. Discard the emulator after the check. The Android screen credential from the earlier test is deliberately unavailable.

[Android lock task guidance](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode) warns that starting lock task on a locked device can prevent unlocking. Home checks user storage availability and device lock before initiating lock task and refreshes policy on focus. The pre-unlock check cannot establish confinement through the first credential entry. On a supervised physical pilot, observe that transition separately and require locked Home before handing over the phone.

### Managed recovery observations

Android 12 and 16 passed the managed offline unlock test. Before the launcher change, the Android 12 emulator exposed its stock launcher after successful release and lacked a direct return button. The updated build passed the immediate return check with locked Home observed independently after instrumentation exited. The Android 12 run also passed with a clean build of `a696bde`.

With the clean package on Android 16, the timer rehearsal waited for both the exact alarm and the running agent before leaving Home. Waiting for the alarm alone had let the script leave Home before the agent process started. Samples before expiry showed both main processes absent. Locked Home was observed 1,032 ms after parent expiry in Settings and 904 ms after scheduled withdrawal of the optional foreground app. Both runs retained dialer eligibility. The separate fallback check recovered in 350 ms without sampling an unlocked state or Settings. These observations do not bound delays on other devices or rule out transitions between samples.

## Default apps and SMS permission reporting

Add `KIDS_PHONE_ROLE_TEST=1` to the paired Android test on two fresh disposable KidsPair emulators. Install the agent instrumentation APK built with the matching apps. The ordinary emulator must start with the stock Pixel or AOSP launcher, no Kids Phone SMS role and no accounts. No SMS is sent. The test changes the ordinary emulator’s defaults and grants, so discard it afterward.

* Compare the resolved Home package with the phone report before switching to Kids Phone, after the switch and after restoring the original launcher.
* Assign the SMS role and check all three permission flags. Withdraw and restore each permission individually. Compare the access flags with Android’s package manager in separate instrumentation runs before and after syncing. Verify the denied flag in the HTTPS request as well as the dashboard response.
* Require the isolated Home Assistant household to reflect the withdrawn permission and its restoration. Remove the role and confirm the report changes. Disable the launcher, check that the new report omits all four SMS fields and re-enable it. The other phone must keep its own status.
* In the browser rehearsal, check that an Off policy still warns about missing receive access. Confirm the prompt clears on a current report and that a user without contact rights receives no permission details.

These are permission and role observations. Use the separate SMS role rehearsal to exercise the inbox and the physical checklist for real delivery, app operations and notification surfaces.

The paired SMS permission run passed on Android 12 and 16, including loss of the entire launcher report. Android 16 also passed the Home default transition. Direct calls from the shell to the SMS status provider were denied on both versions. The mobile browser rehearsal used synthetic reports and passed the missing receive permission warning and recovery workflow.

During a fresh Android 12 run, the send grant appeared missing before sync but present in the dashboard response. The initial check did not sample the grant after sync, so the reason for the discrepancy is unresolved. The agent now checks grants on both sides of its launcher query. The paired test independently checks Android before and after each withdrawal report. When changing roles or permissions, wait for Android to settle, sync again and check the device directly.

### Parent editor and timed return

On a fresh English KidsPair Device Owner emulator with no accounts, install the same APKs as in the locked launcher test. Keep the screen awake and grant exact alarm access on this disposable image. Run this separately from the other recovery tests because each needs empty agent preferences.

```sh
adb -s "$ANDROID_SERIAL" shell appops set org.kidsphone.agent SCHEDULE_EXACT_ALARM allow
adb -s "$ANDROID_SERIAL" shell am instrument -w -e managedPin yes -e workspaceParent yes \
  -e class org.kidsphone.agent.ManagedPinTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell dumpsys activity activities | grep mLockTaskModeState
```

Expect one passing test and LOCKED. The test interrupts offline unlock, retries, rejects a stale session, opens Workspace and saves a synthetic local contact using the installed Contacts UI. It grants the launcher read access and waits for the one-minute session to expire with Contacts foregrounded. It checks the locked home screen, denied shortcuts and a static contact row. This tests local editing only. Repeat with a disposable synced account before relying on account separation.

Android 12 with AOSP Contacts and Android 16 with Google Contacts passed on fresh English KidsPair images. Both ended on the locked launcher with the saved local contact visible read-only. No Google account was connected.

### Open SMS drafts

Run the [ordinary SMS role rehearsal](#android-12-compatibility-and-sms-role-changes) with the matching agent and launcher test APKs. The test selects Reply on one approved incoming message and verifies the exact sender with an empty body. It reopens Messages before entering a synthetic draft with no recipient. It never presses Send. The directional contact fixture also checks that a receive-only sender has a name, no Reply action and a blocked recipient hint. The restricted delivery runs before the approved delivery. Any new active notification fails the probe, even an unrelated startup alert. The error reports only a known app label or a generic source. It also checks the same authorization function used before outbox creation and again before carrier submission. A changed parent start or deadline must reject the old draft and return no inbox rows.

At the end of the rehearsal, withdraw only SEND_SMS on the disposable emulator. Require a read-only explanation and no Reply, Send or draft fields. Restore the permission and reopen Messages to check that the composer returns. This tests Android permission state. It does not demonstrate carrier service.

During parent review, a replacement session must return to Home even if the approved numbers and policy revision stay the same. Reopen Messages and confirm the retained private text is present and the draft is gone. Leave another unsent draft open through a full one-minute parent timeout. The child must see Home, then only approved messages on reopening. An explicit SMS link while editing must also discard the draft. Inspect the actual launcher before running more launcher instrumentation, which restarts the process. This verifies the resulting screens. It does not measure frame-by-frame timing or keyboard retention.

### SMS delivery while the child inbox is locked

Use a fresh, disposable English KidsPair Device Owner emulator with the regular debug Agent and Launcher and matching Agent instrumentation installed. Use an isolated ADB server when other projects are testing Android. Follow the [managed SMS timeout](#managed-sms-timeout) setup through the exact alarm step only. Leave the SMS database empty. For a test device on port 5590, run

```sh
python3 scripts/check_sms_role.py --managed --port 5590
```

This changes the emulator’s SMS role, sets a random offline PIN, enables lock task and reboots the emulator. Discard the emulator after each run. Never use a household phone. The test fails before role assignment if the emulator, account, owner or empty inbox checks fail.

The Agent opens Messages in kids mode. The host samples background notifications for ten seconds before injecting anything. A new active notification key during restricted delivery fails the test, even when a different app posted it. Check that the restricted row is read and seen, the approved sender has Reply and the private text appears only during parent review. The test keeps a parent draft open through automatic relock. It then removes the approved sender while reading and reapproves the number. Neither old row should reappear for the child. The host requires exactly two read and seen inbox rows and locked mode before and after reboot. It checks for Messages on the existing Home without restarting the activity, opens the empty inbox, then injects a third text from the reapproved sender. Only that new text should appear with Reply. The test never presses Send.

Android 12 can try to launch SIM settings after startup. The script acknowledges only the exact English Android blocked Settings notice while lock task is active. The phone app does not dismiss notices or grant Settings access. A different notice requires inspection.

Sampling can miss brief posts and changes to existing notification keys. It does not inspect notification bodies, keyboard history, other readers or external devices. Repeat the notification checks on each intended handset.

### Managed SMS timeout

Use a fresh English KidsPair emulator without accounts, paired data or personal messages. Follow the [parent editor test setup](#parent-editor-and-timed-return) through Device Owner provisioning, with a fresh agent and both matching preview apps. The following commands change the default SMS handler and inject one local synthetic message. Use the emulator only. Leave the launcher process running throughout.

```sh
set -e
test "$(adb -s "$ANDROID_SERIAL" emu avd name | tr -d '\r' | head -1)" = KidsPair
test "$(adb -s "$ANDROID_SERIAL" shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb -s "$ANDROID_SERIAL" shell dumpsys account | grep 'Accounts:' | xargs)" = 'Accounts: 0'
adb -s "$ANDROID_SERIAL" shell dpm list-owners | grep -F 'org.kidsphone.agent/.Admin,DeviceOwner'
test "$(adb -s "$ANDROID_SERIAL" shell content query --uri content://sms --projection type | tr -d '\r')" = 'No result found.'
adb -s "$ANDROID_SERIAL" shell appops set org.kidsphone.agent SCHEDULE_EXACT_ALARM allow
adb -s "$ANDROID_SERIAL" shell cmd role add-role-holder android.app.role.SMS org.kidsphone.launcher
sleep 3
adb -s "$ANDROID_SERIAL" emu sms send 2025550101 ParentInboxFixture
sleep 4
adb -s "$ANDROID_SERIAL" shell am instrument -w -e managedPin yes -e smsParent yes \
  -e class org.kidsphone.agent.ManagedPinTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell dumpsys activity activities | grep 'mLockTaskModeState=LOCKED'
test "$(adb -s "$ANDROID_SERIAL" shell content query --uri content://sms --projection type | tr -d '\r')" = 'Row: 0 type=1'
```

Expect one passing test and LOCKED. The agent test unlocks with a generated offline PIN and verifies that the retained message is visible to the parent. It fills both draft fields without pressing Send. On timeout it verifies locked Home, reopens Messages and checks for the private body, recipient and draft through another inbox refresh. The approval list is empty. This checks the launcher's visible content, not the keyboard, carrier, other readers or external displays.

### Parent time and foreground budgets

Use fresh account-free KidsPair emulators with the preview apps, both instrumentation APKs and the disposable fixture APK. Choose a time away from local midnight. Run the first check on an ordinary installation. Start the second on a separate, freshly provisioned Device Owner installation. Both need Usage access for the two packages.

```sh
for module in agent launcher; do
  adb -s "$ANDROID_SERIAL" shell appops set "org.kidsphone.$module" GET_USAGE_STATS allow
done
```

For ordinary mode, run both commands in order on the same phone.

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e usageSession yes \
  -e class org.kidsphone.agent.ParentUsageTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$ANDROID_SERIAL" shell am instrument -w -e usageSession yes \
  -e class org.kidsphone.launcher.TimeLimitsTest#verifyParentUsage \
  org.kidsphone.launcher.test/androidx.test.runner.AndroidJUnitRunner
```

Expect one passing test per command. The agent measures the fixture across five seconds of child use, ten seconds across two adjacent parent sessions, early return, nine seconds asleep and another five seconds of child use. The launcher independently reads the local policy and Android usage history. Both tests compare raw and adjusted totals and check that the shared and individual limits charge the same child use. The agent also checks the fallback for a different boot or a shifted clock reference without changing the system clock.

For Device Owner, grant Usage access as above and run the following on the fresh device.

```sh
adb -s "$ANDROID_SERIAL" shell appops set org.kidsphone.agent SCHEDULE_EXACT_ALARM allow
adb -s "$ANDROID_SERIAL" shell am instrument -w -e budgetTest parent \
  -e class org.kidsphone.agent.LiveBudgetTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Allow about three minutes. The fixture runs through a one-minute parent timeout. Raw usage should leave under 15 seconds while adjusted usage leaves at least 55 seconds. The test then opens the same fixture in locked kids mode, replays a late timeout callback and verifies that the fixture remains in front. It checks that the child cutoff occurs between 54 and 80 seconds after launch, both budgets are exhausted, lock task stays active and the dialer remains permitted. It releases the test kiosk afterward.

### Restart during parent access

Use a fresh, account-free KidsPair Device Owner emulator on port 5586 or 5588. Install both debug apps, both instrumentation APKs and the fixture. Grant Usage access to both apps and Alarms & reminders to the agent as in the [parent time test](#parent-time-and-foreground-budgets). Leave the emulator without a secure keyguard. Run away from midnight and allow several minutes for a full reboot.

```sh
python3 scripts/check_pin_restart.py --usage --port 5586
```

The test measures child use around two adjacent parent sessions and a screen-off period. It saves the remaining seconds, starts a new ten-minute parent session and prepares the test kiosk. The script checks the emulator identity and boot ID before restarting it. After a changed boot ID and locked Home, the test checks that parent access ended, the closed interval survived and the two-minute package limit still reflects the measured child use within one second. It then opens the fixture for five seconds and checks the same new charge against both package and shared limits. The emulator remains managed. Discard the disposable instance after the run.

### Managed screen-off cutoff

Use another fresh, account-free KidsPair Device Owner emulator with the same fixture, APKs, Usage access and alarm grant as the [parent time test](#parent-time-and-foreground-budgets). Leave the emulator without a secure keyguard and avoid local midnight. The test turns off the emulator display and wakes it again.

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e budgetTest sleep \
  -e class org.kidsphone.agent.LiveBudgetTest \
  org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Expect a single passing test. The fixture starts with a one-minute allowance. After eight seconds the test turns the display off across the original cutoff. It samples the noninteractive state, lock task and app and dialer permissions. After waking, the same app must still be foregrounded with its remaining time largely intact. The test waits for actual removal from the allowlist and a return to locked Home. It checks a total elapsed time of 118 to 150 seconds including screen-off time. This does not exercise a secure keyguard, real audio playback or deep sleep on physical hardware.

## Three-child switch review

Add `KIDS_PHONE_SIBLING_TEST=1` to the two-emulator pairing test with `KIDS_PHONE_PAIR_TEST=1`. A and B have phones. C has a profile only. With B awaiting a switch, arm another switch for A and a pause for C. Verify rejection of the original approval, start C's pause and verify rejection again. B must still report 90 weekend minutes. Only the refreshed approval can change B to 135 minutes and retire the sibling rules. Verify that A keeps its original profile.

Run `python tests/live_home.py` separately to exercise simultaneous decisions on two authenticated WebSocket connections. The test starts four isolated Home Assistant processes in sequence using the same temporary configuration. It queues two switches, restarts before the decisions, checks both parents see the same reviews and submits both approvals concurrently. A further restart must retain the winning profile, leave the other two unchanged, reject both old approvals and show exactly one application in the audit log. These are orderly restarts. They do not test loss of power during a write.

### Interrupted profile write

Run `python tests/interrupted_switch.py` without arguments. It creates a temporary household using the same setup and queues two reviews. It exits a disposable server just before the household file is replaced, then starts another process and verifies that both reviews remain pending. It retries one approval and exits just after replacement, before replying. A final server verifies exactly one recorded change and rejects both old approvals. The test uses the pinned Home Assistant storage implementation. It checks abrupt process termination on the test filesystem. Power loss, damaged storage and network filesystems require separate checks.

### Check Home after a managed reboot

Use an empty KidsPair emulator with the managed PIN rehearsal completed. Reboot that emulator, wait for Android to finish booting and dismiss its test keyguard. Run the following read-only check with its emulator port, replacing 5588 if needed. Omit `--pilot` for the standard pair.

```sh
python3 scripts/check_locked_home.py 5588 --pilot
```

Require locked Home on all four samples and no Agent or Launcher crash in the crash buffer. A locked fallback activity alone fails. Inspect failures before discarding the emulator. The buffer is bounded and the check samples after startup, so also test cold boot with a physical screen lock before handoff.

### Suspended shortcuts

Use a fresh disposable English Device Owner emulator with empty Agent preferences, no accounts, the debug Agent, its test APK, Launcher and the install fixture. Verify the emulator serial before running.

```sh
adb -s emulator-5586 shell am instrument -w -e suspensionUi yes -e class 'org.kidsphone.agent.AppRequestUiTest#externalSuspension' org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner
```

Expect one passing test. Android suspends the fixture outside the Agent's tracking while it remains on the lock task allowlist. Home must stay visible without the shortcut for three seconds. After restoration the shortcut must open the fixture in kids mode. Discard the emulator afterward.

## Check floating window protection

Use a fresh disposable KidsPair API 31 or 36 emulator on port 5588 with no accounts, owners, personal data or other third-party packages. Verify the target before installing anything. Build from the repository root with the project Gradle version.

```sh
gradle -p android -PwithWindowMarker assembleDebug :launcher:assembleDebugAndroidTest
adb -s emulator-5588 install android/agent/build/outputs/apk/debug/agent-debug.apk
adb -s emulator-5588 install android/launcher/build/outputs/apk/debug/launcher-debug.apk
adb -s emulator-5588 install android/launcher/build/outputs/apk/androidTest/debug/launcher-debug-androidTest.apk
adb -s emulator-5588 install android/overlaytest/build/outputs/apk/debug/overlaytest-debug.apk
python3 scripts/check_private_windows.py --disposable
```

Keep the emulator unlocked and awake. The check temporarily allows a non-interactive marker to draw over other apps. It observes WindowManager while the signed Launcher test repeatedly returns the fallback task to the foreground until Home retries stop. Expect a visible marker, three forced-hidden observations, a visible marker again and a continuity check. A missing marker fails the check. The script resets marker access and stops the fixture on exit. Discard the disposable emulator after testing, including after an interruption. No screenshots or message content are required.

## Incoming sender country

Use a fresh disposable KidsPair emulator at port 5588 or 5590 with US SIM and network countries, zero accounts and no Device Owner. Install the debug Agent and Launcher plus both matching instrumentation APKs. Keep the emulator awake and unlocked. Run `python3 scripts/check_sms_role.py --sender-country --port 5588` with the chosen port. Use a separate fresh image for the ordinary SMS suite.

This temporarily changes the emulator SMS role, injects three synthetic inbound messages and reads the full Launcher inbox in child and parent mode. It checks the original role holder after cleanup. Discard the emulator after testing. No carrier send is attempted.

## Check outgoing SMS without a carrier

Use a fresh disposable KidsPair emulator with a default SMS subscription, no accounts, no Device Owner and no prior pairing. Install the debug Agent and Launcher and both matching instrumentation APKs. Run `python3 scripts/check_sms_role.py --submission --port 5588` with the emulator's port. Use a separate clean emulator for the normal inbox checks.

The test temporarily selects the Launcher as SMS holder. It passes an in-process test transport to the submission function, exercises local outbox records and simulates individual and burst callbacks. It never calls the carrier send method. Require a passing result and restoration of the original role holder. Discard the test image afterward. Never use these fixtures on a physical device.
