# Acceptance matrix

The baseline includes the current emulator and packaged integration runs. Requirement IDs refer to [implementation status](IMPLEMENTATION_STATUS.md). **Observed** means a specific behavior was seen in the indicated environment. **Partial** means the result leaves a material part of the scenario open. **Open** means no qualifying evidence is recorded here. Neither a test file nor a successful build proves runtime behavior.

## Evidence and gaps

| Test | IDs | Evidence | Acceptance still needed |
| --- | --- | --- | --- |
| T01 · Android build and roles | 01–03 | Partial · API 36 emulator accepted both packages, Home, SMS and development Device Owner setup. | Repeat on API 31 and current target. Verify default loss and distinguish ordinary installation from provisioned management. |
| T02 · Integration setup | 04, 10 | Observed · [isolated instance](tests/live_home.py) served the panel module, authenticated the parent, denied a guest, rendered QR and retained a child after restart. | Verify browser login and restoration from backup. |
| T03 · Pair and revoke | 05–07, 13 | Observed · [two-emulator test](tests/test_pairing.py) decodes a generated image, rejects reuse, applies distinct settings and preserves the revoked phone's local copy. | Test real camera, independent HTTPS origins, household isolation, interrupted setup and server outage during use. |
| T04 · Profile changes | 07–10 | Observed · [policy tests](tests/test_policy.py) cover inheritance, clearing app overrides, limited reads, stale revisions and permission checks. [Panel tests](tests/panel.cjs) use a simulated connection. | Exercise two browser sessions, preview, reset, migration and failed saves without overwriting a newer revision. |
| T05 · Accessible administration | 04, 08, 10 | Open | Complete claim, pairing, policy edit and approval with keyboard only, screen reader and enlarged text. Check focus and recoverable errors. |
| T06 · Unlock and recovery | 11–13 | Partial · A Device Owner emulator returned from Android Settings to a locked launcher on compressed expiry. OfflineTest and PairingTest exercise PIN recovery, rollback rejection, invalid boot count and one-time approval. A one-minute session returned the foreground launcher to lock task. | Repeat from another foreground app, after process death and with both endpoints unavailable. Verify retry limits and reboot before first unlock. |
| T07 · Calls | 14 | Open | Check dialer and incoming UI with ordinary contacts and unknown numbers under every schedule, offline and during network failure. Inspect emergency UI only. |
| T08 · SMS | 15–17 | Partial · [emulator observations](docs/validation.md) show a hidden inbound text retained for parent review, then excluded from a newly approved thread. RulesTest checks approval periods. | Test outbound rejection, delayed and multipart delivery, international normalization, role loss, overlapping lists, revoke and reapprove during an outage, mirrored notices and alternate inboxes. |
| T09 · Workspace | 18–19 | Open | Verify synchronized read-only lists, edits in parent mode, expiry during editing and no email content on child surfaces. |
| T10 · App management | 20–22, 31 | Partial · Owner emulator removed an app rule and withheld a later re-addition. Profile inheritance tested separately. | Verify installed app inventory, allow, hide, block, removal, approved Play and APK paths, signer rejection and music restrictions. Test external entry points. |
| T11 · Companion | 23, 34 | Open | Independently stop agent and Companion reports. Distinguish both failures, restrict location to authorized users and prevent child access to Companion. |
| T12 · Usage and schedules | 24–26 | Partial · ScreenTimeTest exercises synthetic lock, restart and midnight events. TimeLimitsTest checks permission denial, an individual cap and a closed launch window. | Confirm active expiry, simultaneous caps, duplicate grants, daylight saving transitions, timezone changes and background playback with real apps. |
| T13 · Local zones | 27 | Partial · Synthetic boundary reaches both emulators. Unit checks reject stale or uncertain fixes. | Test arrival and departure, offline operation and loss of location permission while keeping the ordinary budget intact. |
| T14 · Requests and automation | 28, 32 | Partial · Online unlock approval and replay refusal tested. | Exercise each supported child request, cooldown, duplicate event and denied operation. Automations must never independently grant administrative access. |
| T15 · DNS | 29 | Partial · NetworkTest verifies Device Owner parent gate, strict setting readback and recovery to automatic DNS. | Verify actual resolution on IPv4 and IPv6 across Wi-Fi and cellular, including an unavailable provider and network change. |
| T16 · VPN | 30 | Open | Demonstrate blocked ordinary traffic during tunnel loss, explicitly authorized management reachability, reconnect and local rollback. |
| T17 · Boot and restricted surfaces | 01, 12, 31 | Partial · First post-keyguard sample in the final recorded boot run was locked. Earlier runs briefly showed stock Home. | Inspect the entire boot sequence, OS upgrade, recent tasks, settings, notifications, share targets and user switching. Record any exposed interval. |
| T18 · Upgrade, observability and exit | 33–35 | Open | Verify exact signed artifacts, version drift, one-sided upgrade, repair, Home Assistant restore, revocation and full approved unenrollment. |
| T19 · Publication hygiene | All | Observed · [Git tests](tests/test_public_check.py) reject synthetic sensitive blobs, private commit identities and unsafe intermediate history. | Inspect final archives, signing identity, logs, CI permissions and outgoing history before every release. |

## Running and recording checks

Use the [build commands](README.md) and [emulator procedures](docs/validation.md). Run the opt-in pairing and network checks separately. A skipped test is unverified. Do not run instrumentation against personal devices. The [physical test guide](PHYSICAL_DEVICE_TESTING.md) defines the supervised checks.

For each run record the test ID, commit, integration and app versions, Android API level, installation mode, environment class, observed behavior and result. Record both the expected and actual policy revision. Mark a failure or missing prerequisite explicitly. Keep only sanitized summaries. Never publish device identifiers, phone numbers, request payloads, raw traces, coordinates, message content or credentials.
