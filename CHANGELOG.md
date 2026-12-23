# Changelog

## Unreleased · development preview

- Hosted parents can enable schedule requests for each child and approve or decline one pause on one phone. The updated Agent checks for a decision while the request screen is open. Family backups include schedule request settings and exclude pending requests and active exceptions.

- Parents can set up to 14 weekly app breaks per child in the hosted console. Encrypted family transfers preserve breaks between Home Assistant and hosted management. The console warns when a phone has not confirmed support.

- Managed Home warns children to tell a parent if the Agent loses Phone permission. The Phone button stays available. While Home is visible, the Agent automatically reports permission changes to the paired service.

- Expanded incoming call tests to cover Agent restart, app withdrawal, sleep, Android PIN lock, Phone permission recovery, local hangup and missed calls.

- In a managed kiosk, the Agent asks Android to show its own call screen when a call rings. Parent setup and both dashboards now check Phone permission. Existing managed phones need a parent to grant it after updating.

- The Launcher and recovery screen prefer the default Phone app. Kiosk preparation checks the empty dial pad and outgoing call restrictions first. Home Assistant and the hosted console show dialer checks separately from verified calling.

- On a phone still awaiting its first settings, **Sync now** requires the same active parent session as automatic approval checks. Paired phones keep their usual sync controls.

- Reopening unfinished setup in parent mode now checks for approval automatically. The previous code stays hidden. A temporary loss of connectivity can recover through either saved address.

- The Agent now reports the first settings revision automatically after pairing. Parents can see that the phone received its settings without tapping Sync now.

- A canceled scan or malformed QR now leaves the phone ready to scan again. Pairing requires the parent session that opened the scanner.

- Standard self-hosted APK verification now checks the Agent and Launcher roles and sensitive permissions separately. The HACS rehearsal accepts the integration ZIP from the same preview bundle.

- Managed kiosks now suspend eligible prepared apps during pauses and while awaiting approval. Opening time or a valid approval restores access without another installation.

- Fixed an idle bedtime delay on managed phones. The Agent now schedules a wake-up at the earliest shared period change, bedtime, weekly break start or configured school window start.

- Fixed a delay at opening time when a recovery check replaced a sooner schedule alarm. Home now refreshes shortcuts and pause notices at local schedule changes and when it regains focus.

- Fixed family backup restore for children with customized online or offline parent timers. Home Assistant can export those settings to hosted management.

- Parents can check whether Android has a default SIM for texts in the hosted console and Home Assistant. The check sends no phone number or SIM identifier.

* Bind SMS drafts to Android’s selected SMS line. Keep the inbox read-only without a default line and close the draft when the selection changes.

* Keep ambiguous local SMS senders private when the family country, receiving SIM and registered network do not agree. Check international senders independently of roaming.

* Show the texting mode selected by the Agent at its last current check-in. Review SMS permissions for that mode, including receive-only and off schedules.

* Hide third-party floating windows over the Agent, Launcher and kiosk fallback. Verify both preview APKs request overlay protection and reject draw-over access.

* Let parents withdraw a recent parent mode approval in either dashboard. Refresh Home Assistant requests during edits and respect zone permissions in live school reports.

* Keep kids mode active when an online approval check loses focus or pauses. Let hosted parents set separate online and offline session timers per child and restore profile defaults.

* Update Home Assistant phone protection reports in place while preserving parent edits and expanded app lists.

* Refresh phone protection reports during hosted edits. Withdraw outdated claims after a failed status check or a recovery hold.

* Confirm consecutive parent edits during automatic sync. Request a background retry when the phone applies a change but cannot report it through either address.

* Show outstanding phone reports in hosted and Home Assistant Contacts. Parents can check the whole family or one child in Home Assistant while editing a contact. The foreground listener now reports newly applied settings back to the parent service without waiting for another scheduled sync.

* Add an emulator test for contact removal with Messages open, including draft clearing, silent retention and fresh-only history after reapproval.

* Refresh contact and policy changes automatically while the Kids Phone Launcher is focused and unlocked. Update both Android apps to use this behavior.

* Edit, share, narrow or remove ordinary contacts in the hosted console. Changing a number clears its group memberships. Changing who can see an address requires confirmation.

* Keep declined or removed contacts from reappearing when a phone retries after a lost confirmation. Update both the Agent and the parent service for this protection.

* Keep the original country while a child types a contact or temporary texting request. Clearing the number picks up the new family setting.

* Restore the Messages button when Home starts before the first unlock after reboot.
* Exercise restricted and approved SMS delivery with the child inbox open in Device Owner lock task, followed by timed parent review and sender reapproval.

* Show approved names in the child inbox, offer Reply for permitted senders and explain when a number cannot be texted.

* Use one family home country for hosted contacts, child contact requests and outgoing SMS drafts. Preserve it in encrypted family transfers. Close an open SMS draft if the country changes.

* Show the last reported SMS role and individual Android permissions on hosted phone cards. Stale, missing and mismatched reports show unknown access.

* Add an opt-in SMS build for paired staging phones. Hide unavailable SMS and Home setup controls and verify the requested role declarations during packaging.

* Check restricted SMS retention and active notifications on disposable Android phones. Add a physical two-phone procedure that tracks SMS and RCS results separately.

* Keep events with guests out of the child editor even when Android leaves the attendee flag unset. Reject titles the calendar would hide and explain how to correct them.

* Hide suspended apps from kids and check Android again before opening a shortcut. Restored apps reappear when policy allows them.

* Exercise VPN service loss while a child app is open. Compare Android task and suspension state with the Agent report and verify locked Home during recovery.

* Recheck managed apps when Android reports a change to the selected VPN package. Keep scheduled checks as a fallback.

* Check the selected VPN service before changing DNS. Flag unavailable providers during managed checks and retain parent rollback when the saved lockdown settings match.

* Recover unfinished single-app installs after approval and close the originating parent session. Preserve the Android confirmation flow for submitted installs.

* Record single-APK installer sessions before streaming data. Recover interrupted preparation on startup and show parents how to retry.

* Recheck free space after approval for individual APKs and paired updates. If space runs low, abandon the install and show storage recovery guidance.

* Refresh managed Home when it gains focus after Android unlock. Wait for user storage and device unlock before Home initiates lock task.

* Test recovery PIN interruption and automatic kiosk return with Android screen lock enabled, including parent access expiring in forced idle.

* Recheck pending APK and paired update prompts at the earlier of parent session expiry and approval expiry. Tell parents how to dismiss stale Android prompts.

* Recover abandoned paired updates on Agent startup. Discard uncommitted installer sessions and cached APKs, and end the parent session that initiated the interrupted update.

* End parent access and invalidate pending unlock requests when the Agent changes, even before Android delivers its replacement notice. Keep the existing recovery password and phone pairing.

* Review two-minute parent access requests in the hosted Family tab. Match the phone suffix, confirm a duration with your passphrase and collect the decision on the phone.

* Request the managed kiosk’s backup check earlier for temporary app and schedule approvals. Keep the original expiry time and recheck permissions if Android delivers the backup early.

* Close temporary app and schedule requests when the managed Agent detects missing alarm permission. Explain how to restore access on the phone and in both parent dashboards.

* Request a wake-up alarm at the next temporary app or schedule expiry so Android can remove access while the phone sleeps after both apps exit.

* Close temporary app, SMS and schedule requests when the Agent observes a date or zone change. End a schedule exception when its break ends, even if the clock moves back.

* Use server time and Android elapsed time for temporary texting overrides. Limit access to permissions shared by both rules when expiry is uncertain.
* Send an updated phone report after the managed kiosk changes periods or returns to kids mode, even when the policy revision stays the same.
* Show Android suspension, uninstall and force-stop checks for assigned apps. Retire app reports after 15 minutes even if other check-ins continue.
* Queue a network recovery job so Android can restart a paired Agent after process eviction during an outage.
* Recheck the saved policy automatically when Android reconnects, retry delayed management routes and report newly applied revisions. Keep the existing background job when reopening the Agent.
* Start fresh child SMS history after Everyday Messages goes Off and back on, even if a phone misses both edits.
* Download an encrypted family backup from Home Assistant for a fresh hosted household. Preserve child-specific parent audiences and flag incompatible restrictions.
* Review and import an encrypted hosted family backup during first-time Home Assistant setup. Recheck trusted parents before pairing.
* Create shared contact groups and choose memberships per child during approval. Preserve custom groups in hosted backups and protect existing schedules during restore.
* Configure Private DNS and optional VPN lockdown for each child from the hosted console. Check setup status separately for each phone.
* Warn parents when a saved network setup conflicts with the phone or current policy, even when the Android settings alone look correct.
* Pause prepared apps in managed kids mode if a parent-applied DNS or VPN setup no longer matches. Preserve the dialer and local recovery.
* Apply shared Contacts selections to both directions of existing texting rules and discard open drafts when the selection changes.
* Restore inherited apps after temporary Required overrides. Suspend eligible apps removed from all lists in managed kids mode.
* Keep a fallback alarm for managed deadlines when Android removes exact alarms. Recheck awake phones before parent expiry and shared period changes.
* Schedule shared policy changes in managed kids mode while the screen sleeps. Recheck overnight periods and clock changes locally.
* Delay loading Launcher appearance preferences until Android unlocks storage after reboot.
* Check the Agent signer before opening parent access or requesting policies and device changes from the Launcher.
* Add Phone policies to the self-hosted Home Assistant dashboard, with seven policy types, shared schedules, overrides and recent device reports.
* Close local contacts and calendar views if the Agent becomes unavailable. In hosted policies, an unassigned calendar list grants no access.
* Assign seven policies per child in hosted staging. Shared periods override Everyday defaults, with one winning period at a time.
* Search a shared app catalog, review optional installation requests and see background location permission reports. Show the last successful policy sync on the phone.
* Add time-only calendar reminders and optional editing of upcoming single timed events on writable calendars.
* Add policy controls for one-time alarms, built-in ringtones and managed Wi-Fi and Bluetooth activation. Parents still pair accessories.
* Generate separate managed pilot packages with `--managed`. Ordinary staging retains its limited roles. Both builds exclude SMS.

* Move screen time to the roadmap. Remove daily limits, rewards and usage access prompts from the current apps and dashboard. Keep schedules and parent access timers.

* Show one eight-digit pairing code. Open the confirmation form after scanning and fetch settings automatically while the phone stays on the pairing screen.
* Support recovery PINs from four digits and passwords with letters. Existing PINs continue to work. Change the credential locally without repeating enrollment.

* Restrict first setup to the Home Assistant owner. Give the active owner full access on household review and keep other accounts opt-in. Recheck owner status on subsequent requests.
* Fill both phone address fields from configured HTTPS addresses. When one address is shared, include it once in the pairing code.

* Guide parents through setup, adding siblings, pairing and confirmation. Put phone reports and requests on the family overview. Keep detailed controls in Advanced settings.
* Offer active Home Assistant accounts by name for full parent access. Use configured HTTPS addresses for pairing and keep invalid addresses out of QR codes.

* Keep a household save in progress if the caller disconnects. After an uncertain save, verify the file before allowing another request. The dashboard clears controls and prompts the parent to check the result.

* Test abrupt Home Assistant process exits on both sides of a profile save and concurrent parent decisions on restart.
* Clear invalid pauses before reporting the number of running pauses in a switch review.
* Show household conflicts before approving a profile switch. Require a fresh review when rules change and block approval if affected zones are restricted.

* Remove abandoned single APK copies after agent restart and keep files being verified by the active installer.
* Check available space while preparing single APKs and paired updates. Stop before claiming approval when space is low and show recovery steps for storage failures.

* Show kiosk allowlist membership separately from the reported lock state. Flag missing safeguards and agent usage access in Configured apps.
* Exercise process death between credential replacement and cleanup, followed by two lost server replies and a successful retry.

* Verify that cancelling a two-app installation before commit preserves both installed APKs during enrollment and credential repair.
* Keep the approved recovery copy until the new phone credential is saved. Require a fresh server check after a failed write changes memory.

* Keep measured daily child usage and completed parent-time exclusions across a verified restart while ending the parent session.
* Keep an eligible foreground app open when a delayed boot broadcast or backup parent timeout arrives after a successful kiosk return.
* Exclude verified parent sessions from shared and individual app time, including early return and timed expiry.
* Clear unsent SMS drafts and close the inbox on parent session replacement, timeout and new text intents. Reject stale reads and submissions.
* Open supported preinstalled Workspace apps from parent controls. Reserve native Contacts and Calendar editors from child shortcuts and delay reopening controls while Android clears locked tasks.
* Hide email-like labels and private appointment titles in the launcher. Refresh open contacts and calendar lists when Android reports changes.
* Show default Home and SMS issues and distinguish missing SMS permissions from unknown or outdated reports.
* Reopen parent controls after releasing the managed kiosk so a parent can return to kids mode directly.
* Choose Send and receive, Receive only or Off for each profile or child. Turning texting back on starts fresh approval periods and keeps earlier messages private for parents.
* Home Assistant Core configuration backups now carry a recovery marker. A restored household requires owner review and per-phone verification. An interrupted backup can trigger that same review on the source server.
* Added encrypted backup and mobile recovery rehearsals. The public repository checks reject Home Assistant restore instructions and backup archives.
* Rehearse a local Home Assistant Core configuration backup, clean extraction and protected household recovery in the isolated test suite.
* Resume phone repair when only the approved reserve remains. Reuse a readable reserve on rescan and stop the current sync if saving the replacement fails.
* Require uninterrupted foreground access to finish offline PIN setup and unlock. Clear pending entries when the screen loses focus, show the retry countdown and reject a superseded result.
* Configure Apple Music access and foreground limits directly for profiles and children. Review inherited rules and exceptions before saving shared changes. Retired an unenforced content filter preference.
* Verify both TCP and UDP during a simulated VPN outage on Android 12 and 16. The separate test app checks the management caller on each request.
* Clear household details when the dashboard goes into the background. Warn about changed reports without interrupting edits and identify app rules that need a parent to check the phone.
* Added owner-approved repair for an unreadable phone credential. The agent retains the phone’s identity, saved policy and server addresses while waiting for approval.

These changes describe development builds. No family deployment or production release is implied.

### Fixed

- Clear an open dashboard when access changes or Home Assistant cannot verify it. Ignore late responses after an account switch, timeout or disconnect. Preserve unsaved edits during successful checks with unchanged permissions.

- Protect school zone names, assignments, QR enrollment and Companion links with native Home Assistant entity permissions. Restricted editors see an explanation and cannot overwrite hidden location settings.

- Recheck the approving guardian before delivering parent unlock and extra time. Older approvals without a known reviewer expire. Phones and dashboard request lists receive no reviewer identifier.

### Added

- A marked backup restore holds phone access until owner review and individual confirmation in parent mode. The panel can discard retired registrations. Restored approvals, automation rules and old SMS approval periods are retired. Phones reporting a newer policy than the server stop syncing and show a dashboard warning.

- A one-time Home Assistant profile action compares effective settings after child overrides. Parents can review the exact changes, cancel an action and check phone reports. The low battery example starts disabled.

- Parents can arm one extra shared time reward for one phone and trigger it through Home Assistant. The panel shows the selected phone, local report and cancellation controls. Repeated triggers cannot extend the window.

- Let an authorized parent preselect a child, optional app and duration for one Home Assistant pause per 24 hours. Show pending delivery separately from a phone report and expire received pauses offline.

- Set separate daily foreground limits per package, with independent child overrides and warnings for phones that have not reported support.

- Parents can offer selected missing packages for installation requests. The child can check the decision on the phone. A parent handles the store or approves the exact APK separately. Installation keeps child access disabled.

- Parents can mark individual apps Ask a parent. A time-limited grant keeps schedule and usage controls in effect and applies to one phone.

- A child can request temporary SMS access to one number. The parent panel supports profile defaults, individual overrides and time-limited approval on the requesting phone. Earlier texts stay private.

### Fixed

- Network recovery checks the provider and VPN before releasing restrictions. The dashboard flags stale observations and distinguishes a requested VPN from an unexpected always-on configuration.

- A separate locked task beneath Home gives Android a restricted screen to resume if the launcher process dies. The owner agent responds to unexpected lock-task exits and reports interruptions to the parent dashboard.

- The agent rejects first delivery of extra screen time if the local request expired, crossed midnight or belonged to a previous boot. A failed agent policy read leaves Home running with restricted defaults.

### Added

- Parents can offer selected missing packages for installation requests. The child can check the decision on the phone. A parent handles the store or approves the exact APK separately. Installation keeps child access disabled.

- Device Owner setup links parents to Android's Alarms & reminders control. The dashboard distinguishes reported access, denial and missing or stale reports.

- Children can ask to use optional apps during a single break, before opening or after bedtime. A parent can approve up to an hour for one phone. School rules and time budgets remain active.

- Parents can schedule weekly pauses for optional apps and replace or inherit them per child. The Device Owner agent now applies the local school rule during use. Parents with location access can check the agent's permission report.

- Ordinary Android 13 and newer agents now handle system confirmation for each APK in the approved pair. Home Assistant checks update support before offering approval. Android 12 and 12L require Device Owner for this workflow.

- An opt-in two-emulator test observes Android lock task and the foreground launcher after a paired update during parent access.

- The dashboard clears household details when Home Assistant denies access. Browser tests cover two simultaneous editors and withdrawal of unlock-only access while a request is open.

- Parents can approve both Kids Phone APKs for a single phone. The dashboard flags mismatched versions and separates approval consumption from later phone reports. The agent checks both selected files and claims approval before submitting one Android installation.

- The launcher rechecks its SMS role while the inbox is open and immediately before submission. A disposable emulator test checks role loss, recovery and message visibility across approval changes.
- Android 12 compatibility coverage includes two-phone enrollment, app management, kiosk restrictions, read-only contacts and calendar, and budget enforcement.

- An opt-in HACS rehearsal installs the public repository into a clean Home Assistant instance, verifies the installed files and checks that the child profile survives restart.

- Continuous integration now runs two isolated Home Assistant servers to check household separation, shared child updates, independent unlock decisions and per-phone revocation.

- The agent reports unavailable enrollment credentials in parent mode and retains the existing policy. The two-phone rehearsal checks failed certificate trust and restoration of authenticated sync.

- An unlocked parent can request a new confirmation code after interrupted enrollment. Pending setup survives an ambiguous endpoint failure. The original expiry and attempt limit remain in force.

- A two-app VPN outage test checks both blocked and permitted connections against an isolated host endpoint and verifies local recovery.

- An opt-in Android test checks read-only contact and calendar rows, private fields and parent setup prompts on disposable emulators.

- Added reversible Device Owner kiosk restrictions, parent-only app exclusions and separate dashboard readings for lock task and system safeguards.

- Added single-use local APK approval, publisher and version checks, explicit parent submission and Android installation status.

- Added Device Owner app suspension, parent restoration, configured app reports and parent-only system store and app details shortcuts.

- Added optional Home Assistant request events with duplicate suppression and storage checks before delivery.

- Added profile and child controls for extra time, per-phone requests, parent decisions and shared budget expiry.
- Added test kiosk checks during optional app use and a CI check for missing Android test reports.

- `297920f` introduced separate Android agent and launcher apps, the Home Assistant management component, starter policies, offline access, a filtered SMS inbox and public-content checks.
- `191c3a4` added an isolated two-emulator HTTPS enrollment test covering QR reuse, policy delivery, approval and revocation.
- `dbd7756` added editable child limits and app rules, profile inheritance and checks for conflicting revisions.
- `930b98f` added explicit test controls for strict Private DNS, optional VPN lockdown, readback and recovery.
- `a481f84` added app launch checks for budgets, local schedules and a synchronized school boundary.

- Added versioned APK and integration packaging with signer and checksum checks.
- Added an isolated Home Assistant server test with real WebSocket authorization, HTTPS enrollment and restart validation.

### Security

- Enrollment now requires explicit access to household, device, contact and location settings and a separate phone code.
- Revoking SMS approval changes its history window even across missed syncs. Rows are bound to message details. Old unverified entries stay parent-only.
- Device Owner watches for session expiry and app withdrawals. Automatic re-entry is still subject to Android alarm and process limits.

- `a1b41ee` bound pending parent requests to the current boot and a two-minute elapsed-time window. Local relocking no longer shares the network transport lock.

See [validation notes](docs/validation.md) for observed behavior and [open requirements](IMPLEMENTATION_STATUS.md) before evaluating a build.

### Device reporting

- Separated saved policy revision, Android role reports, lock task state, DNS and VPN readback from actual enforcement evidence.
- Added Companion tracker linking and sensor freshness summaries for authorized users, plus recent administrative history.
- Switched recovery PIN throttling to elapsed time with a retry delay after unsuccessful verification.
