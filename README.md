# Kids Phone

A Home Assistant integration and two Android apps for a family-managed phone. The goal is a simple home screen with calling, approved texts, a clock, read-only contacts and calendar, and apps chosen by a parent.

**Development preview. Use synthetic data and a disposable emulator only.** This build cannot guarantee a safe kiosk. Do not replace an existing phone management system, transfer a SIM, enroll a child's phone or expose the test API publicly.

[Product defaults](docs/kids-phone-kiosk.md) · [Engineering plan](docs/kids-phone-engineering.md) · [Validation](docs/validation.md) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md)

[Roadmap](ROADMAP.md) · [Implementation checklist](IMPLEMENTATION_STATUS.md) · [Test matrix](TEST_MATRIX.md) · [Deployment](DEPLOYMENT.md) · [Physical pilot](PHYSICAL_DEVICE_TESTING.md) · [Changelog](CHANGELOG.md)

## Restoring a backup

[Keep restored servers isolated until owner review](DEPLOYMENT.md#restore-a-household-while-phones-retain-newer-policies). New Core configuration archives made with the Kids Phone backup hook include a recovery marker. An interrupted backup can also put the source household into review on restart. Older archives and direct file copies need a manual marker.

## Current implementation

| Component | Implemented in this preview | Still requires work |
| --- | --- | --- |
| Home Assistant | Household claim, permission checks, editable starter profiles, child overrides, approved numbers, QR generation, device confirmation, revocation, unlock and extra-time requests | Live household validation, full dashboard, request automation, physical Companion checks, location permissions and release management |
| Agent | HTTPS sync, cached policy, Android Keystore protection for device proof, recovery PIN with backoff, timed sessions, manual kiosk setup and reversible Private DNS settings | Production enrollment, policy authenticity beyond transport, automatic reconciliation, recovery after data loss, relocking across tasks and lifecycle transitions |
| Launcher | Clock, dialer shortcut, approved app shortcuts, contacts and calendar readers, default SMS receiver, text composer and inbox filtering | Real carrier testing, notifications and alternate surfaces, MMS, RCS, Workspace sync and isolation, per-child media controls |
| Rules | Text approval periods, session expiry, foreground time estimates, launch schedules and local school-zone checks | Mid-session reliability across devices, multi-window accuracy, real GPS testing, family-wide budgeting, VPN outage testing and network policy reconciliation, package management and approved updates |

Ordinary installation provides a replacement home screen. Users can switch apps and defaults. Device Owner is experimental. The test allowlist includes the agent, launcher, system dialer and explicitly allowed packages at setup time. Withdrawal removes managed entries automatically. Reapply manually to approve additions. Hiding an icon does not prevent other apps from opening it. Treat all unsupported settings as unenforced.

## Build and test

The development build uses JDK 21, Gradle 9.5.1 and Android SDK 37. The minimum Android API is 31. Use the same development signing identity for both packages. No signing keys or prebuilt binaries are distributed.

```sh
cd android
gradle :agent:assembleDebug :launcher:assembleDebug :agent:assembleDebugAndroidTest :launcher:assembleDebugAndroidTest testDebugUnitTest
cd ..
```

Run the integration tests with Python 3.13 in a disposable virtual environment. The registration test uses Home Assistant libraries with simulated web and panel registration.

```sh
python3.13 -m venv .venv
.venv/bin/python -m pip install -r tests/requirements.txt
.venv/bin/python tests/live_home.py
.venv/bin/python -m pytest -q tests
node --check custom_components/kids_phone/panel.js
python3 scripts/public_check.py
```

For a test instance, copy the kids_phone directory under Home Assistant's custom_components folder. Restart the isolated instance, add Kids Phone through Integrations, open its sidebar panel and claim the household as an administrator. Add a synthetic child and choose a starter profile. The phone requires reachable HTTPS addresses with trusted certificates. Set and verify an offline PIN on the agent before scanning. Enter the one-time code displayed by the agent in the panel. Refresh the phone and compare policy revisions. Two emulators exercised the HTTPS exchange using generated QR images. Physical camera setup and a live Home Assistant login still need validation.

## Companion and device reports

A parent with location and device permissions can link a confirmed phone to an existing Home Assistant Companion device tracker. Choose the tracker under Devices and save. Refresh to see tracker freshness, the number of recently reporting Companion sensors on that device, and the independent agent report. The interval defaults to 30 minutes. Kids Phone stores the linked entity ID. It reads report timestamps without copying tracker coordinates or sensor values into the management history. Use Home Assistant for location and history.

The phone reports its cached revision, Android roles and observed settings at sync time. A stale or missing report cannot confirm the current state. A parent with management access can review the last 50 administrative operations.

## Kiosk safeguards

Prepare the test kiosk in an active parent session on a disposable Device Owner emulator. End the session on the phone, then sync again. Under Devices check for a current policy revision, a locked kiosk, the activity launch guard and all required system restrictions. If any check is missing, stale or unsuccessful, keep the device with the parent. The agent pauses optional apps when required protections fail to apply.

The owner asks Android to block activities outside the allowlist even when launched inside an existing task. It keeps the power menu and lock screen available and restricts notification content on a secure lock screen. Kids mode also restricts overlays, user creation and switching, account changes, app installs and removal, date and time settings, VPN configuration and Private DNS configuration. Parent mode restores the prior admin settings. Network restrictions already in force remain active. A configuration lock alone cannot verify DNS filtering or VPN behavior.

Core calling remains separate. The launcher and agent reserve known settings, browser, mail, store and Companion packages for parents, including apps that handle generic browser, store and mail intents. A profile can retain an Allow request while the device reports that package as reserved. This check cannot identify every app with an embedded browser, messaging surface or file picker. Test each approved app separately. The [physical checks](PHYSICAL_DEVICE_TESTING.md) remain necessary before relying on incoming calls, emergency access or notification privacy.

## Checking network policy

For a disposable Device Owner phone, start with automatic Private DNS, no managed VPN and a verified recovery PIN. Select the provider and optional installed VPN in the household profile. Sync and open parent mode to apply the settings on the phone. Sync again to report the result. A profile change alone does not replace an existing Android network setup.

The dashboard flags a requested VPN that lacks matching lockdown and an unexpected always-on VPN when none was requested. Old reports and mismatched revisions need a fresh sync. The agent checks Android settings. Test actual filtering separately. Ordinary installation cannot enforce this configuration.

To change providers, review the current setup and choose **Restore network settings** in parent mode before applying a new configuration. If the recorded provider or VPN differs from Android, the agent refuses to clear the conflicting settings. Keep the phone with a parent and identify the owner of the change. See the [network test](docs/validation.md#device-owner-network-test) and [outage rehearsal](docs/validation.md#vpn-outage-and-local-rollback).

## Managing apps

Enter the Android package name under Apps in kids mode for a profile or App overrides for a child. Verify the package and publisher before approving access. New entries start hidden.

| Rule | Ordinary installation | Device Owner with the test kiosk prepared |
| --- | --- | --- |
| Hide | Omit the shortcut | Also withdraw the optional lock task entry. The app can still run in the background. |
| Block | Omit the shortcut | Also request [Android package suspension](https://developer.android.com/work/dpc/security) for eligible installed apps in kids mode. |
| Request installation | List an eligible missing package for parent review. Keep its shortcut hidden after installation. | Also keep it outside the optional kiosk allowlist. |
| Ask a parent | Offer a shortcut during a temporary grant. Other Android entry points remain possible. | Prepare eligible apps locally. Only approved minutes within the normal schedule and budget are available. |
| Allow | Offer a shortcut subject to launch limits | A parent must prepare the kiosk again to add an app to lock task. Usage and schedule checks still apply. |

In parent mode select **Manage configured apps** in the agent. For eligible entries, **Open in Google Play** asks the system Play Store to show the listing. Confirm the publisher, permissions and price yourself. The option is unavailable when there is no supported system store. **Open Android app details** leads to Android’s removal controls. Back up any needed data before choosing Uninstall. Opening a settings page or listing never confirms installation or removal. Return to the agent, refresh installed status and sync. Keep Companion hidden so background reporting remains possible.

The agent skips suspension for system apps, non-launchable packages and protected roles such as the dialer, keyboard, management apps, configured VPN and Companion. In parent mode it releases suspensions it recorded. A pre-existing suspension stays in effect. A blocked app may still be available if Android refuses the action or the agent has not reconciled a package change yet. Verify the result before handoff.

Parents with both management and profile permissions can expand **Configured apps** on a confirmed device. The phone reports observations for up to 40 configured package names in alphabetical order. After a change, sync once to receive the policy and again to send observations. Check the kiosk lock and safeguards alongside the allowlist. An entry on the allowlist can still be restricted by the launcher. Unreported or stale data needs a fresh check. Android package visibility can make an installed package appear missing. A package name does not establish publisher trust.

For an independently verified publisher file, follow the [local APK approval procedure](docs/local-apk.md). The phone needs a parent session and a fresh, device-specific approval before submission.

To update Kids Phone itself, use the [paired update procedure](docs/platform-updates.md).

## App launch restrictions

Configure apps in a profile or add a child override. Choose Allow for an installed package. New rules default to Hide. In parent mode grant usage access to the launcher and, for the Device Owner test kiosk, the agent. Missing usage access pauses managed shortcuts. Phone, approved texts, clock, calendar and contacts stay outside app budgets. Schedules use the local day and reset at local midnight. With matching apps, verified parent sessions are excluded from both shared and individual totals. Returning early ends the exclusion immediately. Restarting the phone ends parent access. Completed parent intervals can still be excluded after restart. An interrupted session, clock correction or upgrade from an older agent can cause some parent use to count toward the child’s day. The phone saves daily app totals locally. If Android drops events on restart, use since the last check can be lost. Estimates depend on Android reporting foreground and lock events.

The Device Owner test kiosk checks scheduled hours and shared and individual budgets during use. When a limit is reached it removes affected optional apps from Android lock task. The launcher checks the school zone when opening an app. The Device Owner agent can also withdraw an active app based on a recent school location. In the paired agent's parent mode, choose **Open Alarms & reminders** if available. Allow the agent to schedule alarms, return and sync. Check the device report in Home Assistant. Android can delay checks after process death, especially without [exact alarm access](https://developer.android.com/develop/background-work/services/alarms). Permission alone cannot prove timely delivery. Ordinary installation checks shortcuts only.

[Home Assistant automations](docs/automation.md) can remind parents to review requests or start a bounded pause for one child. Both options start disabled. A parent chooses the target and duration before enabling a pause.

### Daily limits for individual apps

1. Under **Starter profiles**, open **Daily app limits**, enter the package name and choose **Add daily limit**. Each new entry starts at 15 minutes. Set a whole number from 0 through 1440 and choose **Review changes**.
2. In the child's **Daily app limit overrides**, change that package to give one child a different limit. Choose **Save child**. Clear the field to inherit again. Other packages keep their own settings.
3. Update both Android apps, sync and check the device report. Older versions can ignore these limits even when the saved policy revision matches. Test the actual cutoff on a disposable device before relying on it.

Each starter profile uses its default per-app limit until you add a package. A package limit replaces that default. Zero uses shared time only. For example, with a shared hour, a 30-minute default and a 10-minute limit for a game, the game can use up to 10 minutes. If only 3 shared minutes remain, it gets at most 3. Extra shared time never raises the game's 10-minute cap. The same limits apply to temporary app approvals.

Limits never grant launch permission. A limit for a hidden or uninstalled app stays saved until you remove it. Up to 200 distinct package limits can apply to one child after inheritance. The ordinary launcher checks when opening shortcuts. Only the Device Owner test kiosk attempts to interrupt an open app.

### If the launcher closes unexpectedly

Update both packages together. The Device Owner test kiosk puts a restricted activity underneath Home. If Android closes Home, this activity tries to reopen it. Repeated crashes leave buttons for Home, the phone and parent access. Parent release requires a valid session. After an unexpected exit from Android lock task, the agent tries to relock and reports the interruption on sync. Keep the phone with a parent, review the settings, release the test kiosk and prepare it again before retesting. A clean report cannot prove uninterrupted confinement.

### Weekly breaks

In **Starter profiles**, open the child's profile and expand **Weekly breaks**. Each profile starts with no extra pauses. **Add break** starts with Monday through Friday from 16:00 to 17:00. Change the days and times, then choose **Review changes**. Add up to 14 same-day intervals. Two breaks can touch but cannot overlap on the same day. For a dinner break, for example, select all seven days and set 18:00 to 18:30. Optional apps pause at 18:00 and become eligible again at 18:30 if the rest of the schedule and the remaining budget permit.

In the child's **Weekly breaks** section, choose **Replace for this child** to edit a copy of the profile schedule. An empty replacement skips profile breaks. Choose **Follow profile** to resume inheritance. Save the child, sync the phone and refresh the dashboard. Update both apps if the dashboard warns about missing support. A received policy alone does not demonstrate enforcement. The normal opening hours, bedtime, school zone and time budgets still apply.

### Installation requests

1. Check the publisher and exact Android package name. Choose **Request installation** for the package in the profile or a child override. Enable **Allow installation requests**. Teens starts enabled, Young Kids and Older Kids start disabled. The default review window is 30 minutes, the wait after a decline is 30 minutes and the approved parent has 15 minutes to act. No packages are listed by default.
2. Sync the agent. In kids mode, choose **Ask to install an app** and select a package. Only missing, eligible packages among the first 40 configured package names in alphabetical order are offered. Android can limit package visibility. Hidden apps do not become suggestions.
3. Refresh Home Assistant. Verify the child, phone suffix, package and recent phone report. Choose **Approve installation handoff** or decline. Reviewing requires all five permissions **Manage**, **Profiles**, **Unlock**, **Devices** and **Updates**. Approval lasts up to 60 minutes, ending by local midnight on the phone.
4. Tap **Check installation request**. A parent takes the phone, unlocks parent mode and verifies the listing in Google Play when available. To use a local APK, the parent must also [approve the specific file](docs/local-apk.md). Keep the phone until Android finishes and verify what was installed.
5. Return to kids mode, sync and refresh the panel. Installation leaves the shortcut hidden. Choose **Ask a parent** or **Allow** separately if the child should use the app. Prepare the Device Owner kiosk again after changing access.

Changing the policy, restarting the phone or reaching the local deadline ends the phone's handoff. An already-open Android or store screen can outlive a timer. Ordinary installation cannot prevent access through other launchers or stores.

### Temporary app access

1. Verify the publisher and install a test app. Choose **Ask a parent** for its package. Under **Temporary app access**, turn on **Allow app requests**. New Older Kids and Teens profiles start enabled with 15 and 30 minutes respectively. Young Kids starts disabled. All three start with a 30-minute request window and a 30-minute wait after a decline.
2. Save and sync. On Device Owner, unlock the agent, grant usage access for both apps, and prepare the test kiosk again. Only installed, launchable, eligible third-party apps can be requested. System apps, protected roles and parent-only apps are excluded.
3. In kids mode, open the agent and tap **Ask to use** beside an app name. A parent with Manage, Profiles and Unlock should refresh the panel and verify the child, phone suffix and exact package. Select the minutes and **Approve temporary app access**, or decline.
4. Check the request on the phone. The timer starts at approval and runs even while the screen is off. Foreground use counts against the existing daily and individual limits. School restrictions and scheduled pauses still apply. The maximum is 60 minutes or local midnight, whichever comes first.

Only one app request can be active per phone. A reboot or received policy revision ends the grant. Changing Ask to Allow requires local kiosk preparation again. A delayed Android timer can leave an app running past its deadline. Ordinary installation controls the shortcut only.

### Read-only contacts and calendar

In parent mode, open **Contacts** and **Calendar** in the launcher and grant read access. Check both lists in kids mode. Contacts shows phone numbers and names. A name supplied by an email field or containing an address marker is omitted. A phone number in this list does not grant permission to text it.

The calendar shows the next 30 days from visible device calendars. Private and confidential events show their time and **Busy**. Titles with an address marker show **Calendar event**. Canceled and declined entries are skipped. Names and titles can still contain personal details. Review the synced accounts and calendars before handoff.

These lists stay read-only in the launcher. Unlock **Parent access** and choose **Open Workspace** in the agent to edit records. Save before the timer ends. This menu can open preinstalled Contacts, Calendar, Gmail, Drive, Docs, Sheets and Slides when supported. A missing shortcut can mean the app is absent, suspended, disabled or installed separately. On ordinary installations an open app can remain usable after the timer ends. Check the launcher again after the changes reach Android. Account sync and other apps have their own settings.

### Choose who can text in kids mode

1. Make Kids Phone the default SMS app. In Home Assistant, enter full international numbers with a leading plus sign under **Shared family contacts**. Choose **Save family list**. Add any **Additional approved numbers** on the individual child and choose **Save child**. Either list grants access. Removing a number from just one list leaves it approved if it remains on the other.
2. With both profile and contact permissions, open **Starter profiles**, select **Profile texting** and choose **Review changes**. Confirm the affected children. To change one child, set **Child texting** and choose **Save child**. Select **Follow profile** to restore inheritance.
3. Sync each phone. Check **Requested texting**, the latest policy report and the default SMS role. Try the actual controls in kids mode. An offline phone keeps its previous rule until it syncs.

| Mode | What the child can do |
| --- | --- |
| Send and receive (default) | Read and send individual SMS with approved numbers. Temporary texting can be enabled separately. |
| Receive only | Read approved texts from the current approval period. The composer and temporary texting are unavailable. |
| Off | Messages is hidden. The launcher retains incoming SMS for parent review. Temporary texting is unavailable. |

**Off resets history for the child.** When texting resumes, each approved number starts a new period. Earlier messages stay private, including those received while texting was off. Switching directly between two-way and receive-only access preserves uninterrupted approvals. Calls and parent-mode SMS remain available in all three modes. Ordinary installation cannot lock down other messaging apps.

**Unsent drafts are temporary.** Leaving Messages, opening another text link or changing access clears the draft. A timed parent session ending or being replaced closes the inbox. Before handing the phone back, reopen Messages in kids mode and check that private messages and unfinished text are gone.

### Check SMS access before handoff

Sync the phone after a change, then sync again to report the saved policy revision. In Home Assistant choose **Refresh status**. Check the device card for a recent report, matching revision and both default apps. Parents with contact access can also check the SMS permissions. A missing permission and an unknown permission need different follow-up.

* For a missing role, open Kids Phone in parent mode and select **Messages** to request the SMS role or **Set home app** for the launcher. If Android does not prompt, review Default apps in Android Settings.
* For missing permissions, open Android Settings, then Apps, Kids Phone, Permissions. Check SMS access for the launcher. Read and receive matter even with texting Off because the parent still needs retained texts. Send is required for two-way texting.
* For an unknown result, confirm both apps are installed, enabled and current. Sync again. Check the actual default apps and permissions on the phone before returning it to a child.

A role or permission report cannot confirm carrier delivery, private retention or the absence of notifications on other devices. Test incoming messages with synthetic numbers before handoff.

### Temporary texting with a new number

1. Install the matching integration and both Android apps. Make Kids Phone the default SMS app. In **Starter profiles**, find **Temporary texting**. Older Kids and Teens start enabled. Young Kids starts disabled. Each starts with 15 minutes of access, 30 minutes to answer and a 30-minute wait after a decline. Use **Contact requests** on a child to override the profile.
2. In kids mode, open the management agent and enter a plus sign followed by the country code and number, using 8–15 digits with no spaces. Tap **Ask to text this number**. Only one request can be active per phone.
3. Refresh the parent panel. Verify the child, phone suffix and full number with someone you trust. Choose the minutes and **Approve temporary texting** or **Decline contact request**. Approval allows sending and receiving ordinary SMS on that phone. It leaves both permanent lists unchanged.
4. Tap **Check contact request** while the request is still current. The timer starts at approval. After the phone receives permission, only messages from that approval period appear. Expiry hides them again. A later approval starts fresh. Parent mode retains access to the history.

The limit is 60 minutes or local midnight, whichever comes first. Restarting the phone or receiving a new policy revision ends access. An offline phone cannot learn about a remote change until it reconnects. Ordinary installation cannot prevent opening another messaging app.

### A one-time schedule exception

1. In **Starter profiles**, open **Schedule exceptions**. Teens starts with requests enabled. Young Kids and Older Kids start with them disabled. All three start with a 15-minute maximum, 30-minute expiry and 30-minute wait. Enable requests and set the maximum duration (up to 60 minutes), request expiry and wait after a decline. Under each child, **Schedule requests** can follow the profile, allow or disable requests. Save and sync both apps on the test phone.
2. While exactly one opening time, bedtime or weekly break blocks optional apps, open the agent in kids mode and choose **Ask for a schedule exception**. Overlapping restrictions offer no request. Update both Android apps if the option is missing.
3. A parent with **Manage**, **Profiles** and **Unlock** refreshes the dashboard, checks the child, phone and interval in phone local time, then chooses **Approve exception** or **Decline exception**. Choose a shorter duration if needed.
4. Choose **Check schedule request** on the phone while the request and interval are still current. The timer starts when the parent approves. For example, approving 15 minutes at 18:25 during a break ending at 18:30 gives at most five minutes. School restrictions, app eligibility and time budgets still apply. Parent mode stays locked.

A phone can have one schedule exception at a time. Once received, it can run offline until local expiry. The phone stops honoring it at the end of the interval, midnight, a clock offset change, reboot or receipt of a new policy revision, whichever happens first. Remote withdrawal needs connectivity. Ordinary installations can restrict launcher shortcuts only.

### Extra time

In Starter profiles, expand a profile to edit the maximum grant, request expiry and wait after a decline. Young Kids starts with a 15-minute maximum, 30-minute expiry and 30-minute wait. Save a child override to enable or disable requests for that child. In kids mode, open the agent and choose Ask for extra time. A parent with both Manage and Unlock permissions can refresh the panel, review the request and approve a shorter duration or decline. Check the request on the phone.

Check for approval before the request expires, on the same day and without rebooting. After upgrading from a build without this check, a pending request may need to expire before you can ask again. Approval increases the shared allowance on that phone for a fixed window starting when the parent approves. The timer runs even if the phone is offline. Grants do not stack. A repeated sync cannot refresh a received grant. The bonus ends at expiry, a local date change or reboot. A disabled rule cancels the bonus on the next successful sync. App caps, school launch rules and bedtime continue to apply. Parent access follows a separate approval process.


### School zone

Choose a Home Assistant zone and weekday hours in the profile. Sync, then grant the launcher precise location while in use from parent mode. For the Device Owner kiosk, open **Open agent location settings**, select **Permissions** and **Location**, enable precise location and allow access all the time. Sync again and check the permission report using an account with location access. Recheck the kiosk after leaving parent mode.

The launcher and agent consult the most recent available location on the phone. They do not request continuous GPS sampling. An unavailable, stale, mock or uncertain reading leaves the normal schedule in effect, even at school. Location permission alone cannot establish that a recent reading exists. The agent rechecks eligible apps at most a minute apart when Android runs its timers on time. Android may delay background work. Ordinary installs cannot stop an app already running. Home Assistant Companion remains separate.

## Emulator validation

Use a fresh emulator without accounts or a SIM. Keep real handsets disconnected. The Android instrumentation tests operate on local app state. The offline test seeds a synthetic approved sender and generates a random recovery PIN internally. Use a separate clean emulator for interactive PIN setup.

1. Install the agent, launcher and agent test APKs. Run OfflineTest and assign the SMS role to the launcher. Check for a successful instrumentation result.
2. Use the emulator SMS simulator to send one message from the approved fixture and one from the second fixture in InboxFixture. Only the first should appear.
3. Run InboxFixture with the instrumentation argument demoStep set to parent. Confirm both texts are visible. Use approve to return to kids mode and approve the second sender. A new text from that sender should appear while the earlier one stays hidden.
4. On a separate Device Owner test run, select the launcher for Home. During a parent session use Prepare test kiosk and open the launcher. Check Android lock task state at expiry and after a reboot. Record any time spent outside the kiosk. Never use the instrumentation APK on an everyday device.

The local hooks are opt-in for each clone. Review [contribution instructions](CONTRIBUTING.md) before the first commit. CI checks public content, panel behavior, policy tests, a temporary Home Assistant installation and restart, Android builds and packaging. It does not publish a release.
