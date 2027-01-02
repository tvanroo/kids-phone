# Kids’ phone engineering plan

> **Terminology note:** User-facing UI calls kiosk/Device Owner **Child Lock**, kid launcher/mode **Kid Mode**, and auto-quarantine **Blocked until approved**. Internal code/wire identifiers retain legacy names for compatibility.

[Product brief and editable starter profiles](kids-phone-kiosk.md)

The first milestone is a small, reversible demonstration on an Android emulator. A parent pairs a phone, applies the Young Kids profile, verifies a hidden text stays private, then unlocks and relocks the phone offline. Test the ability to recover before adding restrictions that could lock a family out.

This plan describes the target system. See the [implementation status](../README.md) for current evidence and open work.

## Architecture and ownership

Use one public repository with coordinated releases. Names below are working names. Follow the [hosted console and annual billing plan](hosted.md) in parallel with the Android phases. The hosted console is the default. Home Assistant is optional for subscribers and remains an independent, free self-hosted option. Existing HA-specific steps below describe the self-hosted path. Both paths share household policy logic.

| Repository and location | Proposed technology | Owns |
| --- | --- | --- |
| `hosted` | Python, browser console and isolated staging storage | Hosted parent workflows, shared policy adapter, annual subscription and refund simulation |
| `android/agent` | Kotlin, Android device policy APIs, Room, Android Keystore | Enrollment, network policy, parent sessions, pairing, local rule evaluation and installation status |
| `android/launcher` | Kotlin, Jetpack Compose, Android SMS and read-only calendar and contacts providers | Home screen, messages, private notifications, clock, calendar and contacts |
| `android/contracts` | Versioned schemas and synthetic examples | Policy, device reports, parent requests, update manifests and compatibility tests |
| `android/docs` and `tests` | Markdown, Gradle tests and emulator scenarios | Setup, recovery, security reporting and tested device matrix |
| `custom_components/kids_phone` | Python, Home Assistant config flow, authenticated commands, integration storage | Household permissions, profiles, overrides, contact lists, requests, automation actions and device records |
| `frontend` and `tests` | TypeScript, Lit, browser tests and pytest | Parent dashboard, onboarding, accessibility and integration tests |

Package the compiled dashboard with the integration. Follow the [HACS repository requirements](https://www.hacs.xyz/docs/publish/integration/). Version the shared schemas with the integration. Run the same sample policies through both implementations. Pick permanent package identifiers before the first signed pilot. Proposed minimum for the initial test matrix is Android 12, with tests on the oldest supported release and current stable Android. Publish support only after evidence for each installation mode.

### How a change reaches a phone

| Step | Data and responsibility | If the step fails |
| --- | --- | --- |
| 1. Parent edits a profile | The authoritative household service checks the actor, children affected and protected changes. Show a preview before saving. | Reject unauthorized edits without changing any child. |
| 2. Integration resolves settings | Combine versioned defaults, the family profile and explicit child overrides. Attach a revision, device ID and minimum supported schema. | Keep the previous revision. Show invalid settings to the parent. |
| 3. Agent receives policy | Fetch through a device-specific authenticated HTTPS endpoint. Use a live channel when available and reconcile on reconnect. Validate ownership, revision, compatibility and completeness before replacing the cached policy. | Retain the last valid policy indefinitely. Never treat a rejected revision as applied. |
| 4. Phone applies controls | The agent applies supported OS restrictions. A private, signature-protected Android interface shares only necessary rules and session state with the launcher. | Report each unsupported or failed control. Keep sensitive screens locked if state is uncertain. |
| 5. Dashboard verifies | Report the applied revision, actual roles, component versions, observed restrictions and check-in time. Read Companion status separately. | Distinguish pending, partially applied, unsupported, stale and verified. Never infer success from delivery alone. |

**Example.** Home Assistant removes an approved number in revision 18 while a phone still has revision 17. The dashboard shows revision 18 pending. The old permission remains usable offline. On receipt, the launcher hides the thread and clears its notices before confirming revision 18. Adding the number back starts a new visibility window.

### Security and recovery rules

- **Pairing.** Use a short-lived, single-use challenge, a locally generated device identity and confirmation on the authorized parent's device. Neither the QR code nor the phone receives a parent login. Bind requests to one device and household. Support revocation and require fresh pairing to reassign a phone.
- **Authorization.** Check every operation on the server, including automation calls. Avoid generic unlock switches. Separate permission management, enrollment, profile edits, app installation, release approval, access to location and temporary unlocking. Treat the household's Home Assistant host operator as trusted. A dashboard cannot isolate data from an operator who controls the server.
- **Local access.** Verify the calling package and signer. Expose narrow requests such as reading current restrictions or requesting parent access. Do not expose arbitrary network requests, file access or unrestricted commands. The agent owns session expiry. Use elapsed time for grants and end parent access on restart. Apply retry limits to the offline PIN across restarts.
- **Privacy.** Store message content on the phone only. Exclude contact data, location, PINs, pairing codes and private notification text from diagnostics. Keep a parent-visible event record with actor, action, target, time and result. Propose 30 days of local administrative history, editable separately from Companion retention. Use synthetic data in public artifacts.
- **Recovery.** Preserve the last working policy and a tested offline recovery path before applying new restrictions. If pairing is revoked, stop server access and keep local protection until an authorized local handoff. Document recovery from loss of Home Assistant, lost PIN, damaged storage and failed upgrades. If neither the parent account nor PIN is available, document supported device recovery and any possible data loss. Never provide a universal unlock code.

## Phased delivery

Each phase ends with an observable result. A failed check blocks the affected capability. Other independent work can continue. A development build is never evidence of production enrollment.

### 0. Establish Android feasibility

**Work.** Start with disposable emulators and an isolated Home Assistant test instance. Compare ordinary installation with a test Device Owner. Probe Home and SMS roles, lock task entry and exit, default dialer dependencies, background execution, notification visibility and offline recovery. Document the supported provisioning path separately from test tooling.

**Exit.** Demonstrate a restart into a restricted state, offline parent recovery and return to the launcher. Show exactly how an ordinary installation can lose control. Verify [Android Enterprise controller eligibility](https://support.google.com/work/android/answer/16694822?hl=en) before proposing a family installation. If unavailable, keep Device Owner experimental and report the unattended kiosk goal as unmet. Do not reset an existing phone.

### 1. Build the smallest end-to-end workflow

**Depends on phase 0 findings.** Set up the two packages, integration, shared schemas and test builds. Pair two synthetic children with separate phones. Apply one profile, one approved contact and one app. Exercise an unapproved incoming message, a parent review and a timed return to kids mode.

**Exit.** A second device cannot redeem the same QR code. A hidden message causes no alert, appears only to the parent and stays hidden when the contact is later approved. Reboot and disconnect the server during the parent session. Verify that the child cannot inherit the session and calls remain accessible.

### 2. Make first-run setup complete

**Depends on phase 1.** Build the editable presets from the brief. Store each option with a default, valid values, units, prerequisites, explanation and behavior when unavailable. Include sample schedules, request types, DNS presets, permission templates and disabled automation examples. Require household values only when needed. Show which controls rely on Device Owner.

**Exit.** A new household can complete setup without opening advanced settings. Two siblings inherit a profile, one override survives a profile edit, and clearing it restores the current value. Verify copy, reset, preview, migration and interrupted sync. Fail automated tests on a missing default, ineffective toggle or update that silently expands access.

### 3. Secure the phone and parent sessions

**Depends on phases 1–2.** Implement the permission matrix, request approval, offline PIN and local timers. Configure the agent and launcher roles, app controls, notification surfaces and recovery. Verify that settings, recent apps, shares, links, file pickers, lock-screen actions, accessibility shortcuts and additional user profiles cannot expose prohibited functions in managed mode.

**Exit.** Test a crash or update of either package, a lost role, failed PIN attempts, an expired request and offline expiry. A parent must recover access without a server. Show any configuration that cannot enforce the kiosk as limited. Validate phone and emergency dialer availability without placing test calls to emergency services.

### 4. Complete communication and Workspace features

**Depends on phase 3.** Implement unrestricted calling and the approved inbox. Match normalized numbers, account for international formats and dual SIMs, and keep a local record of each uninterrupted approval period. Hide parent-only activity from previews, search, notifications, unread counts and recent tasks. Build read-only views from synced data without requesting write access. Test a writable Workspace account separately from the phone's management identity.

**Exit.** Test inbound and outbound SMS, unfamiliar numbers, blocked quick replies, adding and revoking approvals, duplicates, delayed delivery and previously hidden messages. A number still approved through either list keeps its current access. Test calendar invitations, contact editing and email links. Prove each optional media or group feature on a supported carrier before enabling it. Treat any uncontained RCS, alternate inbox or notification path as a blocker for the approved-only claim.

### 5. Enforce time and location rules

**Depends on phases 2–3.** Evaluate rules on the phone. Apply the saved profile and overrides first, then active schedule and zone restrictions. A temporary grant applies only to the named limit. Extra minutes do not override a blocked interval. Count foreground use once against each applicable budget. Keep calls available and stop counting when the screen locks.

**Exit.** Run deterministic tests across midnight, daylight saving changes, clock changes, restart, simultaneous limits and repeated approvals. Check that 5 minutes choosing a song plus 30 minutes of locked playback uses 5 minutes. Losing Home Assistant must preserve local zone evaluation. Losing reliable location must restore ordinary scheduled restrictions without resetting budgets. Recheck arrival and departure on real hardware.

### 6. Enforce network and application controls

**Depends on phase 3. Can proceed alongside phases 4 and 5.** Implement strict Private DNS, optional managed filtering VPN and the two outage exceptions. Check for existing VPN conflicts before activation. Test official Play installs in parent mode, trusted publisher APKs and access to already installed apps. Keep package installation, launch permission, background operation and removal distinct. Demonstrate generic app handling using an approved collection app and Apple Music where available.

**Exit.** Check actual filtering on IPv4 and IPv6, home and public Wi-Fi, cellular, captive portals, network transitions and DNS or VPN loss. Verify that other apps cannot use either exception for general traffic. Confirm DNS does not silently revert to an unapproved resolver. Test local and external Home Assistant addresses independently. Flag any unsupported provider, app-specific content restriction or network path. Test restoring the previous configuration locally if a network policy breaks administration.

### 7. Complete the household dashboard

**Depends on phases 2–6.** Build the child and device views, app inventory, policy preview, approval queue, Companion status and automation actions. Mark inherited settings, unverified restrictions and stale readings. Provide starter automations for bedtime, extra time and low battery. Keep them off until selected. Include plain-language status, accessible controls, enlarged text and screen reader labels on the phone and dashboard.

**Exit.** A guardian with unlock permission alone cannot edit policy or retrieve location from the dashboard, tracker, map or history. If native Home Assistant permissions prevent this separation, document the exposure and require isolation before claiming it. Test a failed Companion update separately from a lost agent connection. Confirm duplicate automations cannot grant extra time twice and protected changes require a parent. Check that requesting a contact gives no clue about hidden texts.

### 8. Validate updates and recovery

**Depends on both working Android packages and the integration.** Produce signed release candidates in a protected build process. Keep signing material outside repositories and separate from untrusted pull requests. Publish a compatibility table for the integration, agent, launcher and schema. Bind approval to the release and device set. Verify the expected signing identity and artifact before installing. Pilot one phone before a wider update.

**Exit.** Reject an unexpected signer, wrong package, incompatible version and stale approval. Simulate an offline phone, interrupted installation and only one package updating. Preserve the last safe policy, show the actual installed versions and stop expansion after failure. Test recovery with a compatible signed repair release. Do not assume Android permits downgrades. Verify HACS upgrade and restoration against a test backup.

**Backup acceptance.** Exercise Core configuration backup with and without encryption. Verify that the archive carries the automatic hold marker, the source returns to normal and a failed hold write prevents integration startup. Check a restored household against newer phone policies. No spent grant may run, and resuming one registration must leave the others held. Repeat with an interrupted host and the intended deployment’s backup system. Retain the manual procedure for legacy archives.

### 9. Run the physical pilot and release review

**Depends on emulator tests and a dedicated spare phone.** Use a test line and synthetic contacts. Record model, OS build, carrier, enrollment path, app versions, installed roles and actual results. Repeat the critical tests from phases 0–8, including screen-off behavior, network changes, power loss and battery use over a full daily schedule. Run an independent household setup from the written guide. Validate on another manufacturer before making broad compatibility claims.

**Exit.** Resolve or explicitly disclose each failed requirement. Withhold any managed release that exposes private messages or unauthorized location, loses parent recovery, prevents essential calling or grants unrestricted access unexpectedly. Publish only supported modes and label remaining limitations. The existing family phone and tablet are excluded. Public publication and family migration are separate decisions.

## Evidence required for release

| Claim | Required evidence |
| --- | --- |
| Families can set up the product | Fresh household completes the guide with the supplied defaults, two phones pair independently and both installation paths are labeled accurately |
| Managed mode enforces restrictions | Physical phone shows correct ownership and roles, survives reboot and updates, and passes the app, notification and recovery tests |
| Messaging protects history | Synthetic before-and-after transcripts match the parent and child views, with no identifier or message in public diagnostics |
| Offline behavior is predictable | Timers expire, schedules persist, unknown zones fall back, and a pending revocation takes effect once after reconnection |
| Networking is enforced | Separate results for DNS and VPN, confirmed outage exceptions, and tested recovery when the provider fails |
| Updates are safe | Parent approval record, signed artifact identities, exact installed versions, post-update role checks and recovery result |
| Open-source release is ready | Clean public files, documented build and release steps, HACS installation, supported-device table, contributor guide, private security reporting route and known limitations |

For each check record pass, fail, blocked or untested. Keep private evidence in the household's environment. Publish only redacted results, synthetic examples and reproducible test instructions.
