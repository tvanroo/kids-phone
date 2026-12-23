# Deploying a Kids Phone development preview

Use the two verified app packages. Neither app needs permission to draw over other apps. The optional window marker and instrumentation packages are for [emulator validation](docs/validation.md#check-floating-window-protection) only.

Use a disposable emulator with no SIM or personal account and a separate, disposable Home Assistant instance. Never expose this build publicly or depend on it for a child's safety. Production deployment, enrollment of a real device and distribution of a production release require separate approval.

Update both apps together. The current preview pauses [screen time](ROADMAP.md#deferred-feature--screen-time) without removing saved quotas. Older builds can still apply them. After pairing and syncing both current apps, test the [optional automation examples](docs/automation.md) in the disposable instance. Keep the examples disabled during upgrades and rollback. Cancel outstanding profile switches and rewards, disable pause rules and sync each phone before changing versions.

## Start with the family overview

1. Open **Kids Phone** in the Home Assistant sidebar with your usual account. On a new household, use the owner account to select **Designate me as first parent**.
2. To share management, open **Parents** from a Home Assistant administrator account with full Kids Phone rights. Check the account name before granting full access. Use **Advanced settings** for individual permissions. A second parent can use their regular Home Assistant account.
3. Enter a nickname or a comma-separated list of siblings. Choose a starting profile and select **Add child** or **Add children**. Each addition is saved separately. If interrupted, refresh and add only the missing names.
4. Select **Connect phone** for the intended child. For a single child, the pairing page opens automatically. Check the suggested HTTPS server address before creating the QR. One working HTTPS address is enough. If the same address appears twice, the phone tries it once. Check it from Wi-Fi and mobile data. A shared address does not provide a second independent route. Never add a dashboard path or sign-in details.
5. Scan with **Kids Phone Agent**. Keep the agent open. The dashboard switches to confirmation automatically. Check the child, enter the eight digits under **Pairing code** and select **Confirm phone**. Wait for **Phone connected** on the phone. If the form does not appear, choose **Check for phone**. Older agents need **Sync now** after confirmation. Refresh the dashboard to see what the phone has actually reported.
6. **Advanced settings** contains the original editors, with a section selector for faster navigation. Choose **Family overview** to return. A current report alone cannot verify kiosk enforcement.

## Import a hosted family backup

Weekly app breaks and schedule request settings travel in both directions. Review maximum minutes, reply time and the wait after a decline. Active approvals and pending requests stay behind. To transfer a schedule request limit above 60 minutes, first reduce it to the supported maximum. Update both installations before moving a schedule. Home Assistant profile breaks become a separate list for each child. Review each list under **Family → Weekly app breaks** in the hosted console. Returning the family to Home Assistant preserves the lists as child overrides. Later profile changes only apply after you choose **Follow profile**.

Online and offline parent timers travel with the child in both directions. Update both installations before transferring a family with customized timers. Older readers may reject the file. Check each child’s two durations before pairing. Active parent sessions and recovery PINs stay on the original phones.

Use a fresh isolated Home Assistant installation for this preview. In the hosted console, open **Subscription**, choose a unique backup passphrase of at least 15 characters and download the encrypted file. Keep the file and passphrase separate.

1. Open Home Assistant over HTTPS as the owner. In **Kids Phone**, choose **Designate me as first parent**. Import before adding a child, another parent or any settings.
2. Under **Who’s getting a phone?**, expand **Import a hosted family backup**. Select the file, enter the backup passphrase and choose **Review backup**. Check the child names, contact count and schedule count. To leave without importing, refresh the page.
3. Choose **Import family settings** once. If the result is unclear, refresh and inspect Family before retrying. The import option disappears after a successful save.
4. Check **Contacts** and **Phone policies** for each child before pairing. Hosted parent accounts have no matching HA identity. Add verified parent numbers to **Parents** for parent-only texting. A hosted contact group called Parents keeps its existing policy references under **Imported parents** or a numbered variant.
5. Grant other parents access and pair phones separately. Verify app and network settings on disposable devices first. Keep the source household and backup until you have checked the result.

Numbered family cards become shared contacts. Cards without numbers, email addresses, pending requests, message history, account access and phone credentials stay out of the import. The preview accepts up to 100 children and 1,000 contacts and cards combined, subject to directory limits. A full group list needs one free slot if Parents must be renamed. Use an empty destination for either direction.

## Move from Home Assistant to hosted Kids Phone

1. Open Kids Phone over HTTPS as the Home Assistant owner. Under **Advanced settings**, find **Move to hosted Kids Phone**. The option appears after adding a child and completing any recovery review.
2. Choose a unique passphrase of 15 to 256 characters, confirm it and select **Download encrypted family backup**. Keep the passphrase separate from `family.kpf`. This leaves the original phones and permissions in place.
3. In a fresh active hosted household, open **Subscription**, select the file, enter the backup passphrase and choose **Restore settings**.
4. Review Contacts, Messages and each child’s Everyday and scheduled assignments. Home Assistant’s parent-only audience follows the **Parents** contact group in the hosted copy. Adding a parent login does not add their number to that group.
5. Invite the intended parents separately. Test enrollment on disposable phones before retiring the original installation.

The copy includes child settings, approved numbers, contact groups and shared policies. Unnamed numbers use their number as the contact name. Supported edits to starter profiles become child overrides. Unused starter profiles, paused screen-time quotas, HA automations, requests, device credentials and login grants stay behind. Legacy texting plans and unsupported profile restrictions prevent export. Keep managing that household in Home Assistant if the dashboard reports an incompatibility.

## Choose a test build

Use the standard local bundle below for self-hosted testing. For [hosted staging](docs/hosted.md), use the ordinary staging variant by default. The managed pilot is a separate opt-in for disposable owner emulators. Both omit SMS. The separate [SMS rehearsal](docs/hosted.md#staging-sms-upgrade-and-rollback) explicitly opts the ordinary staging launcher into SMS eligibility. Use the same SDK and Gradle prerequisites as the standard build. From the repository root, run the following in Bash.

```bash
set -euo pipefail
work="$(mktemp -d)"
for variant in stage pilot; do
  flags=()
  if [[ "$variant" == pilot ]]; then flags+=(--managed); fi
  project="$work/$variant/android"
  python3 scripts/staging_android.py "${flags[@]}" "$project"
  gradle -p "$project" assembleDebug
  bundle="$(python3 scripts/package_preview.py --android "$project" --variant "$variant")"
  python3 scripts/package_preview.py --verify "$bundle" --variant "$variant"
  printf '%s\n' "$bundle"
done
```

Bundle paths under `.lab/packages` include the version, variant and a checksum identifier. Verification checks the expected app IDs, matching app signatures and version codes, admin and Home declarations, messaging restrictions and the integration archive. These local builds contain debug APKs. Do not distribute them for family use.

## Build a matched local bundle

Start from a reviewed clean checkout of one commit. Use Python 3.13, JDK 21 and Gradle 9.5.1. Set ANDROID_HOME to an Android SDK with platform 37.0, build tools 37.0.0 and platform tools. Add adb to PATH. Keep both apps on one development signing identity. Never distribute its private key.

```sh
set -eu
test -z "$(git status --porcelain)"
python3 scripts/public_check.py
(cd android && gradle --no-daemon --rerun-tasks assembleDebug assembleDebugAndroidTest testDebugUnitTest)
python3 scripts/check_android_tests.py
bundle="$(python3 scripts/package_preview.py)"
python3 scripts/package_preview.py --verify "$bundle"
(cd "$bundle" && shasum -a 256 -c SHA256SUMS)
```

The local bundle under `.lab/packages/<version>-dev/<content-id>/` contains four files.

- The agent and launcher debug APKs share a signer and version code. Their version names must match the integration version with a development suffix.
- The versioned integration ZIP contains a fixed list of integration files rooted at manifest.json. Compiled caches, secrets and household state are excluded.
- SHA256SUMS contains exactly three checksums and relative filenames.

Verification checks the integration bytes against this checkout and examines the Android packages using aapt2 and apksigner. The standard Agent declares device administration, package installation and background location access. Only the standard Launcher in this pair declares Home and SMS handling. Installation does not grant those roles. For a pushed commit, [compare the HACS download with this exact ZIP](docs/validation.md#hacs-custom-repository). The integration archive is deterministic for identical inputs. Debug APKs can differ across builds and hosts. Matching signers and checksums cannot establish publisher identity. Only install your own freshly built previews. Keep the checkout revision and verified bundle together for rollback. CI builds and checks the pair without uploading binaries.

## Install into isolated Home Assistant

1. Start a private Home Assistant 2026.2.3 test instance with its own configuration directory. Enable the frontend and a trusted HTTPS endpoint reachable by the test phones. Keep authentication, certificates and local configuration outside this repository. Stop the test instance before installing the component.
2. Set HA_TEST_CONFIG to the fresh test configuration directory. The commands below refuse to overwrite an existing integration.

```sh
component="${HA_TEST_CONFIG:?Choose an isolated test config}/custom_components/kids_phone"
test ! -e "$component"
mkdir -p "$(dirname "$component")"
mkdir "$component"
unzip -q "$bundle"/kids_phone-*.zip -d "$component"
test -f "$component/manifest.json"
```

3. Restart the test instance. In Settings → Devices & services → Add integration choose Kids Phone. Open the sidebar panel, claim the household as the initial administrator and create a synthetic child with the Young Kids profile. Verify that an undesignated account cannot read the household.
4. For [HACS custom repository testing](https://www.hacs.xyz/docs/faq/custom_repositories/), use a different test instance. Select the Integration category and enter `https://github.com/tvanroo/kids-phone`. This repository uses the [standard integration layout](https://www.hacs.xyz/docs/publish/integration/) and [root metadata](https://www.hacs.xyz/docs/publish/start/). Branch-based HACS installation can differ from a specific local bundle. Check the revision and manifest version before enrolling. The [isolated HACS rehearsal](docs/validation.md#hacs-custom-repository) verified registration, download, setup and restart with the 2.0.5 repository client. The interactive HACS sign-in and custom repository screens still need a separate check. No default-store listing is claimed.

## Install the Android pair

Select a fresh API 36 Android emulator and confirm its AVD name before continuing. Set ANDROID_SERIAL to its emulator serial. Leave all real phones disconnected. Do not install either instrumentation APK.

```sh
case "${ANDROID_SERIAL:?Choose a disposable emulator}" in emulator-[0-9]*) ;; *) exit 1 ;; esac
adb -s "$ANDROID_SERIAL" emu avd name
```

After verifying that the emulator is disposable, install the agent first and then the launcher.

```sh
adb -s "$ANDROID_SERIAL" install "$bundle"/kids-phone-agent-*-dev.apk
adb -s "$ANDROID_SERIAL" install "$bundle"/kids-phone-launcher-*-dev.apk
```

Start with ordinary installation. For the separate experimental Device Owner run use a fresh disposable AVD without accounts, install the pair and run the following only against that emulator before setup.

```sh
adb -s "$ANDROID_SERIAL" shell dpm set-device-owner org.kidsphone.agent/.Admin
adb -s "$ANDROID_SERIAL" shell dpm list-owners
```

Stop if the owner differs or provisioning fails. Never remove another controller or reset a phone to continue.

1. In the agent set a unique recovery PIN, then unlock offline. Generate a pairing QR for the child in the household panel. Scan it in the agent and enter the separate one-time confirmation code from the agent in the panel. Keep the Agent open until it shows **Phone connected**. Confirm the expected revision on both sides. If the dashboard still shows pending settings, check connectivity and use **Sync now** to retry.
2. Open Kids Phone in parent mode and set the Home and SMS roles. On the paired owner agent, choose **Open Alarms & reminders** if prompted and allow Kids Phone Agent. Return to the agent and sync. Check for **Alarms & reminders available** on the parent dashboard. If unavailable, test the delayed fallback before relying on timers. If unknown, update the agent and obtain a recent report. Confirm that an approved synthetic SMS is visible and an unapproved one remains private. Test recovery before selecting Prepare test kiosk on the Device Owner emulator.
3. Confirm the launcher returns to kids mode at expiry. Disconnect the isolated server and repeat offline recovery. In managed mode, choose **Parent access** and **Unlock offline**. The agent should offer **Return to kids mode** immediately. Press it and verify locked Home before handoff. If Android shows its own launcher, reopen Kids Phone Agent, end the session and keep the phone with a parent until the failure is resolved. Verify reboot, calling access without placing real calls, and the remaining checks in [validation](docs/validation.md). A revision report alone is insufficient evidence of enforcement.

In the agent, unlock **Parent access** and select **Open Workspace**. Check that the expected editors are present. Use a test account and save a synthetic contact in the native app. Keep the phone until you see the locked kids screen again. A missing shortcut or an editor that stays accessible after timeout needs investigation before handoff.

In parent mode, open [Contacts and Calendar](README.md#read-only-contacts-and-calendar) and grant read access. Verify the child views with synthetic records, including a private appointment, before relying on synced data.

Use a synthetic parent draft to test automatic return. Verify the child cannot reopen the draft through Messages or a text link. Before handoff, [check SMS access](README.md#check-sms-access-before-handoff) on each phone, including profiles with texting Off. Confirm the role and grants locally after restoring a package or changing its permissions.

For [installation requests](README.md#installation-requests), use matching versions on both sides. Verify the package is absent, approve a request and confirm that Android still has no new package. Exercise the separate file approval in the [isolated rehearsal](docs/validation.md#local-apk-installation-rehearsal). Before a downgrade, cancel outstanding file approvals, replace Request installation rules with Hide and sync every affected device.

For [temporary app access](README.md#temporary-app-access), use the same version of the integration and both apps. A previous integration may reject profiles with Ask rules. Before rolling back, change those rules to Hide, sync both phones and verify the app is unavailable. Keep a matching backup. Never assume a missing dashboard warning means a phone is enforcing a grant.

Install the matching integration, agent and launcher before [configuring texting](README.md#choose-who-can-text-in-kids-mode). Existing profiles default to **Send and receive**. With **Receive only**, the server withholds approved numbers on sync if the phone has not reported mode support. Update both apps and sync again. Check the current report, then verify the inbox and composer directly. Keep the phone with an adult during any version mismatch or rollback.

If temporary contact requests are enabled, check the [temporary texting flow](README.md#temporary-texting-with-a-new-number) using synthetic numbers. Install the matching server and agent before testing. Verify the grant on the requesting phone and its absence on a sibling phone. Repeat after expiry with management offline.

For either installation path, check [phone storage and retry steps](docs/platform-updates.md#check-available-storage). For optional third-party APK testing follow the [approval procedure](docs/local-apk.md) and [isolated rehearsal](docs/validation.md#local-apk-installation-rehearsal). Keep the test fixture outside the deployment bundle.

## Network recovery before an upgrade

Use the offline PIN to verify parent access first. Record the original network state privately. After applying a managed configuration, sync and verify the current revision, Private DNS and any requested VPN lockdown on the dashboard. The Agent checks for an enabled VPN service and respects the provider’s [always-on opt-out](https://developer.android.com/reference/android/net/VpnService#SERVICE_META_DATA_SUPPORTS_ALWAYS_ON). A configured provider with an unavailable service needs review. While the Agent is running in managed kids mode it listens for changes to the selected VPN package. Scheduled checks and startup reconciliation cover missed events. Allow for delays, especially during sleep. Re-enable the trusted provider and check actual connectivity. To switch providers, restore the previous settings first. During rollback, stay in parent mode until the agent confirms automatic DNS and removal of its managed VPN. Stop on an ownership conflict and verify Android settings before retrying. Restoring the server backup alone does not undo Android device policy.

## Upgrade and rollback drill

Use the [paired update procedure](docs/platform-updates.md) for compatible builds. Retain a matched snapshot set before testing.

Take an isolated server backup and a matching emulator snapshot before an upgrade. Include data and software versions for both sides. Keep every backup out of Git. Build the candidate from another clean checkout with the same signing identity and verify the complete bundle. Reject mismatched signers, components or unsupported data migrations. Test any server and app compatibility window in isolation.

For rehearsal, stop the test server, preserve its existing component directory outside custom_components, and extract the new ZIP into a fresh directory. Restart and inspect integration loading before installing the two verified APKs with adb install -r on the disposable emulator. Confirm policy revision, parent recovery, roles and message visibility before resuming tests.

If an upgrade fails, isolate the test network and restore the matching pre-upgrade server and emulator snapshots together. Never force an APK downgrade or reuse a rolled-back server against a live household. Recheck connectivity, policy revision, offline PIN, parent expiry and device revocations. Revoked credentials must stay revoked. If that cannot be demonstrated, keep the snapshot isolated. A separate server-only restore drill keeps newer phone policies in place until an owner verifies each phone. A coordinated phone and server rollback is still open. Production rollback, signing and unattended updates remain separate gates.

## When a save cannot be verified

Keep the phone with a parent. Choose **Refresh status** and check the current setting, pending approvals and phone reports before repeating an action. A connection failure can occur after a save. If verification keeps failing, check Home Assistant storage availability and free space. Preserve the current file and backup before any recovery. Avoid replacing household storage while Home Assistant is running. Check the restore procedure before starting from an older copy.

## Restore a household while phones retain newer policies

Use this drill only with isolated synthetic data. You need the Home Assistant owner account, access to the stopped server's configuration directory, a protected copy of the original backup and the offline PIN on each phone. Use current matching apps and integration. **Do not start a restored server on a live network.** Ensure that only one server can answer either phone address. Disable old automations, verify Home Assistant users and sessions separately, and isolate both phones until review.

New Core configuration backups made while the integration’s backup hook is active include an empty `kids_phone_backup_hold` file beside `configuration.yaml`. The hook removes its temporary file from the source after backup. If a backup is interrupted, a leftover file can put the original server into recovery at the next startup. Keep it isolated and follow the review below. Do not remove the reserved file to skip review.

1. With Home Assistant stopped, restore the disposable backup and install the current integration. Verify that `kids_phone_backup_hold` is present. If absent or uncertain, create an empty `kids_phone_restore` file beside `configuration.yaml` **before startup**. Use this manual step for legacy archives, direct store copies and any backup path you have not validated. Preserve the original backup outside the test directory. **The first startup rewrites the Kids Phone store.** It imports profiles, children, overrides and approved number lists. It holds confirmed registrations separately and drops pending enrollments, parent grants, requests, approvals, automation rules, device reports, Companion links and old dashboard events.
2. Start the isolated server. As Home Assistant owner, open Kids Phone. Expect **Review restored household**, the backed-up revision and the expected phone count. If normal device controls appear, stop the server and check the integration version and marker location. No other user should see the saved settings. Do not continue with a missing household, untrusted owner login or unexplained entries.
3. The integration consumes the automatic marker after saving and verifying the hold. If prompted, move only the manual `kids_phone_restore` file out of the configuration directory and choose **Refresh status**. The hold survives restart. Review every profile, override and texting list. Check **I reviewed the restored settings and contacts**, then **Resume household**. This creates fresh text approval periods and makes the owner the sole Kids Phone parent. Keep phones isolated. Correct stale settings, particularly contact lists, school zones, allowed apps and network settings, before reconnecting any phone.
4. Use an independent inventory to identify retired or previously revoked phones. Choose **Discard restored registration** only after verifying the child and phone suffix. Leave uncertain registrations held. Discarding blocks the old registration. It does not remove local restrictions, erase messages or let an enrolled agent scan a new QR.
5. Allow one trusted phone to reach the isolated server. Unlock the agent with the offline PIN and select **Get restore code**. Refresh the owner dashboard. Match the child and phone suffix under **Phones awaiting restore**. Enter the eight-character code only in that panel and select **Confirm restored phone**. The three-minute window allows three incorrect entries. A replacement keeps the original deadline and attempt count. After lockout, wait until the deadline. Obtain a fresh code after any policy edit.
6. Choose **Sync now** twice. Check the reported revision and test the actual restrictions before returning to kids mode. The new revision must exceed the phone's prior revision. Confirm that earlier texts remain hidden in kids mode. If the device proof is missing, registration is absent, a required zone is missing or a phone cannot report, keep it isolated. Do not clear storage or force a downgrade.
7. Repeat one phone at a time. Verify all phones again after the last revision change. Reconnect Companion, review parent permissions, and recreate only trusted automations with new rule IDs. Confirm that revoked phones remain denied. Verify DNS, VPN and kiosk behavior on the handset separately.

A higher revision reported by a confirmed phone also blocks sync for that phone and displays a warning. Stop the affected server, preserve it for investigation and repeat the marked restore from a known backup. This check cannot detect an old backup at the same revision or recover already delivered grants. Starting without the marker can reactivate old registrations and permissions before any phone checks in.

## Reproduce the server tests

Use a full checkout and a fresh Python 3.13 environment. The upgrade test reads the reviewed legacy integration from commit `a1b41ee`. All test servers bind only to loopback and run in disposable directories. Keep the debug package bundle local.

```sh
python3.13 -m venv .venv
.venv/bin/python -m pip install -r tests/requirements.txt playwright==1.58.0
.venv/bin/python -m playwright install chromium
export KIDS_PHONE_ZIP="$bundle/kids_phone-0.1.0.zip"
.venv/bin/python tests/live_home.py
.venv/bin/python tests/browser_home.py
.venv/bin/python tests/upgrade_home.py
.venv/bin/python tests/restore_home.py
KIDS_PHONE_CORE_BACKUP=1 .venv/bin/python tests/restore_home.py
KIDS_PHONE_CORE_BACKUP=encrypted .venv/bin/python tests/restore_home.py
.venv/bin/python tests/browser_restore.py
KIDS_PHONE_CORE_BACKUP=encrypted .venv/bin/python tests/browser_restore.py
```

The live install and browser checks require a byte-for-byte match between the archive and the checkout. The migration rehearsal installs the earlier component, creates a synthetic household, saves the closed household store, installs the current integration, updates a profile and restarts. It then restores the earlier integration and matching household store. The test verifies that both the integration and its policy module load from the temporary server. It does not roll back Android, production data, or revoked device permissions.

The first restore test replaces only the synthetic household store. The next two use plain and encrypted [Core configuration backup and extraction](docs/validation.md#core-configuration-restore). Before taking a recovery backup, verify that newly created users and integration settings have persisted. An early lab backup restored the household without preserving both identities. If the owner or integration entry changes during a drill, stop before reconnecting phones.

## Check kiosk protection after an upgrade

On the upgraded Device Owner emulator, Android continued using the old admin policy declaration after the APK changed. Reboot the disposable emulator after updating both packages. Sync again after returning to kids mode. Verify the current phone report shows managed mode, locked launcher and both activity and system protections. Confirm that parent mode is off. Treat missing, old or failed readings as incomplete setup. Keep the device with the parent until [the checks](docs/validation.md#kiosk-protection) pass.

To back out, authenticate locally, release the test kiosk and verify the original restrictions and Home behavior before changing packages. Do not uninstall an active administrator or clear its data to recover. The saved restriction baseline is needed for restoration.

## Unlock offline

1. During initial setup, choose **PIN** (4–16 digits) or **Password** (4–64 characters including a letter). Enter it twice, save it and keep it private. Use a long, unique value. To change it later, use **Change PIN or password** while locked and enter the current credential. Saving it does not open parent mode.
2. Keep the phone unlocked and the agent in front. Enter the saved PIN or password and choose **Unlock offline**. If another window interrupts the check, return to the agent and enter the PIN again. A countdown means the phone is delaying the next attempt. Wait for it to finish.
3. Verify **Parent mode** before changing settings. The last saved offline duration applies, including a child override. The default is 15 minutes. Choose **Return to kids mode** and verify the launcher is locked again on a managed phone.

A wrong or interrupted verification can start a delay. It starts at two seconds and doubles up to 1,024 seconds. Restarting the phone ends parent access and restarts the charged delay from boot. Elapsed time during startup counts. A successful local unlock resets the failure counter.

If the PIN is lost and the phone can reach Home Assistant, use **Request parent access** and have an authorized parent approve it. That temporary session does not reveal or reset the PIN. Recheck the local recovery path before enabling restrictions. The preview has no remote PIN replacement or universal code. If both methods are unavailable, keep the device with an adult and restore connectivity or access to the designated parent account. Do not erase agent storage. Manufacturer recovery may require erasing the device.

## Check Phone access

For a Device Owner phone, enter parent mode, open the Agent and choose **Allow Phone access** before **Prepare test kiosk**. If Android does not prompt, open **Settings → Apps → Kids Phone Agent → Permissions → Phone** and allow access. Existing managed phones need the same check after upgrade. Sync and verify the permission in the dashboard. Ordinary installs continue to use Android’s usual incoming call notifications.

If **Incoming calls may be hidden** appears below Phone on the child's Home screen, restore Phone access for the Agent. The Phone button stays available. With both apps updated, return to Home and keep it visible. The Agent checks for a change against its last successful report and attempts to sync automatically. If offline, the dashboard can still show the previous state. Verify a fresh report and test a call before handoff.

Kiosk mode can hide Android’s incoming call banner. The Agent uses Phone permission to ask Android to show its own call screen while ringing. Test Answer, Decline and return to locked Home on the actual handset before handoff. Keep the phone with a parent if controls are missing or the permission is revoked.

Before handoff, check the phone report in Home Assistant or the hosted Family page. A positive check means Android reported a default dial pad, no user restriction on outgoing calls and, when managed, permission for that package in lock task. It cannot establish carrier service or emergency calling. Open **Phone** on the child’s screen and verify the dial pad and return to Home. If access is unconfirmed, update both apps and sync. If the check fails, review the default Phone app, outgoing call restrictions and kiosk configuration with the parent.

## Interrupted pairing

If setup closes after scanning, reopen the Agent and unlock parent mode if prompted. After parent access expires, **Sync now** stays hidden until you unlock or the phone is paired. Check the selected child and phone in the dashboard. If you already confirmed the phone, keep the Agent open. It checks for approval automatically and tries both saved addresses when needed. Look for **Phone connected** and a current settings report. If automatic checks time out, restore connectivity and choose **Sync now** before restarting pairing.

If a phone is still awaiting confirmation and the code is gone, unlock parent mode on that phone and choose **Get replacement code**. For multiple pending phones under one child, match the ID under **Phone details** to the dashboard. Enter the latest eight digits, confirm and keep the agent open while it syncs. Each replacement invalidates the previous code. The three-minute window starts at QR creation and allows three failed confirmation attempts in total. Ordinary sync never shows or replaces the code.

If the window expired, the QR never reached the server, or the issuer lost access, revoke any abandoned pending entry, choose **Restart pairing** while unlocked and generate a fresh QR. Only use restart on a phone with no saved policy. The phone retains pending setup after a rejected request because the other endpoint may have accepted enrollment. Check both addresses before starting over. Never paste a QR, confirmation code or recovery PIN into a support ticket.

## Configure music and other optional apps

New profiles give Apple Music no shortcut or launch rule. Under **Starter profiles**, open the desired profile and **Apps in kids mode**. Choose **Apple Music access**. This edits the same package rule as entering [Apple Music on Google Play](https://play.google.com/store/apps/details?id=com.apple.android.music). The package ID is `com.apple.android.music`. The choice does not install the app or sign in.

* **Allow** makes the app eligible during permitted hours and within the remaining budget. Prepare the kiosk again after adding an allowed app.
* **Ask a parent** requires app requests to be enabled and a temporary grant. Prepare the kiosk again for this rule too.
* **Request installation** requires installation requests to be enabled. Installation leaves the app hidden until its access rule changes.
* **Hide** keeps the shortcut and managed allowlist entry out of kids mode. **Block requested** also requests suspension of eligible installed apps on a prepared Device Owner phone. Check the actual phone report. Ordinary installations only control launcher shortcuts.

Select **Review changes**. Parents with management and profile permissions can see exceptions to changed rules in the confirmation. Under **Children**, open **App overrides** to change one child's access. Select **Follow profile** to restore the default. Save the child. A deliberately selected value stays in effect across profile changes even when it originally matched the profile.

Kids Phone cannot filter explicit songs or verify Apple Music content settings. Check the installed app, account and available restrictions in parent mode. Keep the app unavailable if you cannot verify the required limits. Test playback controls, downloads and notifications before relying on the kiosk.

## Review phone reports

Choose **Refresh status** before handing a phone back. Compare the requested policy with the saved revision and inspect the time of the last report. The Family card, protection checks under Phone details, and the reported period and app status under Phone policies update as reports arrive. A notice flags changes because other details, such as installation approvals, still reflect the last full refresh. If a different policy revision arrives while you edit, copy your draft and refresh before comparing settings. A recent check-in does not extend the lifetime of an older app report. Switching away from the dashboard can clear unsaved edits and one-time QR codes. Refresh on return and cancel any abandoned repair.

For each phone showing **App controls need attention**, open **Configured apps**. Check the requested rule, Android observation and suggested action. **On kiosk allowlist** means Android listed the app for lock task mode. **Off kiosk allowlist** can still leave an app available outside the kiosk. If you see **Kiosk enforcement unverified**, follow the displayed action and sync from kids mode. Check the Home role, lock and system restrictions on the phone. For example, a protected app can remain unsuspended even when Block is requested. A paused app may be following its schedule. An unreported package needs a direct check on the phone. The agent reports at most 40 configured packages in alphabetical order. Confirm behavior in kids mode after syncing again.

## When an enrolled phone cannot sync

Check both configured HTTPS addresses and their trusted certificates. Keep certificate verification enabled. Unlock Android after a restart, enter parent mode and choose **Sync now**. If the agent reports that its credential is unavailable, keep the device with a parent. The last saved restrictions remain local and new policies cannot reach the device until authentication succeeds.

Retry after Android is fully unlocked. Compare the phone and dashboard revisions after a successful sync. Do not clear app storage or uninstall the agent. That can destroy the information needed to release restrictions. If the saved credential remains unreadable on an otherwise intact test phone, use the procedure below.

### Repair a phone credential

Keep the selected phone in hand. You need the offline parent PIN, the existing server addresses, a saved policy and a confirmed registration. The active Home Assistant owner needs all Kids Phone permissions and access to the configured zones. Resolve any backup hold or rollback warning first.

1. On the dashboard find the phone by child and phone suffix. Open **Repair phone credential** and choose **Create repair QR**. Keep the QR private. You have three minutes to complete both steps.
2. Enter parent mode on that phone. Choose **Scan repair QR**. Check that the suffix shown with the code matches the phone on the dashboard.
3. Refresh the dashboard and reopen **Repair phone credential**. Enter the eight characters displayed on the phone under **Repair code** and choose **Confirm repair**. Never enter a code supplied by another person. If the phone did not show a code, cancel the pending repair before starting over. Three incorrect guesses end the attempt.
4. Choose **Sync now**. If an app upgrade or network interruption occurs after approval, reopen the agent and retry sync before requesting another QR. A pending repair can still finish from a saved replacement. If saving fails, check available storage, restart the agent and retry sync. Compare the saved revision and phone check-in with Home Assistant. Review any requests, app approvals and reward rules that need to be issued again. Return to kids mode and verify the restrictions before handing the phone back.

Cancellation before confirmation keeps the original credential valid. Repair cannot change server addresses, recover erased storage, fix an invalid certificate or reconnect a revoked registration. If the phone still reports an unavailable credential after restarting, verify the registration and storage with the owner. If both saved replacements were lost and the original credential is unreadable, repeat the repair with a fresh QR and a new confirmation. A used QR cannot approve a different replacement. Keep the phone out of use until a successful check-in and a local review of the saved restrictions.
