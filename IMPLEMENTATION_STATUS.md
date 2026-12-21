# Implementation checklist

**Development preview.** This checklist covers the development preview, including packaged integration and kiosk recovery tests. The numbered rows match the product requirements. Each open row includes the next acceptance condition. A working subfeature does not close a whole requirement. Update this record alongside [test evidence](TEST_MATRIX.md) when behavior changes.

| ID | Requirement | Available at baseline | Remaining acceptance |
| --- | --- | --- | --- |
| 01 | Device Owner | Agent, admin receiver and manual kiosk controls on API 31 and 36 emulators | Verify supported provisioning, unattended reconciliation and safe removal. |
| 02 | Separate apps | Agent and launcher debug APKs with a signature-protected provider | Verify signer mismatch rejection, partial upgrades and independent failure recovery. |
| 03 | Ordinary install | Launcher and limited-protection message | Confirm loss of defaults is detected and reported on each supported Android version. |
| 04 | Home Assistant | HACS repository client installation, browser sign-in, first parent, dashboard, storage, device endpoint and restart | Verify HACS UI setup, versioned updates and complete backup recovery. |
| 05 | Enrollment | Short-lived QR, separate phone code, protected device proof, HTTPS and interrupted pairing recovery across restarts | Verify camera, phone replacement and device identity recovery. |
| 06 | Remote connectivity | Dual loopback outage, untrusted certificate rejection, unavailable proof, local cache, route recovery and [owner-confirmed credential repair](DEPLOYMENT.md#repair-a-phone-credential) | Verify actual external routing, certificate renewal, permanent key loss and network transitions. |
| 07 | Households and children | Two isolated servers, independent decisions, multiple devices per child, per-phone revocation and two-emulator pairing | Verify household recovery and migration with enrolled Android clients. |
| 08 | Editable defaults | Three starter profiles with editable fields | Validate every default, hide ineffective options and finish first run without raw JSON. |
| 09 | Inheritance | Profile edits, app overrides and clearing overrides | Two-tab stale saves and child override reset tested. Verify legacy profile migrations and preview parity. |
| 10 | Delegation | Explicit grants and server-side authorization | Two isolated browser logins tested with unlock-only delegation and removal. Native account deactivation blocked unlock and extra time at sync. An open Chromium dashboard cleared after rights withdrawal, native zone access loss and account deactivation. Verify suspended mobile WebViews. |
| 11 | Parent access | Online approval, local PIN, retry delay and request expiry | Verify failed attempts, changed time, unavailable server and safe PIN recovery. |
| 12 | Timed return | Elapsed-time and boot checks with launcher relock, including Android 12 and 16 paired replacement in parent mode, exact alarm setup and access reporting | Verify continuous confinement through process death, alarm permission changes and power saving. |
| 13 | Offline operation | Last received policy retained | Verify prolonged isolation, role changes and reconciliation without an unrestricted interval. |
| 14 | Calling | Dialer shortcut and dialer included in test kiosk | Validate inbound, unrestricted outbound and emergency UI on each carrier and handset. |
| 15 | Approved SMS | Default SMS role checks on opening, reading and submitting, normalized recipients, family and child lists | Verify outbound and inbound on carrier, number variants, short codes and alternate reply paths. |
| 16 | Silent retention | Synthetic inbox filtering and parent review | Check every notification surface, backups, other readers, lock screen and connected devices. |
| 17 | Messaging options | Approval periods and basic individual texts | Missed-revision revocation tested in isolation. Verify real carrier behavior. Establish supported media, group and RCS behavior. |
| 18 | Read-only views | Contacts and calendar provider readers tested with synthetic Android records on both installation types | Validate event details, invitations and contact links cannot open editing or mail. |
| 19 | Workspace | Relies on existing Android account sync | Demonstrate writable parent apps, sync continuity and no child access to email or account settings. |
| 20 | App lifecycle | Owner suspension, parent restoration, lock task withdrawal and per-app observations | Verify alternate entry points, removal outcomes, package changes and recovery after process death. |
| 21 | App sources | Parent-only system Play and removal settings, device-specific local APK approval and verified owner installation | Verify actual Play flow, file picker, ordinary confirmation and update recovery. |
| 22 | Apple Music | Named profile and child controls, foreground caps, inherited rules, exception review and explicit content limitation notice. Two Android 12 emulators evaluated access changes. | Test the installed app, account restrictions, notifications and background playback on hardware. |
| 23 | Companion | Link an existing tracker per phone and compare tracker and sensor freshness with agent reports | Synthetic registry entries verified tracker link protection and sensor redaction. Verify live Companion, permissions and stale reports on hardware. Prevent child access. |
| 24 | Foreground time | Shared Android usage-event accounting, launch checks and Device Owner allowlist timer | Repeat the one-minute emulator cutoff across screen lock, multi-window, clock changes, delayed alarms and parent time. |
| 25 | Budgets | Shared minutes, a default cap and package-specific daily limits with per-child inheritance | Verify warnings, multi-window counting and cutoff reliability during power saving. |
| 26 | Schedules | Weekday and weekend hours plus up to 14 local weekly breaks with child inheritance or replacement. Active pause and resumption on a disposable kiosk. | Validate time changes during use, holidays, schedule exceptions and delayed alarms. |
| 27 | Zones | Selected school boundary checked at launch and in the owner kiosk, with permission reporting and tested synthetic fallback | Verify physical arrival, departure, background fix availability, permission loss and overlapping zone rules. |
| 28 | Child requests | Parent unlock, shared time, installation review, temporary app access, temporary texting and single-interval schedule requests with approval, expiry and denial cooldown | Verify request routing, store prompts and expiry across hardware. |
| 29 | Private DNS | Manual strict hostname, current-revision dashboard checks and recovery that preserves conflicting settings | Verify resolver behavior and drift on Wi-Fi, cellular, IPv4 and IPv6. |
| 30 | VPN | Optional installed VPN lockdown with agent exception and Android 12 and 16 emulator TCP and UDP outage and rollback tests | Test live tunnel loss, system exemptions, Companion policy, IPv6 and reconnect. |
| 31 | Device safeguards | Lock task, persistent Home, reserved handlers, activity launch guard, reversible Android user restrictions and dashboard readback | Verify user profiles, settings, external intents, accessibility, app stores and notification isolation. |
| 32 | Automations | Opt-in reminders and parent-authorized pauses for one optional app or all optional apps, plus single-use shared time rewards for a selected phone. Pauses and rewards each allow one activation per child per 24 hours. Profile switches compare effective settings and hold protected changes for a parent. | Test long offline gaps, power saving and recovery of saved automations during backup restore. |
| 33 | Updates | [Paired update](docs/platform-updates.md) approval, signer and hash checks, one-use online claim, Android multi-package installation and version readback | Android 16 ordinary consent tested. Android 12 and 12L require Device Owner for paired submission. Verify other installers, interrupted commits and migration recovery. |
| 34 | Compliance | Requested and cached revisions, settings, roles, freshness, recent administrative actions, app and network warnings, report change notices and paired update recovery | Verify app and network warnings against actual behavior during mobile network changes. |
| 35 | Recovery | Offline PIN, manual network and kiosk release, revocation, isolated marked server restore, owner review and per-phone reconnection with fresh messaging periods | Verify full backup recovery, offline parent access on hardware, unenrollment, lost device proof and replacement. |

## Release decision

The current evidence supports further isolated development. Do not transfer a family SIM, depend on this build for safety or treat an emulator Device Owner result as production authorization. See [release gates](ROADMAP.md) and [security guidance](SECURITY.md).
