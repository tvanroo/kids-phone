# Kids’ phone kiosk

> **Terminology note:** User-facing apps, web console, setup guide, and marketing call this feature **Child Lock** (inside **Kid Mode**) and Play Store download holding **Blocked until approved**. Internal package/wire identifiers retain legacy names for compatibility.

Build a custom Android launcher and messaging experience for young children. Manage one or more phones through the [hosted console](hosted.md) or self-hosted Home Assistant, with a separate Android management agent enforcing kiosk restrictions independently of legacy MDM.

The [phased engineering plan](kids-phone-engineering.md) covers the repository, component responsibilities, dependencies, acceptance tests and release decisions. The first proof is a parent-controlled phone that can return safely to kids mode offline. Ordinary installation provides a limited experience. Full enforcement depends on a supported Device Owner enrollment path and physical validation.

## Delivery milestones

| Phases | Outcome |
| --- | --- |
| 0–1 | Verify Android roles and demonstrate pairing, filtered SMS and offline recovery on an emulator. |
| 2–3 | Deliver editable presets, permissions, app restrictions and parent access. |
| 4–6 | Validate messaging, Workspace, screen time, local zones, DNS, VPN and app installation. |
| 7–8 | Complete the dashboard, requests, automations, signed updates and recovery tests. |
| 9 | Validate on a spare phone and review public release readiness separately from family migration. |

## In scope

- Distribute the project publicly as open source through GitHub, with community documentation, a HACS integration and signed Android releases.
- Home Assistant notifies authorized parents about agent and launcher releases and shows release notes. Require approval for the selected release on individual phones or all authorized phones.
- Ship two Android packages as one product. The management agent handles administration. The kids launcher includes messaging, the clock and read-only calendar and contacts.
- Target modern Android phones across manufacturers. Develop on Android emulators first, then validate on a dedicated spare phone. Use standard Android controls and treat Samsung features as optional enhancements.
- Support both Device Owner enrollment and ordinary installation. Only devices with verified system restrictions qualify for unattended kids mode.
- Build a Home Assistant integration for central administration and parent authentication.
- Pair the management agent by scanning a short-lived QR code generated in the active management console for the selected child and profile. An authorized parent confirms the pairing.
- Automatically prefer the local Home Assistant address at home and use the external HTTPS address away from home or when the local connection fails.
- Let parents enforce a DNS provider across Wi-Fi and cellular and optionally enable a managed filtering VPN per profile. Block unauthorized VPNs and DNS changes. Test for other ways to bypass filtering.
- If the managed VPN disconnects, block ordinary app internet access until it recovers. Permit only essential management and Home Assistant Companion reporting where possible. Keep DNS restrictions active.
- Only the household owner and explicitly designated parents may administer phones. Grant profile editing, child overrides, device management, temporary unlocking and location access separately.
- Let Home Assistant automations manage profiles, app access, time allowances and restrictions. Require authenticated parent approval for sensitive administrative actions.
- Assign each child a reusable profile. Profile edits apply automatically except where a parent has overridden a setting for that child. Clearing an override restores the current profile value.
- Ship complete, editable defaults for every configurable setting. Parents can start with a working profile without designing rules, schedules or automations from scratch.
- Let parents set multiple daily schedules, weekday and weekend rules, per-app limits and shared time budgets. Support temporary exceptions and parent-approved extensions.
- Configure “Ask a Parent” per profile, with child overrides. Parents choose which requests children can make, how often they may ask and whether approvals can be temporary or permanent.
- Count only foreground use while the screen is on and unlocked. Exclude background playback and time on the lock screen.
- Support GPS-based rules that change app access when a child enters or leaves a named zone. Combine location with schedules and child overrides.
- Sync applicable Home Assistant zone boundaries and rules to the management agent. Evaluate them locally even when Home Assistant is unreachable. Companion remains responsible for location reporting and history.
- Let a parent exit kids mode with Home Assistant approval or use a device-specific emergency PIN offline.
- Let the parent choose a duration for each Home Assistant approval. Automatically return to kids mode when that time expires.
- For offline PIN access, use the last synced profile duration, including any child override. Default to 15 minutes.
- Keep the last approved configuration indefinitely while Home Assistant is unreachable, including after reboot. Sync when connectivity returns. Temporary parent access still expires on schedule.
- Allow incoming and outgoing calls to any number in kiosk mode. Keep emergency dialing available. Calling a number never grants permission to text it.
- In kiosk mode, children can see and send texts only to approved numbers. Outside kiosk mode, restore normal texting.
- Each child can text numbers on the shared family list plus their own individual list. Adding a friend to one child's list leaves every other child's access unchanged.
- Parents configure messaging features per child in Home Assistant. Start with one-to-one text and emojis only. Pictures, videos, other attachments, group chats and clickable links start disabled.
- Silently receive and retain texts from everyone else. Make them available to a parent after exiting kiosk mode.
- When a number becomes approved, only show incoming messages received after approval. Keep older messages private in parent mode.
- Keep all other conversations invisible in kiosk, including earlier messages. Prevent alerts, sounds, vibration, badges, unread counts, lock screen previews, search results and notification history from revealing them.
- Manage apps per child through one Home Assistant app list. Parents can install, remove, allow, disallow or hide apps in kids mode.
- Support existing installed apps, parent-assisted Google Play installs and verified APKs from trusted publishers, including their official GitHub Releases.
- Support parent-selected apps. Provide a clock. Keep Apple Music settings configurable per child where supported.
- Keep each child's Google Workspace account signed in and synced.
- In kiosk mode, allow viewing Calendar and Contacts only. Block email and other Workspace tools.
- Outside kiosk mode, allow reading and writing email, contacts, calendar events and other synced Workspace data.
- Use the existing Home Assistant Companion app for family location sharing. Keep its controls inaccessible from the kiosk. The custom launcher will not collect a second location feed.
- Respect each household's existing Home Assistant and Companion settings for location precision and history retention. Show authorized users the existing data without storing a separate history. Show the child a family location-sharing indicator.
- Show Companion status in the management dashboard for each phone. Include location freshness, battery, connectivity and warnings when reports stop, where supported.

## Proposed design

**Home Assistant.** Parents use their own Home Assistant sign-in to assign phones and edit family and individual lists. Check [permissions on the server](https://contributors.home-assistant.io/core/internals/permissions/) for every change. A phone receives only its own policy, with no administrator credential. Keep message bodies and inbox history on the phone. Keep Companion location sharing separate from parent administration.

### Android packages

| Package | Responsibilities | Direct internet during a managed VPN outage |
| --- | --- | --- |
| Management agent | Pairing, policy sync, Device Owner controls where available, parent authentication and expiry | Essential management only |
| Kids launcher and messaging | Home screen, allowed apps, filtered SMS, clock and read-only views | No exception |
| Existing Home Assistant Companion | Location and sensor reports | Reporting exception where supported |

**Proposed boundary.** The launcher receives only the settings and session state it needs. It may request a parent session but cannot approve it or ask the agent to fetch arbitrary URLs. Keep pairing credentials in the agent and message contents on the phone. Verify both packages after separate updates. If they cannot communicate, preserve the last approved restrictions and never infer parent access.

### Access checks

**Proposed safeguards.** Deny access unless the user has the required permission for the affected children. Keep permission management separate from editing profiles. Prevent a shared profile edit from changing a child outside the editor's authority.

**Location privacy.** [Home Assistant Companion](https://companion.home-assistant.io/docs/core/location/) can send coordinates or zone names. Android uses the same precision setting across connected servers. Check access through the map, history, automations and direct entity reads as well as the custom dashboard. Test with an account that can unlock a phone but cannot view location. If the tracker exposes more than allowed, isolate Companion's tracker before rollout.

### Home Assistant automations

**Allowed actions.** Automations can activate a profile, pause or restore an approved app, grant extra minutes and notify parents. Expose remaining time, active restrictions and device health without exposing message contents.

**Protected actions.** Require an authorized parent to approve leaving kiosk mode, changing administrative permissions or weakening security controls. Check the actual effects of a requested change, including inherited settings and child overrides. If a holiday profile would also turn off mandatory DNS filtering, hold the whole change for approval. Keep the existing policy active until then.

**Proposed tests.** Confirm that repeated delivery of a reward grants extra minutes only once. Verify temporary changes expire offline. Reject expired approvals and show whether an action is waiting for approval, pending delivery or applied.

### Ask a Parent

**Proposed choices.** Offer extra screen time, app access, app installation, permission to text a number and schedule exceptions. Show only enabled choices. Installing an app does not grant the child access to it.

**Approval flow.** Route requests to authorized parents in Home Assistant. Show the child whether a request is pending, declined, expired or applied. Keep restrictions active until approval reaches the phone. Apply each decision once and end temporary grants locally, even offline.

**Contact privacy.** A child can request a number without seeing whether it has sent messages. Never suggest contacts based on hidden conversations. Test with two numbers, one with hidden texts and one without. The request screens should look identical apart from contact details.

### Companion status

Pair each phone with its own Companion device record. Show the latest [Companion sensor reports](https://companion.home-assistant.io/docs/core/sensors/), location report and launcher check-in separately. Restrict location details to authorized viewers. Label disabled, missing and stale readings separately. Do not infer that a phone is offline from an unchanged location or battery level.

**Example.** A recent battery report and an old location report mean Companion has reported recently but the location may be stale. Show the age of each and avoid claiming the location is current.

**Proposed checks.** Test the child's sharing indicator with sharing enabled, disabled and status unknown. Verify that a zone-only configuration reveals no coordinates. Test with the screen off, after reboot, with one sensor disabled and when connectivity returns. Verify the correct warning appears and clears after a fresh report.

### Profiles and overrides

**First run.** Preselect Young Kids and show a plain-language preview of what the child can do. Ask only for household-specific information needed for enabled features, such as the parent, child, approved numbers, recovery PIN and phone pairing. Offer existing Home Assistant addresses, zones and Companion devices for confirmation. Show a setup checklist for missing permissions or unsupported controls. Never invent contacts, sign-ins or credentials.

**Editing.** Let parents copy a preset, customize it, reset an individual setting or restore the whole preset after previewing the impact. Show whether each setting comes from the preset, family profile or child override. Preserve edits across upgrades. Give every new setting an explicit default, explain its effect and require approval before broadening existing access.

### Proposed starter settings

These are editable starting values for review. The household’s selected apps are examples for its own profile. Public installations should never automatically trust a package by display name.

| Setting | Young Kids | Older Kids | Teens |
| --- | --- | --- | --- |
| Shared daily foreground allowance, weekdays / weekends | 60 / 90 min | 90 / 120 min | 120 / 180 min |
| Entertainment hours, weekdays | 15:00–19:30 | 15:00–20:30 | 15:00–22:00 |
| Entertainment hours, weekends | 08:00–19:30 | 08:00–20:30 | 08:00–22:00 |
| Individual entertainment app limit per day | 30 min | 60 min | Shared allowance only |
| Extra time request | 15 min | 30 min | 30 min |
| Temporary access requests for parent-approved apps | Off | 15 min | 30 min |
| Requests for a new texting contact | Off | On | On |
| Requests for installs or schedule exceptions | Off | Off | On |

**Shared defaults for all three profiles**

- **Calling and messaging.** Allow calls at all times. Exempt calling, approved texts, clock, read-only contacts and calendar from time budgets. Use individual text and emojis only. Disable media, groups, clickable links and message deletion. No texting until an authorized parent selects numbers.
- **Apps.** Block new apps in kids mode until approved. Keep Google Play, Gmail, system settings and browsers parent-only. Allow Companion as a background service after setup.  Request explicit-content filtering where available and flag unverified filters.
- **Schedules.** Use local time, Monday through Friday as weekdays and Saturday and Sunday as weekends. Warn at five minutes and one minute remaining. Start with an optional school rule, weekdays 08:00–15:00, that pauses entertainment once the parent assigns a school zone. Use the normal schedule when location is unknown.
- **Requests.** Allow one pending request per type. Expire unanswered requests after 30 minutes. Wait 30 minutes after a denial before retrying. Default to temporary grants for the current day. Extra minutes do not override blocked hours. When a disabled request type is enabled, start with the same limits and a 15-minute grant for timed exceptions. Require separate approval for permanent changes.
- **Administration.** The active Home Assistant owner starts the household and receives full access. Give additional users no permissions until granted. Default online and offline sessions to 15 minutes, with online duration selectable at approval. End sessions on restart. Keep the last approved policy offline. Offer optional automation examples disabled until selected.
- **Network and reporting.** Propose Cloudflare Families for DNS, with managed VPN off. Apply the agreed outage rules if a VPN is enabled. Use existing Companion settings and history. Flag missing reports separately from unsupported sensors. Require parental approval for software updates.

**Completeness test.** Start with an empty test household. Apply each preset without opening advanced settings. Verify every configurable field has a valid effective value or an explicit off state. Exercise enabling optional features, clearing overrides, restoring defaults and upgrading an edited profile. Block release if a new control has no usable starting value or edits are silently lost.

### Example of inheritance

For example, two children share a profile that initially allows Apple Music. A parent explicitly allows it for the second child before blocking it in the shared profile.

| Change | First child | Second child |
| --- | --- | --- |
| Block Apple Music in the profile | Blocked by profile | Allowed by override |
| Clear the second child's override | Blocked by profile | Blocked by profile |

**Proposed dashboard.** Show the source of each setting. Preview which children will change and which overrides will remain. Track each phone's applied version and show pending changes until acknowledged. Keep family and individual texting lists separate from profile settings.

**Offline changes.** If a parent removes a number while the phone is offline, the child can still text that number until the phone receives the update. Test both additions and removals across an offline restart. If the phone has never received a valid configuration or cannot read it, keep the inbox locked and calling available.

### Schedules and screen time

**Example.** A child has 60 minutes shared between two apps after school. Using one for 20 minutes leaves 40 minutes for the pair. If the second app also has a 15-minute daily limit, it can use at most 15 of those remaining minutes.

**Proposed rules.** Enforce schedules and usage on the phone while offline. Keep calls available. Show the child time remaining and which rule paused an app. Keep extra minutes separate from permission to use an app during blocked hours.

**Usage measurement.** Check [Android foreground usage](https://developer.android.com/reference/android/app/usage/UsageStats) against screen and lock state. For example, five minutes choosing music followed by 30 minutes of playback with the screen locked should use five minutes. If an approved collection app is open while music plays in the background, count only an approved collection app. Test split-screen and picture-in-picture where available. Count each elapsed minute at most once per shared budget.

**Pilot checks.** Test schedule boundaries, midnight, time changes, restart, offline operation and expiry of exceptions. Confirm an extension applies only once. Report limitations separately for ordinary installations.

### Location-based rules

**Example.** Restrict games while the phone is at school during school hours. Keep calling available. Leaving school removes only the school restriction, so daily limits and other rules still apply.

**Local evaluation.** The agent uses its own location permission to evaluate the last synced boundaries and schedules. It keeps no location history and sends no second coordinate feed. Distinguish loss of Home Assistant connectivity from loss of a reliable position. [Android geofence events may be delayed or missed without data service](https://developer.android.com/develop/sensors-and-location/location/geofencing). Treat an unreliable position as unknown, never as proof of departure.

**Unknown location.** Suspend zone rules and apply the normal schedule, child overrides and remaining time budgets. Keep all other restrictions active. A school-only block can therefore lift while the child is still at school. Reevaluate the current zone and schedule once location is reliable again.

**Pilot checks.** Test arrival, departure, overlapping zones, brief GPS drift, stale updates and offline travel. Lose and regain location during a school period. Verify that the normal schedule takes over, usage counters persist and the school rule returns if still applicable. Show authorized parents which rule is active and when the zone was last confirmed.

### Installation modes

| Mode | What a parent can expect |
| --- | --- |
| Device Owner | Target a locked kiosk using [Android lock task mode](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode). Verify Home, Back, restart, crashes, app management and updates before relying on it. |
| Ordinary install | Use the launcher and filtered inbox when Android grants the required roles. Children may leave the launcher or change defaults. Hiding icons cannot prevent access through other apps. |

**Proposed reporting.** Show the installation mode and actual protections on each phone in Home Assistant. Flag missing roles or unsupported controls. In ordinary mode, parent authentication and timers protect the app’s own views only. Do not report device-wide enforcement.

**Enrollment.** [Google restricts enterprise enrollment to approved controllers](https://support.google.com/work/android/answer/16694822?hl=en). A factory reset alone does not establish eligibility. Verify a supported, repeatable enrollment path on a spare device separately from developer testing. Verify Workspace sync and Play app installation. Establish backup, restore and recovery before migration. No reset or unenrollment is authorized.

### Pairing with Home Assistant

Pairing connects the management agent to the family’s Home Assistant instance. It does not grant Android Device Owner privileges or sign in to Companion.

1. An authorized parent selects the child and profile in Home Assistant and generates a single-use QR code.
2. The parent scans the code with the child's phone and verifies that the phone shown in Home Assistant matches the one in hand.
3. After confirmation, issue access limited to that device. Apply the child’s policy and report the actual installation mode, permissions and policy version.
4. Reject expired, cancelled or reused codes without releasing child data or changing an existing pairing. Let the parent generate a fresh code.

**Proposed checks.** Test two phones scanning the same code, interrupted confirmation and reconnection after approval. Only the confirmed phone should receive the policy. Keep administrator credentials and child details out of the QR code.

### Connecting at home and away

**Proposed safeguards.** Register both addresses during pairing. Verify each HTTPS connection and confirm that both routes reach the paired Home Assistant instance. A familiar Wi-Fi name alone grants no trust. Skip an unverified address without sending credentials. If neither route verifies, keep the last approved policy and offer offline PIN recovery.

**Pilot test.** Move from home Wi-Fi to cellular service during a parent approval. Verify that the request can be approved only once and switching networks never extends the session. Test an unreachable local server, a certificate error and complete loss of connectivity. Check that the phone receives pending changes after reconnecting.

### DNS and VPN controls

**Provider selection.** Offer [Cloudflare standard DNS and Families](https://developers.cloudflare.com/1.1.1.1/setup/android/) and a parent-supplied compatible DNS-over-TLS hostname. Standard 1.1.1.1 is unfiltered. The Families hostname family.cloudflare-dns.com filters malware and adult domains. Confirm a subscribed provider’s configuration before marking it active.

**Device Owner.** Test [strict Android Private DNS](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setGlobalPrivateDnsModeSpecifiedHost(android.content.ComponentName,%20java.lang.String)) and restrict changes to DNS and VPN configuration. Keep unapproved VPN, proxy and alternative browser apps off the allowed list. Ordinary installations can report settings and guide parents but cannot guarantee these restrictions.

**Limits.** DNS filters lookups. Apps using their own encrypted resolver or direct IP connections can avoid those checks. For profiles with a managed VPN, verify that the VPN and selected DNS provider work together. Report each protection separately.

**VPN outage.** [Android VPN lockdown](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setAlwaysOnVpnPackage(android.content.ComponentName,%20java.lang.String,%20boolean,%20java.util.Set)) grants exceptions to entire app packages. Android also permits some system traffic. Exempt only the agent and Companion. Limit the agent to the paired server addresses during an outage. Test Companion separately because its exception covers the whole app.

**Outage test.** Disconnect the VPN on Wi-Fi and cellular. Check that streaming and general internet access stop, that no child-facing link or media preview uses an exception, and that management and Companion can still report when DNS and connectivity permit. Verify calling, SMS, offline PIN recovery and automatic restoration after the VPN reconnects. Report unsupported protections separately.

**Pilot checks.** Verify resolver and filtering on cellular and Wi-Fi, across network changes, IPv4 and IPv6, after restart and during provider outages. Check existing VPN dependencies, local Home Assistant resolution, Companion updates, calling and offline recovery. Repeat on a second manufacturer before claiming cross-device coverage.

### App management

Separate installation on the phone from access in kids mode. Use the same controls for each app, with no vendor-specific integration. The table describes Device Owner targets. In ordinary mode, request parent action for installation or removal and label launcher-only changes clearly.

| Control | Intended result |
| --- | --- |
| Install | Put the app on the phone. Keep it blocked for children until approved. |
| Remove | Uninstall from the phone, including outside kids mode. Warn about local data loss. |
| Allow | Show the app and let the child use it. |
| Disallow | Keep the app installed but prevent children from opening it, including through other apps. |
| Hide | Keep a required background service running without a launcher icon. Check separately that its controls cannot be opened. |

Hiding an icon alone cannot protect an app. Test notifications, links, sharing and file pickers. For Home Assistant Companion, verify location updates continue while the dashboard remains inaccessible.

**Proposed safeguards.** Block newly discovered apps by default. Protect required phone and management components from removal. Show requested and confirmed device states separately. Verify the Android app can apply each action to a single phone without changing other phones. Only expose app-specific settings, such as music content filters, when the app supports enforcement.

### Parent access

**Proposed online flow.** A parent holding the phone requests access and confirms the matching request on their own device through Home Assistant. Check the parent's authority for that phone. Make the approval short-lived and single-use. A generic Home Assistant switch must never unlock the phone.

**Offline recovery.** Verify the device-specific emergency PIN locally. Limit repeated attempts across restarts. Never show the PIN in logs or Home Assistant history.

**Transition test.** Verify that only an approved parent session or valid emergency PIN can leave lock task mode and reveal the full inbox. Test offline recovery with no connectivity. A launcher crash alone must never reveal private content.

**Session expiry.** The phone must enforce the selected duration even if it loses contact with Home Assistant. Test with the screen asleep and the network disconnected. Confirm both the filtered inbox and Android kiosk restrictions return without a server command. Offline kiosk restoration remains unverified.

**Offline timer test.** Set a 15-minute profile and a 5-minute override for one child. Sync, disconnect and verify each phone returns to kids mode on its own schedule. Reconnecting must not restart the timer.

**Proposed safeguards.** Allow early manual return. End parent access on restart. Hide the inbox and clear private alerts before handoff. Warn the parent if either the launcher or the kiosk fails to return to kids mode.

## Texting on Android phones

**Individual SMS.** All starter profiles default to approved two-way texting. A child can inherit the profile or use a separate mode. Receive only keeps approved history readable and prevents sending. Off hides Messages and ends every approval period for that child. Both restrictions disable temporary texting. Calls and parent-mode SMS remain available. See [setup and checks](../README.md#choose-who-can-text-in-kids-mode).

**Proposed feature controls.** Apply each child's settings to both sending and receiving. For example, enabling pictures for one child should leave siblings on text only. Keep disabled content private for parents. If group chat is enabled, require every participant to be approved. Hide the entire thread if a participant is unknown. Only offer features verified on the phone and carrier.

**Proposed approval rules.** Only parents can approve specific numbers. Editing a synced contact does not approve a new number. After a number leaves both applicable lists, hide the conversation and block new outgoing texts in kiosk mode. Retain the history for parents.

The app must filter conversations and notifications while preserving delivery. Test this independently of Android’s kiosk controls.

**Proposed approach.** Set up the kids launcher as the [default Android SMS app](https://developer.android.com/reference/android/provider/Telephony) in both modes. Verify it can retain all messages and filter the child’s view before showing messages or sending alerts.

**Pilot test.** Send unapproved texts before, during and just after kiosk entry. Check that no alert or thread appears, including in search and quick replies. Verify that approved texts work and the parent can read each retained message after exiting. Repeat offline with cellular service and after reboot. If the mode is uncertain, keep the inbox locked and emergency dialing available. Verify RCS, MMS and groups separately or exclude them in kiosk.

**History test.** Receive a text before approval, approve the number and receive another. Only the second appears in kids mode, including search, previews and unread counts. Test offline delivery, revocation and reapproval. Proposed cutoff is when the phone applies the new approval. A fresh approval never exposes texts from the unapproved period.

**Phone app test.** Call and receive a call from an unapproved test number. Check the Message button, call history, missed-call notifications and decline-with-text replies. None should expose a hidden conversation or let the child text that number.

## Public distribution

**Home Assistant.** Start with a [HACS custom repository](https://www.hacs.xyz/docs/faq/custom_repositories/). Document installation and recovery for an independent household. Treat inclusion in the default HACS catalog as a separate milestone.

**Android.** Publish the signed agent and launcher APKs together on GitHub Releases. Include compatible integration versions, package names, signing certificate fingerprints, [signature verification instructions](https://developer.android.com/tools/apksigner), changes and recovery steps. Test an interrupted update and a mixed-version pair before release.

### Parent-approved Android updates

1. Show current and proposed versions, compatibility checks and affected phones. Bind approval to the exact release and selected devices. Never substitute a newer release.
2. Verify both packages before installing. Keep offline phones pending. If [Android requests confirmation](https://developer.android.com/reference/android/content/pm/PackageInstaller.SessionParams#setRequireUserAction(int)), show “Parent action needed” for that device.
3. Confirm both installed versions, agent check-in, launcher and SMS roles and active restrictions before reporting success. If installation stops midway, show the affected package and recovery steps.

**Other apps.** Keep Google Play in parent mode. Show a pending action until the phone confirms installation. For direct APKs, use [Android's package installer](https://developer.android.com/work/dpc/dedicated-devices/cookbook). Verify the package and expected publisher signature before installation. A GitHub download URL alone does not establish trust. Test that an unexpected signer is rejected and that a newly installed app stays blocked until approved for kids mode.

**Privacy.** Keep this household's deployment details private. Use synthetic profiles, contacts and sensor readings in public examples, screenshots and tests. Keep signing secrets, real pairing codes and device records out of published artifacts.

## Validation sequence

1. **Android emulators.** Use synthetic accounts, contacts and messages. Test both installation modes, pairing, child overrides, simulated calls and texts, notification privacy, offline timers, crashes and interrupted updates. Test read-only Calendar and Contacts against a writable parent account, including event links and invitations.
2. **Dedicated spare phone.** Verify actual enrollment, default roles, incoming and outgoing carrier calls and SMS, Wi-Fi and cellular transitions, DNS and VPN outages, background Companion reporting, reboot and parent recovery. Record the phone model, Android version, carrier and test results. Use test contacts and keep the current family devices unchanged.

Write down failures by mode and model. Only claim the protections verified on physical hardware. Keep the current legacy MDM deployment until a separate migration decision.

## Deferred

The pilot organizer will choose the spare phone model and carrier before physical testing. Emulator testing can proceed without that choice. Existing household devices are excluded.

## Required checks before family use

- Verify that calendar, contacts, the dialer, links and notifications cannot edit synced data or open email in kids mode. Confirm a parent can edit and sync the same account outside kids mode.
- Demonstrate offline PIN recovery after a restart and an interrupted update. Confirm the timer restores restrictions and the dashboard reports actual protection after reconnecting.
- Compare location permissions across the dashboard, map and history. Check that the agent stores only required zone definitions and no record of the child's coordinates. Keep coordinates out of logs.

See [Family setup in staging](family-setup.md) for account setup and checks before handoff.
