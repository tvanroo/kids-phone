# Kids Phone

A Home Assistant integration and two Android apps for a family-managed phone. The goal is a simple home screen with calling, approved texts, a clock, read-only contacts and calendar, and apps chosen by a parent.

**Development preview. Use synthetic data and a disposable emulator only.** This build cannot guarantee a safe kiosk. Do not replace an existing phone management system, transfer a SIM, enroll a child's phone or expose the test API publicly.

[Product defaults](docs/kids-phone-kiosk.md) · [Engineering plan](docs/kids-phone-engineering.md) · [Validation](docs/validation.md) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md)

[Roadmap](ROADMAP.md) · [Implementation checklist](IMPLEMENTATION_STATUS.md) · [Test matrix](TEST_MATRIX.md) · [Deployment](DEPLOYMENT.md) · [Physical pilot](PHYSICAL_DEVICE_TESTING.md) · [Changelog](CHANGELOG.md)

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

## App launch restrictions

Configure apps in a profile or add a child override. Choose Allow for an installed package. New rules default to Hide. In parent mode grant usage access to the launcher and, for the Device Owner test kiosk, the agent. Missing usage access pauses managed shortcuts. Phone, approved texts, clock, calendar and contacts stay outside app budgets. Schedules use the local day and reset at local midnight. Estimates can include parent usage and can be inaccurate after clock changes or missing OS events.

The Device Owner test kiosk checks scheduled hours and shared and individual budgets during use. When a limit is reached it removes affected optional apps from Android lock task. The launcher checks the school zone when opening an app. Android can delay checks after process death, especially without exact alarm access. Ordinary installation checks shortcuts only.

[Optional Home Assistant notifications](docs/automation.md) can remind parents to review pending decisions. Sharing is off by default.

### Extra time

In Starter profiles, expand a profile to edit the maximum grant, request expiry and wait after a decline. Young Kids starts with a 15-minute maximum, 30-minute expiry and 30-minute wait. Save a child override to enable or disable requests for that child. In kids mode, open the agent and choose Ask for extra time. A parent with both Manage and Unlock permissions can refresh the panel, review the request and approve a shorter duration or decline. Check the request on the phone.

Approval increases the shared allowance on that phone for a fixed window starting when the parent approves. The timer runs even if the phone is offline. Grants do not stack. A repeated sync cannot refresh a received grant. The bonus ends at expiry, a local date change or reboot. A disabled rule cancels the bonus on the next successful sync. App caps, school launch rules and bedtime continue to apply. Parent access follows a separate approval process.


To add a weekday school rule, choose a Home Assistant zone in the profile and grant precise location on the launcher in parent mode. The launcher checks recent location fixes locally at app launch. It does not create a separate location history. With no reliable fix the normal schedule applies. Home Assistant Companion remains separate. The launcher cannot stop an already running app when a boundary is crossed or time expires.

## Emulator validation

Use a fresh emulator without accounts or a SIM. Keep real handsets disconnected. The Android instrumentation tests operate on local app state. The offline test seeds a synthetic approved sender and generates a random recovery PIN internally. Use a separate clean emulator for interactive PIN setup.

1. Install the agent, launcher and agent test APKs. Run OfflineTest and assign the SMS role to the launcher. Check for a successful instrumentation result.
2. Use the emulator SMS simulator to send one message from the approved fixture and one from the second fixture in InboxFixture. Only the first should appear.
3. Run InboxFixture with the instrumentation argument demoStep set to parent. Confirm both texts are visible. Use approve to return to kids mode and approve the second sender. A new text from that sender should appear while the earlier one stays hidden.
4. On a separate Device Owner test run, select the launcher for Home. During a parent session use Prepare test kiosk and open the launcher. Check Android lock task state at expiry and after a reboot. Record any time spent outside the kiosk. Never use the instrumentation APK on an everyday device.

The local hooks are opt-in for each clone. Review [contribution instructions](CONTRIBUTING.md) before the first commit. CI checks public content, panel behavior, policy tests, a temporary Home Assistant installation and restart, Android builds and packaging. It does not publish a release.
