# Kids Phone roadmap

The first delivery target is an installable, reproducible **test release candidate**. Until the physical and production gates pass, keep the system on disposable devices and isolated servers. See the [product specification](docs/kids-phone-kiosk.md), [engineering phases](docs/kids-phone-engineering.md), [implementation checklist](IMPLEMENTATION_STATUS.md) and [test matrix](TEST_MATRIX.md).

## Hosted console and optional Home Assistant

Follow the [hosted implementation plan](docs/hosted.md) alongside the Android milestones. Default to the standalone parent console with one $19.99 annual household plan and instant prorated cancellation. Preserve the free self-hosted path and make HA linking optional for hosted households. The current local preview simulates billing.

Hosted staging now supports Everyday assignments and shared overrides across Contacts, Messages, Required Apps, Background Apps, Optional Apps, Calendars and Settings. The self-hosted dashboard now uses the same policy engine. Next, verify real-time transitions during sleep and permission loss and compare the parent preview with actual device behavior. Keep [managed pilot](docs/hosted.md#managed-emulator-pilot) results separate from physical and carrier acceptance.

Encrypted transfers work in both directions for supported settings in isolated households. See [hosted to HA](DEPLOYMENT.md#import-a-hosted-family-backup) and [HA to hosted](DEPLOYMENT.md#move-from-home-assistant-to-hosted-kids-phone). Weekly app breaks transfer as individual child schedules. Legacy texting rules, location settings, existing household reconciliation and physical recovery remain open.

## Deferred feature · Screen time

Keep the main setup focused on who can use the phone, who can text and which apps are available. Daily and per-app limits, foreground usage reports, extra-time requests and rewards are paused. Both current Android apps ignore saved quotas and require no Usage access. Opening hours, bedtime, weekly breaks, school zones, manual pauses, temporary approvals and parent session expiry still apply.

Reintroduce screen time as an optional feature with a single off switch, editable defaults and an explicit parent review before reactivating any saved limits. Test upgrades with old policies, overnight usage, reboot, background audio, parent sessions, missing permissions and mixed app versions before enabling it.

## Release gates

A milestone closes only when its exit evidence is recorded for a specific build. Work may advance on independent tracks while earlier gates remain open.

| Milestone | Engineering phases | Evidence needed to close |
| --- | --- | --- |
| 1. Functional foundation | 0–1 | Enroll two emulators from a running Home Assistant dashboard, deliver different policies and recover through offline unlock, reboot and revocation. Test both local and external addresses. |
| 2. Complete management | 2, 7 | A first-time administrator configures two siblings through ordinary controls. Demonstrate defaults, inheritance, permission boundaries, Companion health, requests, automations and audit history. |
| 3. Complete enforcement | 3–6 | Compare each requested rule against observed Android behavior, including expiry in other apps, blocked routes, communications, app lifecycle, DNS, VPN and recovery. Document unsupported controls per mode. |
| 4. Security hardening | 3–8 | Close privacy and recovery defects from independent review. Verify failed role grants, lost connectivity, key loss, permission changes, interrupted updates and rollback. |
| 5. Emulator acceptance | 0–8 | Repeat the supported scenarios from a clean environment on the minimum and current target API levels. Preserve sanitized results with build identities. |
| 6. Deployable test candidate | 8 | Rebuild and verify versioned artifacts, install the integration using the documented HACS path, install both apps, complete first run, then demonstrate update and restoration. |
| 7. Controlled Home Assistant deployment | 8–9 | Obtain explicit approval, verify a backup and restore procedure, deploy the approved build, and confirm dashboard, access controls, connectivity and rollback readiness. |
| 8. Dedicated phone pilot | 9 | Obtain approval for the spare device and complete [hardware acceptance](PHYSICAL_DEVICE_TESTING.md) for each intended mode and carrier. |
| 9. Production acceptance | 9 | Resolve critical issues, publish accurate support boundaries, obtain release and migration approval separately and verify the approved deployment in use. |

## Work that can proceed before hardware

1. Repeat the [interrupted upgrade drill](docs/validation.md#replace-both-apks-during-enrollment-and-repair) with storage pressure and power loss during commit. Emulator tests cover cancellation before commit and low-space readings during staging and on both sides of the approval claim. The credential test stops the agent between saving the primary and clearing the reserve. Repeat the simulated write failures under real storage pressure.
2. Repeat dashboard suspension and report change checks on physical mobile WebViews and during network handoffs. Extend app observations to distinguish delivery from applied policy at every enforcement boundary.
3. Combine the [secure keyguard test](docs/validation.md#secure-android-screen-lock-during-parent-access) with interrupted app updates. Repeat the local Contacts timeout test with signed-in calendars, email drafts and dialer edit paths. Check active sessions across app switches, role loss and process death. Extend the sampled foreground VPN withdrawal check to vendor devices and schedule boundaries. Repeat offline schedule exceptions without interrupting calling. Repeat the managed deep idle and secure screen lock test under vendor power management.
4. Verify Apple Music playback and available content restrictions with a test account. Verify child installation requests across store prompts and package visibility changes. Verify withdrawal and wake behavior on hardware after alarm revocation. Repeat the [offline expiry drill](docs/validation.md) under vendor power saving and repeated alarm quotas. Repeat revocation near expiry across different Android versions. API 36 emulators cover individual grants and two overlapping approvals expiring 20 seconds apart. Keep launch permission separate from package installation and apply existing time and school limits.
5. Validate application sources, filtering and network recovery using disposable applications and networks. Keep unsupported configurations visible to parents.
6. Extend the [Core configuration archive rehearsal](docs/validation.md#core-configuration-restore) to Supervisor, interrupted host restarts, remote storage and Companion recovery. Test storage faults on the deployment filesystem. The local process interruption test covers both sides of atomic replacement. Verify offline expiry under power saving and full device restart.
7. Repeat the open parent draft timeout test with vendor keyboards and notification mirrors. Repeat role loss and restart checks with delayed delivery and vendor permission groups. Repeat with one offline phone and check every child-visible surface after sync.
8. Build, install, upgrade and restore the exact candidate in isolation. Repeat setup from the written instructions with no existing developer state.

A missing handset delays carrier, OEM and field checks. It does not delay dashboard work, emulator coverage, automation, packaging or recovery rehearsals.
