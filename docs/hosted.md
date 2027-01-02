# Family Phone Hosted Console

> **Terminology note:** User-facing UI calls kiosk/Device Owner **Child Lock**, kid launcher/mode **Kid Mode**, policies **Schedules & Apps**, DNS filtering **Web Filter**, and auto-quarantine **Blocked until approved**. Pricing: **One price for your whole family — $2.99/month, unlimited phones** (or **$19.99/year**), with a **14-day free trial**. Internal wire identifiers retain legacy names for compatibility.

The default path for a new family is the hosted console. No Mac, Home Assistant (HA), Workspace account or home network setup is required. Self-hosting on HA remains free. Cloud families can optionally link HA under Integrations. Use one policy model, permission vocabulary, Android contract and family workflow across both editions.

## Service promise

- **One price for your whole family — $2.99/month, unlimited phones** (or **$19.99/year**), with all features, no per-child fees, **no ads**, and **never sold to data brokers**.
- Start a **14-day free trial**. Notify parents before expiry. Cancel anytime and connected phones turn off Child Lock and return to normal on their next sync.
- Remind the payer 14 days and 48 hours before renewal. Include amount, date and a direct link. Turning renewal off keeps the full paid term. Send receipts and support self-service payment updates.
- Show the current refund before confirmation. One confirmation immediately ends cloud service and initiates a refund to the original payment method. No survey, retention flow, support ticket, cooldown, fee or minimum balance. Target under 30 seconds. Show submission and settlement separately.
- Use actual paid UTC period boundaries. Within the first 24 hours of purchase or 72 hours after a renewal, return the full remaining charge. Otherwise multiply paid service cents by unused seconds, divide by period seconds, round up to a cent and deduct prior credits once. Never exceed the outstanding refundable amount. At expiry no unused time remains. Handle duplicate payments automatically.
- Billing never controls Android lockdown, emergency calling, saved restrictions or local parent recovery. Preserve local administration and provide export and a tested self-hosting migration path before taking payments. Deletion must cancel and settle outstanding refunds. Keep financial records separate from family content.
- No ads, sale of family data or AI access through the brand's existing connectors. Keep promotions off children's devices.

## Implementation sequence and release gates

| Track | Deliverable | Required evidence |
| --- | --- | --- |
| H1 · Local preview | Independent browser console, shared profile and contact engine, annual checkout simulation, activity journal, cancellation and export | Two isolated households, concurrent retries, expired trials, exact cents, renewal windows, responsive browser tests |
| H2 · Account service | Real parent authentication, recovery, invitations, roles, payer permission, scoped sessions, storage and backups | Verify isolation across families and revoked parents, secure deletion, restoration and independent security review |
| H3 · Management parity | Shared contacts, approvals, apps, schedules, phone pairing, protection status and optional native location | Two emulators on separate households, pending vs applied revisions, parent recovery and offline tests. Complete Android hardware gates separately |
| H4 · Connectivity | Isolated Cloud Bridge transport and optional HA link with revocable grants | Test with no Mac or HA, then link and unlink HA. Verify wrong-household rejection, offline reconnection, replay handling and no private payload logs |
| H5 · Payment sandbox | Annual price allowlist, authenticated checkout, verified provider events, durable cancellation and refund jobs, reminder delivery, receipts and reconciliation | Test duplicate and reordered events, stale quotes, cancellation racing renewal, failed payments, prior credits, refund retries and processor downtime. Never enable monthly checkout or require manual approval |
| H6 · Exit and launch | Encrypted portable export, import, local management, subscription recovery and self-service deletion | Demonstrate migration both ways without weakening restrictions, cancellation without a connected phone, failed refund recovery and deletion. Verify support load and household costs before launch |

H2 has a local staging implementation. Production gates remain open for H2–H6. Cloud is authoritative for a hosted household. HA is authoritative for a self-hosted household. Never let both write independently. Keep billing out of the phone policy schema. Reuse deployment and subscription infrastructure only through separately scoped service identities and product rules.

## Run the local staging console

From the repository root, run `python3 -m hosted.preview` and open the printed loopback address. Use fictional data only. Create a synthetic parent username and a disposable passphrase of at least 8 characters. Store the recovery code privately. A reset rotates it and ends previous sessions. In Parents, invite a second username with a 24-hour single-use code. Use a separate browser context to join. Viewers can read family and contacts. Parents can also edit both and authorize parent mode. The owner controls billing and access. Sessions last 12 hours. Stopping the process deletes the temporary database.

The preview uses simulated payments and reminder entries. The browser-only preview cannot charge, send email, enroll devices or connect to a real household. The encrypted backup covers staged child settings and approved contacts. It is unsuitable for real data or cloud deployment. The existing HA distribution is unchanged.

Run `python3 -m pytest -q tests/test_hosted.py tests/test_identity.py`. With Playwright and Chromium available run `PYTHONPATH=. python3 tests/hosted_browser.py`. Set CHROME_BIN to a local Chrome executable when needed. Tests advance the clock on the server only.

### H3 staging evidence

Use Edit rules to change a child's texting mode, opening hours, bedtime and app rules. Parent approval of a phone contact can grant individual or family access. Device reports distinguish pending policy from current reported kiosk state. The visible browser checks for changes every five seconds. It defers replacing content while you edit or review a one-time code. Refresh status fetches changes on demand. This is a subset of the HA controls. Native location and complete parity remain open.

The browser-only preview deliberately disables enrollment. The TLS harness enables it with isolated addresses. With two disposable KidsPair AVDs running on 5586 and 5588, install the debug Agent, Launcher and Agent instrumentation packages. Run `PYTHONPATH=. python tests/hosted_android.py` with the test dependencies and adb available. The test starts its own short-lived TLS endpoint, pairs separate households, confirms each challenge and checks the Agent's applied revision. No HA process or real device is required.

### Check texting on a phone

Expand **SMS** and check **Default SIM for texts selected**. If it says **No** and the child can send texts, choose the SIM for texts in Android settings in parent mode. Reopen Messages and wait for the next sync. For **Unknown**, check that both apps are up to date and the Launcher holds the default SMS role. A **Yes** confirms only that Android selected a line. It cannot confirm service or delivery. The check reports no SIM identifier or phone number.

Open **Family** and find the phone. **Agent reported** shows the mode selected at the last current check-in, including Messages schedule overrides. After editing a policy, wait for the phone to download it and report back. Check again after a schedule boundary. A parent session or an older app can leave the mode unconfirmed.

Expand **SMS** to see the default app and each permission. Receive only and Off still need inbox access to retain private messages for parent review. The report contains no message text. It cannot verify carrier delivery, notification privacy or other messaging apps.

### Approve parent mode on a paired staging phone

1. Hold the phone and select **Request parent access** in the Agent. Keep the phone with you.
2. In **Family**, match the child and the last six characters of the phone ID. Select **Review parent access**. If the console has an unsaved form, save it first and select **Refresh status**.
3. Choose a duration within the phone’s policy limit and enter your own account passphrase. Select **Allow parent mode**. Use **Decline parent access** if you did not initiate the request.
4. Tap **Check approval** on that phone within two minutes of requesting. Stay on the approval screen until the check finishes. If the screen locks or another window interrupts it, check again while holding the phone. The timed parent session starts on the phone. Select **Return to kids mode** and confirm the lock before handing it back.

The owner and invited parents can decide. Viewers cannot. Removing a parent invalidates their uncollected approvals. A session already started on an offline phone lasts until local expiry or manual exit. Offline recovery still uses the phone’s own recovery code.

Approved by mistake? Choose **Withdraw approval** before the request deadline. This blocks future checks. The phone may already have received the approval even if the card is still visible. Check the phone, tap **Return to kids mode** if needed and verify that it locked.

### Set parent session timers

Under **Family → Advanced → Parent mode**, set an online maximum and an offline duration for each child. The online maximum caps the time a parent can approve. The offline duration controls access after entering the recovery PIN or password. Both start at 15 minutes on the starter profiles. Clear either field to inherit its profile value again and select **Save parent timers**. Changes apply to all phones for that child on sync.

Reducing the online maximum cancels longer approvals awaiting use. Raising it again does not revive them. Sessions already open keep their original deadline. Use **Return to kids mode** before handing a phone back.

### Check both app update orders

Build the candidate with `assembleDebug assembleDebugAndroidTest`. Use two fresh **ordinary** KidsPair emulators on 5586 and 5588 with no accounts or management roles. Install the earlier, compatible Agent and Launcher debug APKs on each, plus the candidate Agent instrumentation APK. Use one debug signing key for both builds. Leave the candidate APKs in the Gradle output directories.

Run `PYTHONPATH=. KIDS_PHONE_UPGRADE_TEST=1 python tests/hosted_android.py` from the repo root. The test creates disposable households and recovery passwords. During an approved session it replaces the Agent first on 5586 and the Launcher first on 5588, verifies installed APK hashes and checks the pairing and recovery verifier after each replacement. Replacing only the Launcher retains the original session deadline. Replacing the Agent ends parent access immediately on the next check. It exits parent mode and verifies sync and contact policy changes. On the updated pair, the test interrupts an online check with window focus loss and then an activity pause. Both attempts must leave the phone locked. A new foreground check must open the approved session once. Discard both AVDs. This check covers in-place debug replacements with compatible data formats. It leaves version-code migrations, failed installs and managed kiosk continuity for separate tests.

### Reconnect and restart

For automatic reconnect use `PYTHONPATH=. KIDS_PHONE_RECONNECT_TEST=1 python tests/hosted_android.py` on two fresh ordinary KidsPair emulators with no accounts, owners or Agent data. This test uses the actual Agent preferences, toggles airplane mode and observes the production callback. One emulator gets a temporary connection failure before the secondary endpoint recovers. Check both policy receipts and discard the disposable emulators. Run other modes separately.

To exercise process eviction, start two new disposable KidsPair emulators on the same ports with **no apps preinstalled from this project**. From the repository root, run `PYTHONPATH=. KIDS_PHONE_COLD_GRADLE=/path/to/gradle python tests/hosted_android.py` with the project Gradle version and dependencies cached for offline builds. Replace `/path/to/gradle` with the absolute path of the Gradle executable. The harness compiles a temporary debug Agent that trusts the test server certificate on loopback only. It installs that build and its test package on both emulators. Set `KIDS_PHONE_IDLE_TEST=1` alongside the Gradle path to restore the network during forced deep idle and then wake the first emulator. The test waits for a receipt after wake without opening the Agent. Discard both emulators afterward. Never distribute these temporary APKs.

On network loss a paired Agent queues one persistent Android job that waits for connectivity. Android can start the Agent for this job after process eviction. The periodic sync remains available if the process was already gone before network loss. Android can defer either job under power or network restrictions. Keep using the last approved policy until the phone checks in.

For an offline test use `PYTHONPATH=. KIDS_PHONE_OFFLINE_TEST=1 python tests/hosted_android.py` with two disposable ordinary emulators. The harness removes both of its own forwarded routes, changes Everyday Messages twice while disconnected and restores only the second route. It checks cached access, new history after Off, uninterrupted history when read access remains and stable grants on a repeat sync.

To test automatic updates, run `PYTHONPATH=. KIDS_PHONE_FOREGROUND_TEST=1 python tests/hosted_android.py` on two fresh ordinary KidsPair emulators with both current apps and Agent instrumentation installed. Use the default test ports or set `KIDS_PHONE_PAIR_PORTS=5590,5588`. The harness pairs two synthetic families, opens the actual Launcher, verifies repeated waits span multiple refreshes, then removes a contact. Agent instrumentation observes directory and SMS permission changes without calling sync. On the first emulator the service changes the family country during confirmation. On the second it rejects the confirmation on both routes. In each case the dashboard must receive the latest revision without another parent edit or manual sync. Leaving the Launcher must stop new waits after the short foreground window. This test does not send messages or assign an SMS role.

### Check an open inbox during contact removal

Use two fresh ordinary KidsPair emulators with the standard debug apps, Agent instrumentation, no accounts and no device owner. This test temporarily changes the SMS role **on the emulators only**. Use the same ports as the foreground test. Run `PYTHONPATH=. KIDS_PHONE_FOREGROUND_SMS_TEST=1 python tests/hosted_android.py` in a separate run.

The test opens Messages with a synthetic approved text on screen and enters an unsent draft on the second emulator. A parent removes the number while Messages is open. Without calling sync, the test checks for a return to Home, silent delivery of another synthetic message and an empty conversation when reopened. Reapproval must allow fresh delivery without bringing back either earlier text or the draft. The test checks that each original SMS role holder is restored. Discard the emulators after testing, including on failure. No carrier messages are sent.

### Check migration

For a separate migration run use `PYTHONPATH=. KIDS_PHONE_MIGRATION_TEST=1 python tests/hosted_android.py` with both disposable emulators in ordinary mode and the network test disabled. This exports a synthetic HA household, restores it to the local hosted service, pairs one phone per sibling, swaps their Parents memberships and checks contact visibility and receive-only SMS permissions after explicit sync. It then narrows the imported contact to one child, shares the updated details again and removes the contact. Set `KIDS_PHONE_PAIR_PORTS=5590,5588` to use a different dedicated pair when 5586 is occupied.

### Network protection

In **Family**, choose **Network protection** on a child's card. One selection applies to all phones for that child. Starting profiles use Cloudflare Families with no managed VPN. Select a specific [Cloudflare provider](https://developers.cloudflare.com/1.1.1.1/setup/android/) or a DNS over TLS hostname, then optionally enter the package name of a trusted VPN already installed on the phone. Keep keys, passwords and URLs out of these fields. Choosing **Use starting profile** removes both overrides and preserves unrelated settings. Parents can edit this selection. Viewers see phone status without the saved hostname or VPN package.

Save, sync and check each phone separately. An ordinary installation cannot enforce these settings. On a disposable Device Owner phone verify offline recovery first, then open parent mode in the Agent. Review existing network ownership before restoring an older setup. Apply the new one and test connectivity and filtering. A changed policy can pause apps in managed kids mode until the settings match or a parent restores the network. The console only reports a match after a recent current-revision report confirms the local setup, DNS and VPN checks. An Android settings match cannot establish that a VPN tunnel is connected or a domain is filtered.

For the isolated TLS test above, use `KIDS_PHONE_NETWORK_TEST=1` with a disposable KidsPair owner on port 5586 and an ordinary emulator on 5588. Both must be empty and unpaired. Start with automatic DNS and no VPN. The owner test applies the Cloudflare malware-only hostname, verifies the hosted report, changes the requested provider and checks the conflict before restoring automatic DNS. Discard interrupted instances.

### H4 connector experiment

The local connector test exercises aggregate read-only counts (paired devices, recent revision matches and pending contacts) in an isolated Home Assistant instance. A five-minute invitation establishes a grant lasting up to 30 days. Each successful poll replaces the previous proof. If a response is lost, unlink and re-pair. A failed refresh sets the sensor unavailable. Owner recovery, cancellation and manual unlink revoke the grant. The optional integration never gets family names, messages, location or billing data. Run `PYTHONPATH=. python tests/hosted_bridge.py` with the test dependencies. A production relay, durable client storage, configuration flow, delivery recovery and remote deployment remain open.

### H5 test-mode payment adapter

The browser continues to simulate payments. The separate manual sandbox script exercises annual Checkout creation and an independent subscription using a synthetic test clock. Use an isolated Stripe test environment with card payments, subscription cancellation, refunds and test-clock access. Inject the test credential only into the test process. The script creates and attempts to clean up its own test fixtures. Its temporary job database is discarded after the run. Never use it for customer payments.

The cancellation queue preserves the first timestamp across retries. A lost response requires reconciliation with the provider before marking a refund complete. Local tests simulate a payment accepted immediately before a timeout. Provider checkout, portal binding, durable production workers, webhooks, email delivery and end-to-end sandbox settlement still require validation.

### H6 exit rehearsal

In Subscription, enter a unique backup passphrase and download the encrypted archive. A cancelled owner retains export access until deletion. Restore only into an empty active household. The portable format contains child names, profile selections, supported overrides, approved contacts and their family or child scope, custom groups, individual memberships, policies and schedules. An existing schedule or custom group prevents restore even before you add children. Older files may lack the names needed to reconstruct custom groups. The server handles plaintext during export and import. Keep the backup phrase separate. No accounts, payment records, pending contact requests, hardware credentials, messages or device pairings move with the archive.

Use [Import a hosted family backup](../DEPLOYMENT.md#import-a-hosted-family-backup) during initial Home Assistant setup. Run `PYTHONPATH=. python tests/migrate_home.py` with test dependencies to exercise the owner-only endpoint and restart an isolated packaged installation. For the other direction, [download a family backup in HA](../DEPLOYMENT.md#move-from-home-assistant-to-hosted-kids-phone) and restore it into an empty hosted household. Physical recovery and merging remain open.

The owner can delete a trial or inactive staging family after re-entering their passphrase. Active paid plans must complete simulated cancellation first. Deletion drops household records, routes, links, invitations and parent sessions. The separate financial journal is retained. This test does not cover production retention, backups or payment-provider records.

### Networked staging lab

The optional `hosted.cloud` entry point is for synthetic end-to-end testing behind a private origin. Keep the loopback preview off the internet. Allow the console under `/kids-phone/` only from approved lab networks and route the exact Android sync path separately. The service verifies the expected Front Door identity, checks the socket address for console traffic and uses secure, path-scoped cookies. Never expose a direct origin. Billing remains simulated. No production secrets, carrier data or family records belong in the lab.

Pin the Python runtime and source revision, validate every packaged file against the deployment manifest, and install the hashed Linux wheels in `hosted/staging.lock`. Use an isolated managed identity with access to only the staging checkpoint container. A single bounded SQLite checkpoint is saved to Cosmos DB with conditional writes. It is designed for a small disposable test group. A stale write must fail without declaring success. Production needs partitioned storage, robust rate controls, backup and recovery operations, a durable scheduler and independent review.

Run `python3 scripts/staging_android.py NEW_DIRECTORY` from a clean checkout to generate separate Android sources. Build both debug APKs in that directory and verify their signing identities. The staging package IDs, providers and application labels are distinct. These copies omit the Home and messaging intent handlers, admin receiver and selected sensitive permissions. They exercise ordinary-mode pairing, contact approvals and policy delivery. They cannot validate kiosk enforcement, location or SMS filtering. Never install instrumentation on a real phone.

### Automatic enrollment check

Use two clean KidsPair emulators on ports 5586 and 5588 with no accounts or owners. Leave the default SMS app in place. With the [local tooling](../DEPLOYMENT.md#build-a-matched-local-bundle) and isolated Python test environment, run the following in Bash from the repository root.

```bash
set -euo pipefail
project="$(mktemp -d)/stage"
python3 scripts/staging_android.py "$project"
gradle -p "$project" assembleDebug :agent:assembleDebugAndroidTest
bundle="$(python3 scripts/package_preview.py --android "$project" --variant stage)"
python3 scripts/package_preview.py --verify "$bundle" --variant stage
for serial in emulator-5586 emulator-5588; do
  adb -s "$serial" emu avd name | tr -d '\r' | grep -qx KidsPair
  adb -s "$serial" shell getprop ro.kernel.qemu | grep -qx 1
  adb -s "$serial" shell dpm list-owners | grep -qx 'no owners'
  adb -s "$serial" shell dumpsys account | grep -q 'Accounts: 0$'
  adb -s "$serial" install "$bundle"/kids-phone-stage-agent-*.apk
  adb -s "$serial" install "$bundle"/kids-phone-stage-launcher-*.apk
  adb -s "$serial" install "$project"/agent/build/outputs/apk/androidTest/debug/agent-debug-androidTest.apk
done
PYTHONPATH=. KIDS_PHONE_STAGE_ENROLL_BUNDLE="$bundle" python tests/hosted_android.py
```

The harness checks both installed APK hashes and creates two synthetic households in a local TLS service. It passes decoded QR images to the scanner callback and reads the confirmation digits from the Agent screen. The first phone stays on setup. The second closes the Activity before approval and reopens while both test routes are disconnected. After the Agent shows an automatic retry with the previous code hidden, the test restores only the secondary route. Each phone must retain its identity and remain in parent mode until the console reports the saved revision as current. This checks settings delivery. Kiosk enforcement and physical camera operation need separate tests. Use fresh emulators for the SMS upgrade run.

### Process termination during enrollment

Repeat the [automatic enrollment check](#automatic-enrollment-check) on a fresh pair of disposable emulators. Replace the final Python command with the following.

```bash
PYTHONPATH=. KIDS_PHONE_STAGE_PROCESS_TEST=1 KIDS_PHONE_STAGE_ENROLL_BUNDLE="$bundle" python tests/hosted_android.py
```

The instrumentation terminates its own Agent process once on each emulator after reading the synthetic code. The local service confirms the phone while the Agent is absent. The first Agent returns within the original parent session. The second stays stopped for 61 seconds so its one-minute session expires. Its normal unlock handler must accept the original synthetic password before polling resumes. Both phones must report current settings. Discard both emulators after testing. This drill leaves Android running throughout.

### Check SMS access

The Family page checks phone reports while you edit. A report expires after 15 minutes. If the console cannot reach the service, it hides the protection details until the next successful check. If you see **Recovery required**, keep the phone with a parent until recovery is complete and a fresh report arrives.

On the child's phone card, expand **SMS** to see whether Kids Phone is the default messaging app and has permission to read, receive or send. A phone can have sending permission while a receive-only Messages policy still blocks sending. The card shows the last phone report. It cannot confirm carrier delivery. Missing values and reports at least 15 minutes old, from a different policy revision or flagged for rollback show unknown access when refreshed.

### Staging SMS upgrade and rollback

Use **Kids Phone Staging SMS** only for an explicit SMS test. It replaces the ordinary staging launcher under the same package ID. It cannot become Home or Device Owner. The Agent keeps the ordinary staging identity. The build includes Android's SMS role handlers. It has no RCS client or full MMS support. Keep the original default messaging app for normal use. Never combine this option with the managed pilot.

Use the [local tooling](../DEPLOYMENT.md#build-a-matched-local-bundle) and the isolated Python test environment. In Bash, start two fresh ordinary KidsPair emulators on ports 5586 and 5588 without accounts or personal data. Confirm both booted. The commands install instrumentation on emulators only.

```bash
set -euo pipefail
work="$(mktemp -d)"
for variant in stage stage-sms; do
  project="$work/$variant/android"
  flags=()
  if [[ "$variant" == stage-sms ]]; then flags+=(--sms); fi
  python3 scripts/staging_android.py "${flags[@]}" "$project"
  gradle -p "$project" assembleDebug assembleDebugAndroidTest
  bundle="$(python3 scripts/package_preview.py --android "$project" --variant "$variant")"
  python3 scripts/package_preview.py --verify "$bundle" --variant "$variant"
  if [[ "$variant" == stage ]]; then
    export KIDS_PHONE_STAGE_BASE_BUNDLE="$bundle"
  else
    export KIDS_PHONE_STAGE_SMS_BUNDLE="$bundle"
  fi
done
for serial in emulator-5586 emulator-5588; do
  adb -s "$serial" emu avd name | tr -d '\r' | grep -qx KidsPair
  adb -s "$serial" shell dpm list-owners | grep -qx 'no owners'
  adb -s "$serial" shell dumpsys account | grep -q 'Accounts: 0$'
  for module in agent launcher; do
    adb -s "$serial" install "$KIDS_PHONE_STAGE_BASE_BUNDLE"/kids-phone-stage-"$module"-*.apk
    adb -s "$serial" install "$work/stage/android/$module/build/outputs/apk/androidTest/debug/$module-debug-androidTest.apk"
  done
done
PYTHONPATH=. python tests/hosted_android.py
unset KIDS_PHONE_STAGE_BASE_BUNDLE KIDS_PHONE_STAGE_SMS_BUNDLE
```

The test checks both replacement orders against isolated hosted households, compares installed APK hashes and verifies the pairing and recovery verifier across replacement. Require silent retention for an excluded group and only fresh messages after reapproval. Require restoration of the original SMS holder, baseline APKs and a successful sync. This is a same-version variant switch. Discard both emulators even if the run stops early. For physical testing, use the [two-phone procedure](../PHYSICAL_DEVICE_TESTING.md#two-phone-texting-check) and restore the prior messaging default before replacing the SMS launcher with the ordinary build.

### Weekly app breaks

In **Family**, open **Weekly app breaks** on a child's card. Choose **Add break**, edit the weekdays and times, then **Save breaks**. A new row starts with Monday through Friday from 17:00 to 18:00. Nothing changes until you save. Remove every row and save to turn breaks off. Each child can have up to 14 non-overlapping breaks in the phone’s local time.

Breaks narrow the daily routine even if the active policy allows an app. They pause child-facing apps, including required apps, while keeping calls and background services available. Ordinary installation only limits launcher shortcuts. Check each phone for a current support report and verify behavior before handoff. Use **Schedules** to change which policies apply during a period.

### Ask for a schedule exception

Under **Family**, open **Schedule requests** for a child. Young Kids and Older Kids start with this off. Teens start with a 15-minute maximum, 30 minutes to respond and a 30-minute wait after decline. Set a maximum of 1–60 minutes and response and retry windows of 1–1,440 minutes each. Save changes before testing. Confirm both apps report support and the managed Agent has Alarms & reminders access.

1. While exactly one daily pause or weekly break applies, open **Parent access** on the child’s Home screen. Select **Ask for a schedule exception**. No recovery credential is needed to ask.
2. On **Family**, check the child, phone suffix and interval. Enter the number of minutes, select **Approve exception**, and confirm **Allow once**. Use **Decline exception** to start the retry wait. Viewers cannot review requests.
3. Leave the request screen open on the updated Agent, or return to a connected Home screen. Approval starts the timer immediately. The phone needs a sync before the exception takes effect. An offline phone may miss the window.

The exception covers only the original pause on the requesting phone. It cannot open parent mode or override school rules. A policy revision or removal of the approving parent invalidates the server grant. A disconnected phone can continue using a previously received grant until its local deadline. The console shows server approval, which does not confirm use on the phone.

### Family contacts

Children and active parent accounts appear under Contacts → Family. Pending invitations and viewers do not appear. Edit a child from Family or Contacts. Profile changes preserve individual overrides. Parents can change their own display name without changing their sign-in username. The owner can edit all parent contacts.

Phone, email and postal address are optional. Enter a unique international number including the country code. Saving a number approves it for the family under their texting rules. Paired phones receive the name, number and address on sync. Email and contacts without numbers stay in the console. Encrypted backups restore child details with their profiles and parent details as separate contacts without granting account access.

Only the owner can confirm Delete child. This removes the profile, its linked number, private contacts, requests and pairing routes. Other children and independently saved family contacts remain. Disconnected phones retain local data and their last policy. Deletion does not remotely erase a phone.

### Shared schedules and policy libraries

Use Schedules to create School or Sleep. Priority numbers must be unique. Select Family → Assign policies, choose Everyday defaults, then enable each period that applies to the child. One matching period wins on the phone's local clock. Its empty selections inherit Everyday. Original app rules, bedtime and school restrictions still apply where indicated. Advanced → Edit rules retains the existing setup. A browser preview uses the browser clock and does not prove enforcement. Use the last phone report to compare.

Contacts → Contact policies and groups controls audiences. Create a group with New group, then choose it when reviewing a request or use Edit groups under the child's name. Group names are shared. Approving for the family shares the contact with siblings, but only the requesting child gets the selected memberships. A contact in any allowed group qualifies. Messages controls send and receive behavior. An existing legacy Off rule can still withhold the phone's approval grants. Review the original rule before enabling texting. Older agents cannot apply scheduled overrides. Keep the device supervised until both apps have been updated and verified.

Apps supports title and package search, a starter catalog, private links in policy editors, and public Google Play submissions. Public lookup checks the US English listing's title and canonical package. This checks listing identity only. It does not verify APK signatures, suitability or availability in other countries. Only the public title and package enter the shared table. The cloud lab limits submissions to six per source per minute. The page format is an external dependency and lookup can fail. Keep unverified entries private. The lab uses a bounded index and reports up to 40 assigned packages per check-in.

On a managed phone, a temporary Required list can pause inherited apps. Their previous approval resumes automatically afterward. During a pause or while waiting for approval, eligible prepared apps stay installed and the Agent asks Android to suspend them. A background assignment keeps the app hidden without this suspension. Check the phone before relying on playback or notification behavior. Removing a locally prepared app from every list suspends eligible installed apps in kids mode. Parent mode restores access. Re-adding a removed app requires preparing it again on the phone. Android system apps and protected roles are excluded from suspension.

Open **Family → Last phone report** to check what the phone observed. A required app can report whether Android blocks uninstall. For a required background app, the Agent also reads the user-control restriction governing force stop. An app outside the active list can report Android suspension separately from its schedule. A missing observation gives no assurance that a restriction took effect. Open parent mode to review the app and the managed kiosk setup before handing back the phone. The console drops reports after 15 minutes or a policy change. An unrelated check-in does not extend this window.

The phone can request optional installations and a parent can open the Play listing in parent mode. An installed report means the package was present and enabled. Ordinary mode cannot restrict Android outside Kids Phone. On fully managed devices, kiosk setup still requires local parent preparation. Check launcher access, protected packages, permission state, and recovery before handoff. A hidden background app is not guaranteed to be running. No blanket location grants are applied. The Agent checks location permission flags only for installed apps in the active background list. Parent reports can show denied, foreground-only or granted access. Granted access does not prove a location fix or continuous operation. No coordinates are sent in these reports. Add apps uses public titles for assigned packages and falls back to the package name. Last policy sync on the phone records the time of a successful policy refresh.

The phone filters calendars by unique display name and ignores ambiguous names. A parent can grant calendar writing to add one-hour events on calendars with write permission. When reminders are enabled, the launcher displays the time of the next public or default-visibility timed event within 15 minutes. It skips private, canceled, all-day and declined events. No titles or system notifications are shown in reminders. Kids can rename and reschedule upcoming single timed events within the next 30 days on writable calendars. The editor preserves duration, checks the original record again on save, and skips private, recurring, canceled and guest events. The ten settings choices are stored. The launcher implements brightness, media volume, theme, wallpaper and a flashlight timer. Screen timeout requires Device Owner. To enable one-time alarms, grant the launcher Alarms & reminders in Android special app access. A six-second chime requires an active alarm policy at delivery and uses the system alarm volume. Test on the actual device before relying on it. Built-in ringtone selection requires Modify system settings for the launcher, a broad Android permission that parents can leave off. Kids cannot open Settings from these controls. The launcher detects Bluetooth audio outputs. Managed devices can request Bluetooth activation with Nearby devices access for the Agent. This enables the radio for all paired devices. Android handles reconnection. Parents must pair accessories first. On a managed phone with Wi-Fi already on and precise location access for the Agent, children can choose saved personal WPA-PSK or SAE networks. Android may return no saved networks if Location is off or if the Agent has only foreground location access. The launcher shows a parent setup hint in this case. Hidden and open networks are omitted. Connection requests do not confirm connectivity. Use synthetic data only.

## Managed emulator pilot

Use `python3 scripts/staging_android.py --managed NEW_DIRECTORY` to generate a third package pair for disposable Device Owner rehearsals. Build the generated project with the same debug tasks as ordinary staging. The packages are `org.kidsphone.pilot.agent` and `org.kidsphone.pilot.launcher`. They have separate storage, signatures must match each other, and no pairing or recovery credentials are transferred from another installation.

The pilot retains the admin receiver, Home activity, package installation and location permission declarations. Android permission grants and management roles still require separate setup. The pilot omits SMS handlers and SMS permissions. Running the generator without the flag keeps the ordinary staging build unchanged.

On an empty disposable KidsPair emulator, verify the AVD name, empty accounts and absence of an owner. Follow the emulator steps in the validation guide using the pilot namespace for packages, receivers and test classes. Verify the installed receiver and Home candidate before doing the kiosk recovery tests. Never use a physical phone as the target for these test commands. Use a synthetic household and a newly issued pairing code for hosted testing.
