# Security and privacy

Incoming SMS uses the receiving subscription from [Android’s delivery intent](https://developer.android.com/reference/android/provider/Telephony.Sms.Intents#SMS_DELIVER_ACTION). Local digits need a known family country that agrees with the SIM and network on that subscription. Missing, contradictory or invalid subscription identifiers withhold local grants. The default SIM never supplies a fallback. Explicit international addresses must round-trip exactly. The child inbox still checks the stored fingerprint, current approval and directional policy. SMS sender addresses cannot authenticate a person. Do not use an approved sender as evidence of parent identity.

The Agent, Home and recovery activity use secure windows and [Android overlay suppression](https://developer.android.com/privacy-and-security/risks/tapjacking) before drawing their controls. This limits third-party floating windows over these activities. Review trusted keyboards, accessibility services, system UI and other allowed apps separately. The test-only window marker has a separate package and must stay on disposable emulators.

This is experimental software. Use disposable emulators and synthetic households. Keep all test services isolated. Never expose the development endpoint to the internet or depend on this build for child safety, emergency access or data retention.

## Temporary texting overrides

The Agent saves the server expiry, rule index, boot identity and elapsed-time bounds with the policy. It counts request transit and whole-second rounding in those bounds. Repeated replies for the same override cannot move the deadline later during a boot. When the phone cannot establish which rule applies, it intersects their send and receive audiences separately. A successful sync can establish fresh timing after a restart. An already expired override confirmed by the service stays expired.

The schedule itself still follows the device's local date and zone. Verify automatic time before handoff. The kiosk requests Android's date and time restriction. An ordinary installation cannot prevent a user from editing the clock.

## Hosted family backup import

Use a trusted HTTPS connection. Home Assistant receives the file and passphrase for review and again for confirmation. Keep request bodies out of proxy and debug logs. Only the active owner of a newly claimed, unchanged household can import. The integration validates the decrypted settings in memory and checks eligibility again inside the storage transaction. The imported household has fresh contact approval periods and no phone registrations. Imported hosted memberships cannot automatically convey the built-in parent role. Review contact access before pairing.

For exports, the integration checks active owner identity, recovery status and policy revision before and after preparing the file. Export uses a field allowlist. Never attach a family file to logs or issues. An export cannot restore HA itself or transfer trust in a parent account.

## Configuration restore tests

The local Core archive test uses a disposable configuration, synthetic authentication and no production secrets. It extracts into an empty private directory. Core temporarily writes the generated test password into its restore instruction inside the private disposable directory. Treat these files as sensitive even for an encrypted archive. Never publish a backup as a build artifact. Check the stored owner, integration entry and household together and [mark a restored household](DEPLOYMENT.md) before reconnecting any devices. A successful archive extraction alone does not establish that previous permissions are safe to use.

## Temporary installation files

The agent writes approved APKs to its private cache. Single-package staging has one active file per process. Cleanup skips that file and removes abandoned copies matching the agent’s numeric temporary filename pattern when the agent resumes or stages another APK. Paired updates use two separate fixed cache filenames. Cache cleanup never grants installation authority. Both paths check available space before the live approval claim. A space check cannot reserve disk blocks or guarantee that a later write will succeed.

## Repairing an unreadable phone credential

The active Home Assistant owner with full rights chooses one registration. The Android agent checks the current parent session, saved policy and unreadable credential before staging a replacement under a new Keystore alias. The QR carries a registration identifier and a single-use ticket. It cannot designate a server. The phone uses the enrolled HTTPS paths with redirects disabled.

Treat the QR and confirmation code as sensitive. The server stores hashes and binds each challenge to the issuing owner, device and policy revision for three minutes. Three wrong codes cancel it. Confirm only a code read directly from the intended phone. This is a possession check. Anyone who obtains the QR could submit a different candidate and try to mislead the owner. There is no hardware attestation.

Confirmation invalidates the old proof and clears that registration’s outstanding requests, installation approvals and associated reward rule. A separate authenticated probe allows retry after a dropped response. The agent considers both staged slots even when the primary is missing. A rescan reuses a readable candidate before creating another one. The agent writes the replacement before clearing either staged slot in a separate commit. A failed primary write stops that sync. If the failed write is visible in memory, a matching staged copy still requires a successful server probe before ordinary policy or request traffic resumes. A write failure can leave in-memory state different from disk, so verify recovery in a new process. A successful probe never authorizes policy delivery during backup review. Repair preserves existing local data and cannot recall information previously delivered. Revoke a missing or compromised phone instead.

## Incoming calls

The standard and managed pilot Agents declare `READ_PHONE_STATE`. The non-exported receiver checks for a ringing broadcast, Device Owner, enabled kiosk, no parent session and Phone access. It checks again after a short delay and requests [Android’s call screen](https://developer.android.com/reference/android/telecom/TelecomManager#showInCallScreen(boolean)) only while still ringing. It does not collect caller IDs, read history, place calls or answer on the child's behalf. Only permission status is added to the phone report. The Launcher and ordinary staging variants omit this permission. Check vendor dialer features, call logs, messaging links, call waiting and the lock screen separately before handoff.

## Zone and Companion permissions

To view or assign a zone, grant both Kids Phone location permission and native Home Assistant read access to that entity. A restricted profile or child shows a notice. Hidden zone identifiers cannot be copied, cleared through a redacted form or recovered through preview. An override can restrict edits to its shared profile. An authorized parent can clear a deleted zone or select a replacement.

Pairing checks zone access when the QR is issued, when the phone requests or renews confirmation and when an adult confirms. Both the issuer and the confirming adult must still have access. A confirmed phone receives the configured boundary independently of the enrolling adult. To stop future delivery, remove the assignment or revoke the phone. Offline phones can retain a previously delivered boundary.

Companion links require device and location permissions plus read access to the current and replacement trackers. Sensor freshness is limited to readable entities from the same Companion device. These checks govern Kids Phone. They do not change access through other Home Assistant dashboards or services.

## Local PIN handling

Four-digit PINs are easy to guess. Prefer a longer unique password. Local delays slow attempts through the app. They cannot protect a short PIN if someone copies the verifier. A credential change requires the current PIN or password and leaves the phone locked. The separate eight-digit enrollment code expires with the QR and allows three failed attempts.

The agent clears PIN fields on pause, loss of window focus and parent session transitions. An interrupted setup or verification cannot finish on another screen. Verification runs off the UI thread. Its result is single use, expires after 30 seconds and is checked against the original boot, session and local verifier before a grant. The agent charges attempts before verification and uses elapsed time for the [retry interval](DEPLOYMENT.md#unlock-offline). A successful offline grant and the retry reset share a preference write. A reported write failure triggers a best-effort local return to kids mode. Storage damage and compromised keyboards remain risks. Use a trusted keyboard and keep PINs out of support reports.

## Music and third-party content

App rules govern package access. They do not inspect tracks, control a streaming account, stop background audio at a foreground limit or verify the publisher's content settings. The former `explicitFilter` preference had no Android enforcement. The dashboard no longer offers or displays it as protection. For a previously enrolled phone the server preserves the existing policy payload until a revision-changing settings edit so the agent can check its cache. New writes of that preference are rejected. A marked backup restore drops it before resuming.

## Open dashboard sessions

Every management command checks the current Home Assistant account. An open dashboard checks its access again after two seconds with contact updates enabled or five seconds otherwise. Each check has a five-second response deadline. The access comparison covers ownership, the signed-in user's permissions and visible location entities. The dashboard can also request a separate comparison of the current policy revision and agent reports. It covers confirmed registrations, check-in times, report freshness, rollback flags and reported settings. App observations contribute only for users with both management and profile permissions. If the comparison changes, the panel can receive updated observations for confirmed phones. The integration applies the same permission filters as a dashboard read. Shared policy app reports also require contact and device permissions. Neither comparison authorizes a command. Phone observations omit sensor readings, coordinates, grants and enrollment credentials. Ordinary dashboard reads time out after ten seconds.

The panel clears household details as soon as the browser reports the page hidden. It also clears its contents after lost or changed access, an offline event, a failed check or a timeout. Adding or removing visible location entities can also trigger a refresh prompt. Unsaved edits are discarded. Select **Refresh status** to reload with the current permissions. A late response cannot restore a previous view after disconnection or account change.

Browser suspension, background timer throttling and blocking dialogs can delay checks. If the browser missed the hidden event, a visible tab also clears an access check older than ten seconds on return. Report changes alone display a refresh notice and preserve edits. Treat all displayed observations as snapshots. Server checks cannot recall previously delivered information, screenshots or cached copies. Lock the parent device before leaving it unattended.

## Automation authority

## Restored household safety

Use the [marked restore procedure](DEPLOYMENT.md#restore-a-household-while-phones-retain-newer-policies) before starting the isolated server. The backup hook creates a reserved empty `kids_phone_backup_hold` in the configuration directory. Cleanup checks file identity and leaves manual markers alone. If interrupted, the source may itself enter recovery on restart and lose previous grants. Startup consumes the reserved marker only after verifying the saved quarantine. A missing manual marker never overrides an automatic hold. Operators must provide `kids_phone_restore` for unmarked or unverified archives. The system cannot automatically detect every backup restore. Startup imports only settings and registration hashes into a private hold and verifies the stored result before exposing the integration. The Home Assistant owner must review the backup. Existing Home Assistant accounts and login sessions are outside this process. Validate those separately before trusting the owner session.

The backup cannot reveal revocations made after it was taken. No restored phone gets a policy, unlock or automation grant until individually confirmed. Treat every held phone as untrusted. The owner must check the child and device in person, discard retired registrations and leave unknown ones on hold. A valid existing device proof plus a fresh code links the owner action to the phone. A compromised phone, copied credential or compromised owner session is outside this assurance. Earlier message approval periods are retired. Restrictions, existing offline timers and previously delivered data on disconnected phones cannot be withdrawn remotely.

An authenticated report ahead of the server blocks that phone even if the server later catches up. Equal or newer server revisions do not prove backup freshness. Never rely on this check in place of the startup marker.

## Automation authority

A [profile switch](docs/automation.md#switch-profiles-on-low-battery) uses a parent-selected child, target and revision. The service accepts only the rule ID. A single-use trigger can apply unchanged settings or tighter shared hours and limits. Other changes go to a 15-minute review, including changes that can invalidate a sibling's pause. All seven Kids Phone permissions and native zone access are required. Approval is bound to the affected requests, installation decisions, pauses, rewards and other switches. A changed decision or a review from before this update requires a fresh review within the original deadline. Missing zone access for an affected child hides counts and prevents approval. The service cannot approve its own review. The trigger delegates authority to automation editors, so disable it if those editors are untrusted. On backup restoration disable triggers first, cancel restored switches and check each phone before rearming.

A [reward](docs/automation.md#grant-one-screen-time-reward) delegates one narrowly scoped increase in access. Treat automation editors, traces and triggers as trusted. Keep rewards disabled if anyone else can fire unattended actions. A rule ID can trigger only its preapproved action, and a different identifier tracks phone receipt. Restoring a household backup may restore spent approvals. Keep automation triggers disabled during recovery, retire restored rules and inspect each phone before resuming use. An offline phone cannot observe cancellation until it syncs.

The [app pause service](docs/automation.md#pause-optional-apps-at-bedtime) accepts a saved rule ID. The ID is a routing value visible to the Home Assistant operator. An unattended call without a user identity can start that authorized pause. Anyone able to trigger such an automation could start it. Only enable this when the household trusts those triggers. Calls with a user identity require current management, profile, device and applicable zone permissions. Changes and early stops require the parent dashboard. Confirmed pauses are limited to one start per child in 24 hours, with a 60-minute maximum. Home Assistant checks the issuer on activation and delivery. Disable the rule to withdraw the delegation permanently.

A device reports its local pause on a subsequent sync. A report cannot prove that the operating system prevented every launch. Keep the clock accurate on the server and phone. Elapsed time governs the current boot. After a restart, the agent uses the saved wall-clock deadline bounded by the remaining duration it recorded. Clock adjustments around a reboot can affect expiry. Pauses depend on successful delivery and are unsuitable as the sole restriction for an unsafe app. Use the permanent app policy for that purpose.

## Guardian access changes

Home Assistant checks the approving account and Kids Phone permissions again before sending an unlock or extra-time approval. Approvals saved by older versions without a reviewer expire on reconciliation. Ask again with a fresh request. Removing rights cancels affected approvals even if restored later. An account disabled at delivery cannot authorize a new session. To withdraw access permanently, remove the guardian’s Kids Phone permissions before disabling the account.

An existing parent session or locally cached allowance can outlast a server-side change. Keep the phone with an adult until the session ends. Offline phones cannot observe a remote revocation.

## App installation trust

Temporary parent access and pending unlock requests are bound to the current Agent package path and last update time. An absent or mismatched installation record fails closed, including sessions from earlier builds. The replacement receiver also closes the session and requests a return to locked Home on a managed device. A Launcher-only replacement cannot extend the original deadline. Pairing and the recovery verifier persist. Parents must request access again after updating the Agent.

For Android installer prompts, the Agent schedules an in-process check and an alarm at the earlier of the install approval deadline and the parent deadline. On delivery it rechecks the current journal and attempts to abandon an expired installation. Android may delay alarms, especially while idle or without exact alarm access. A stale installer button can remain visible. Keep the phone with a parent and cancel leftover prompts. The [ordinary emulator check](docs/platform-updates.md#leave-consent-open-through-expiry-and-reboot) covers pending consent on Android 16. It does not establish an exact cutoff across vendors or reversal after Android applies a package.

On Agent process startup, recovery rechecks the installer journal without requiring a parent to open the Agent. An uncommitted paired install left by an earlier process triggers cleanup and a request to end the initiating session. The session start and boot must still match. A committed install in a valid approval window remains with Android. See the [interrupted update test](docs/platform-updates.md#interrupt-an-approved-update-before-android-commit).

The [paired update workflow](docs/platform-updates.md) requires a common installed signer and a version code higher than both installed packages. Protect the build system separately. The descriptor is unsigned metadata and phone version reports are self-reported. A compromised signing identity or management agent is outside these checks.

The self-hosted management agent requests Android package visibility to distinguish existing packages, including non-launchable packages, from new installations during publisher checks. This grants broad visibility. The agent looks up individual package names and reports up to 40 configured app states per phone. It does not upload a full installed-app inventory. The install permission allows the agent to submit files to Android. Review both permissions before deployment or distribution.

A designated administrator approves the exact file, publisher certificate, version and target phone. Any adult holding a valid local parent session can then submit that approved file. Keep physical control of an unlocked device and any Android confirmation screen. Approval is consumed on the server before Android commits, even if the response is lost. Android remains responsible for final package signature verification. A matching signer does not guarantee safe behavior. Do not trust an APK solely because it is hosted on a familiar site.

The ordinary paired installer only presents a child confirmation when Android identifies the session as part of the agent's pending pair. Final success requires the parent result or reconciliation against both installed versions and signers. An ordinary installation cannot prevent other installers from changing apps. Keep the phone with a parent through every system prompt.

## Local school checks

A configured school rule can use precise background location on a Device Owner phone. The agent consults Android's existing last-known fixes. It stores the selected zone boundary with local policy, without recording the child's fixes or sending coordinates in status reports. Home Assistant receives an agent permission flag for configured owner phones. The dashboard exposes it to users with location access only for recent reports on the current revision. Companion's own reporting and history remain separate. A school pause can lift if the fix becomes unavailable or ambiguous. Put any limits that must apply regardless of location in the regular weekly schedule.

## Reporting

Use private vulnerability reporting once enabled for this project. Until a private channel is available, withhold exploit details and personal information. A public issue can ask for a private channel without identifying the affected household. Do not upload recordings, device exports, HTTP traces, screenshots, databases, real phone numbers, QR codes, credentials or message bodies.

## Trust boundaries

A guardian with only the unlock permission can review and decide parent access requests, see child names, assigned profile names and phone status, and see pending request information. This permission is sensitive. An approved session can expose the phone's parent environment. Remove permissions in **Parent permissions** and verify that new requests can no longer be approved. The dashboard clears its view on an access denial. Idle tabs can retain already displayed information until they contact Home Assistant. Withdrawing a permission does not recall an already issued session or erase copies of information a user previously saw.

* A disconnected request can still commit. Kids Phone waits for the outstanding write and checks a fresh copy of household storage before the next decision, phone sync or dashboard heartbeat. If the file matches neither the prior state nor the pending save, the running integration refuses access. This check is local to that process. It cannot detect arbitrary storage replacement across restarts.
* The Home Assistant operator controls household storage. Only the active Home Assistant owner can claim initial access. The owner receives full parent access on opening an existing household. Other administrators need designated permissions. Owner-bound grants expire on loss of ownership. Review existing explicit grants after upgrading. Restore holds and orphaned household cleanup still require owner review. Treat management, profile editing and pairing rights as highly privileged. Give helpers the minimum permissions. Restrict access to backups, reverse proxies and request logging.
* While the Agent is waiting for its first settings, manual and automatic setup checks verify the active local parent session and pending phone ID under the transport lock. Restarting the Agent on the same boot can preserve the remaining parent session. Keep the phone with an adult until that session ends. Closing the app alone does not lock it.
* Pairing uses short-lived QR tickets and a separate device credential protected with Android Keystore. A device confirms its identity using a bearer credential over HTTPS. A compromised endpoint or intercepted credential can impersonate a device. Pending confirmation replacement requires the existing device proof. The agent gates this action on a local parent session. Home Assistant checks the issuing account, original expiry and remaining attempts, and requires a separate authorized confirmation. Device revocation prevents future sync. It cannot erase an offline copy.
* The launcher reads Android phone rows and calendar instances locally. It requests no write permission for either provider. It hides contact names sourced from email and suppresses labels with an at sign or mailto prefix. Private and confidential events still reveal their time. Ordinary free text may contain sensitive information. This filter cannot secure other apps or identify every form of private text. An open list clears and reloads when Android reports a change. The periodic refresh remains necessary when a provider delays or omits notifications.
* The launcher reads policy through a signature-protected provider. Both packages need a common signing identity. Local debug identities are unsuitable for distribution. The phone retains policy, contacts and texts locally. Other SMS-capable apps, backups, notification mirrors, alternative dialers and connected devices require separate review.
* Device Owner reports describe Android policy readbacks at sync time. Verify visible behavior separately, including any lock screen without a secure credential. Generic intent checks cannot classify every OEM app, embedded browser or sharing path. Review the default dialer and each allowed package. The dialer remains essential even if it handles additional intents.
* Changing a texting mode requires profile and contact permissions. The server sends no approved numbers for Off or for Receive only without a positive capability report. The agent also withholds receive-only approval periods from a launcher missing the capability flag. These checks depend on trusted packages and the latest successful sync. A capability report cannot establish that a device is enforcing a rule. An offline phone can still use its old grants. After an Off interval, fresh approval periods exclude earlier rows on resync, even if the phone missed that interval.
* At sync the agent checks the launcher signature and provider identity. The launcher checks the caller permission and package before reading its own SMS role and read, receive and send grants. Only four booleans cross this interface. The agent checks each grant with Android before and after the launcher call. A positive permission report requires all three observations to agree. A transition can temporarily show a missing permission until the next sync. An unavailable provider or timed-out read leaves the fields unknown on the next successful report. The dashboard restricts permission details to users with contact access. Older agents may report only the default SMS package comparison. No check here establishes actual delivery or retention.
* The optional staging SMS launcher shares the ordinary staging package identity and private data. Treat installation, changing the default messaging app and sending any carrier traffic as separate approvals. Restore the previous default before switching back. An APK switch does not erase messages from Android storage.
* The launcher requires the SMS role and read permission. On API 36 the default SMS package lookup returned no name while Android still reported the launcher as the role holder. A conflicting package name blocks access. The sender also checks send permission. If the role changes, other messaging apps might display new texts. Verify the role and notification surfaces before returning the phone to a child.
* Time limits and location rules require independent testing on each supported OS. A parent session expiring in memory does not demonstrate that an arbitrary foreground app has been closed. Network and app control settings in the panel are proposed configuration until verified on the device.

## Publication controls

The local hooks scan staged blobs and outgoing Git history. They reject several credential patterns, common local paths, personal identifiers, binary files, unexpected file modes and non-noreply commit addresses. They cannot detect every private detail, catch data already shared or prevent a deliberate bypass. Review names, addresses, commit messages, diffs, screenshots and newly added dependencies manually before sharing.

Keep production credentials outside the repository. Never include signing material, recovery PINs, private fixtures or household configuration in builds, logs, tests or pull requests. Use separate signing infrastructure with human approval. Keep host-side secret scanning and push protection enabled. Before a stable release verify private reporting, protected branches, required checks and review of workflow changes. Do not automatically publish artifacts or execute untrusted contributions with credentials.

## Child installation requests

Only explicitly listed packages are offered. The agent checks Android package visibility and protected roles. Missing means the agent could not see the package. Verify the actual device before approving. The server requires a recent matching report, the exact phone, package and revision and all five reviewer permissions. A decision grants neither parent mode nor launch access. A local file additionally requires a matching request ID and an independent, one-use APK approval. The server rechecks both issuers at claim. The existing parent-directed Hide flow stays independent.

An offline device cannot learn of remote revocation until its next sync. Keep the phone with an adult through every store or Android prompt. The agent checks its session before opening those screens. Expiry of an already-open confirmation screen has not been verified. Never rely on cancelling a request to stop an installer after submission.

## Hosted parent mode

Only the signed-in owner or an invited parent may review phone unlocks. Approval also checks that account’s passphrase and shares the failed sign-in limit. The server checks the active plan, household revision, confirmed device, child, two-minute request window and maximum duration on each decision. The Agent requires a matching local request on the same boot. Sending the request cannot start a session. The parent must choose **Check approval** and keep the Agent visible, focused and unlocked through completion. An interruption discards the result and another tap checks with the server again. The Agent checks the approved duration against its current policy. Lowering the online limit invalidates longer uncollected approvals on the server. Keep the phone in hand. An approved session permits access to private messages and settings. Removing a parent cannot end an already started session on an offline phone.

## Temporary apps

The Agent discards pending and granted app, contact and schedule records when it observes a different local date, zone, boot or an elapsed deadline. Schedule records also bind the offset and active pause. Delayed replies can update only the same stored record. A transition that Android never delivers and the Agent never observes can go undetected. Elapsed deadlines still apply.

The parent must explicitly choose Ask for a package. The owner stores its prepared Ask packages separately so a later switch to Allow cannot silently confer permanent kiosk access. Grants bind the phone, request, package, policy revision, local day and boot. The agent and launcher evaluate existing restrictions on each use. A local expiry timer requests withdrawal from lock task. Android can delay delivery and ordinary installation cannot force an open activity to close. Recheck package provenance and permissions after every app change. Approval covers a package name, without independently authenticating a particular installed build.

## Parent app access

Workspace shortcuts require the same active session at selection and launch. The agent targets an explicit enabled activity in a known preinstalled or updated system package. It passes no account, message or record. Normal editors use their own privileges and may retain drafts, notifications and recent task previews. The launcher and agent reserve supported native contact and calendar editors from child shortcuts. This does not cover every vendor editor or paths through the dialer. Test these separately. A timer cannot enforce confinement on an ordinary installation.

## Loss of alarm access

Keep **Alarms & reminders** enabled for the Agent. A managed kiosk closes pending and granted app and schedule requests when it detects permission loss. The Agent refuses new requests until permission returns. This does not affect contact approvals or ordinary installs.

**Delivery during sleep.** Revoking permission can stop the Agent before it can withdraw a package from Android lock task. For managed temporary app approvals and schedule exceptions, the Agent requests its inexact backup earlier to allow for batching. With at least ten seconds left, it requests that check about four sevenths of the way through the remaining interval. An early check reevaluates permission and the saved deadline. It cannot extend access or end a valid grant just because the check ran. The exact alarm still targets expiry. [Android idle limits](https://developer.android.com/training/monitoring-device-state/doze-standby) and vendor power settings can delay either alarm. The dashboard can only show the latest reported permission. After changing access, wake the phone, restore permission in parent mode, sync, return to kids mode and confirm the temporary app is unavailable before handoff.

[Android can stop the app and cancel its exact alarms](https://developer.android.com/develop/background-work/services/alarms) when this permission is revoked. A managed phone can remain in Settings after a parent session expires. End parent mode manually and verify locked Home before handing the phone back.

On managed phones with prepared apps, the Agent requests a wake-up for bedtime, weekly break starts and configured school window starts. It uses the earlier of these checks and the next shared period change. The check reevaluates the current policy. The Agent also requests package suspension for eligible prepared foreground apps outside the kiosk allowlist. Protected roles and hidden background assignments are exempt. Verify media playback separately. Neither the allowlist nor a suspension report confirms that playback stopped.

The Agent schedules a separate inexact fallback. For parent sessions, shared periods and temporary app and schedule grants it also requests a non-waking check before expiry to rebuild local timers after process loss. A sleeping phone can miss this check. Android can delay fallback delivery, particularly under power restrictions. Recheck exact access and actual lock state after changing permissions.

## Repeat timeout delivery

The elapsed timer, backup alarm and a delayed boot broadcast can all request a return to kids mode. After a successful return, the agent records the session start on the phone. A repeat callback for that start in the same boot rechecks policy and lock state. It can leave the current locked task in front when the guard baseline is present and the previous enforcement checks reported no kiosk or guard error. An unlocked phone still enters the recovery path. A new session clears the marker. The marker never grants parent access.

## Local parent time

Only the agent records parent intervals. It saves the session start and duration with the boot identifier and a clock reference. At a session change it closes the prior interval at the earlier of return or timeout. The launcher receives the applicable intervals through the signature-protected policy provider. These timestamps stay on the phone and contain no app identifiers. No remote policy field can supply a time exclusion.

Each calculation uses at most 256 recent intervals ending within the last 48 hours. Older stored intervals are pruned at the next session change. A higher boot count invalidates parent access. The agent carries forward closed intervals only when they precede the new boot. It counts the final timed interval as closed only if the managed return recorded its expiry on the original boot with a stable clock. An interrupted session never carries its unused duration forward. A missing or decreasing boot count, conflicting timestamps or a same-boot clock discrepancy over two seconds can invalidate exclusions. This can charge parent time to the child. Missing Android usage events and manual clock changes can still affect totals.

The agent and launcher each keep one local day of aggregate usage in private preferences. Each row contains a package name, boot count and two millisecond totals for prior boots and the whole day. The launcher also reads the agent’s totals through the signature-protected provider. No event log or checkpoint is sent to Home Assistant. The next successful calculation on a new day replaces the old snapshot. A day is identified by the instant of local midnight, so changing time zones can reset the snapshot.

Android can lose recent foreground events on restart. The calculation takes the largest of the last observation, the full reported history and the previous boots’ total plus current-boot use. This preserves measured use without adding overlapping histories. It cannot recover time since the last observation when Android also loses those events. Allow for delayed checks, missing permissions and device clock changes when evaluating limits.

## Inbox sessions

The agent supplies the elapsed start and deadline for an active parent session through the signature-protected policy provider. The launcher checks both along with role, revision, texting mode and approval periods when reading or submitting a draft. Closing the view invalidates pending display results and draft callbacks. Parent timeout also requests a refresh at the deadline. Android can delay UI updates, particularly with a suspended process. Verify the visible screen before handing over the phone. These checks do not clear system clipboard history, keyboard suggestions, backups or external notification mirrors. Use both matching packages because earlier agents omit the session timestamps.

## Temporary SMS contacts

The agent accepts a manually entered international number. It does not query the inbox or suggest recipients. The number travels to Home Assistant and can remain in private storage and backups. Protect those backups. Request events contain only the kind. Viewing and deciding a contact request requires manage, profiles, unlock and contacts permissions. Home Assistant rechecks the issuer before grant delivery.

The phone matches the local request ID, exact number, revision, boot and local day. Repeated sync cannot extend a running monotonic deadline. Each temporary grant uses a fresh SMS history identifier outside the range of permanent server approvals. The launcher checks permissions again before submission and drops the open conversation when periods change. The displayed inbox refreshes asynchronously. Carrier identity, delayed delivery and other apps' notifications still require device testing.

## Schedule exceptions

The integration requires Manage, Profiles and Unlock together for schedule decisions. It checks the issuing account again on delivery. A confirmed phone reports support and the policy revision. The phone checks the current interval locally. The server cannot attest to the phone's clock or physical location. Request digests remain in the enrollment record until revocation to reject reused IDs.

The agent accepts a grant only for its own pending request, scope and revision. It limits elapsed time to the current local interval and never extends it on repeated delivery. A successful sync without the active grant withdraws it. Offline devices cannot learn about permission changes until they reconnect. Enforcement while another app runs depends on Device Owner, usage access and Android timer delivery. Treat this as a preview until tested on the intended device.

On an Android 16 emulator, termination of the agent during a grant delayed withdrawal beyond the approved time. The agent rebuilds timers at process startup. When the process stays down, an inexact alarm can still arrive late. Do not rely on second-accurate cutoff or continuous confinement on the strength of these preview checks.

## Launcher process failure

An earlier Android 16 test exposed a previous Settings task after the locked Home process died. A device-admin exit callback alone still left a visible gap. The paired preview now uses a separate, signature-protected locked activity underneath Home. Its release path checks the current parent session, even when Android recreates it from an old intent. The agent records unexpected lock-task exits until kiosk release. A process-kill test samples foreground tasks and lock state. Passing samples cannot exclude shorter gaps or cover whole-package termination. Treat any recurrence as a stop condition for handoff.
