# Supervised phone acceptance

**No physical phone has been accepted at this baseline.** This guide is for an adult testing a dedicated spare after the emulator and recovery gates pass. Obtain explicit permission before any real-device changes. A phone used for family communications must stay out of the pilot.

## Select the lab equipment

- Consider an unlocked Pixel 8a or Pixel 9a with current security updates for a first run, then an OEM model matching the intended household. These are test candidates. Check [Google's update policy](https://support.google.com/pixelphone/answer/4457705?hl=en), current carrier support and exact software build before acquisition. No model is certified here.
- Start with Android 16, API 36, to compare with emulator results. Test the intended current OS separately. The minimum build target is Android 12, API 31. Keep old or unsupported builds isolated from personal accounts and production data.
- Use a dedicated test SIM or eSIM with voice, inbound and outbound SMS, mobile data and carrier-supported voice service. Use three consenting test endpoints for the family list, child list and unapproved sender. Add dual SIM, MMS, RCS, roaming and Wi-Fi calling runs only for capabilities being evaluated. Check costs first.
- Prepare an independent working phone, two test Wi-Fi networks, local and external HTTPS access to the isolated server, and a separate administrator workstation. Use disposable test users, synthetic contacts and calendar entries, and a test household. Keep location data and all account details private.

## Before installation

1. Save the lab device's original default Home, dialer, SMS, network settings and ownership state in a private test record. Verify a recoverable backup. Stop if the device is already managed, has irreplaceable data or lacks an approved restoration path.
2. Verify both candidate APKs against the approved version, digest and signing identity. Reject mixed signers, test instrumentation, unapproved artifacts or an unidentified source. Keep a compatible signed repair build available. Verify restoration of the isolated Home Assistant backup before starting.
3. **Ordinary mode** uses the Android package installer for the agent and then launcher. Grant only the permissions required for the selected test and close any temporary installation permission afterward. Verify the agent explicitly labels the phone as limited.
4. **Device Owner mode** requires a separately validated provisioning method and explicit device authorization. The emulator command is insufficient evidence. Check [Android Enterprise controller eligibility](https://support.google.com/work/android/answer/16694822?hl=en). Until eligibility, enrollment and recovery are demonstrated for this build, mark this track blocked and continue ordinary testing. Do not reset the phone to try an unverified method. The household pairing QR below does not provision Android ownership.

## Pairing and first run

1. On the isolated Home Assistant instance, add **Kids Phone** through Integrations. Open the sidebar panel and choose **Designate me as first parent** with the designated test administrator. Verify an unrelated user cannot take ownership.
2. Add a test child using **Young Kids**. Save one approved family number and one child-specific test number in international format. Leave the third test sender unapproved. Use one installed, nonessential test app for schedule checks.
3. In the agent, set and confirm a unique 8–16 digit recovery PIN privately. Use **Unlock offline** to verify it. End the session, disconnect the network and repeat. Stop if recovery fails. Reconnect before pairing.
4. Select **Pair phone** in the child panel after entering the trusted HTTPS addresses. Select **Scan Home Assistant QR** on the unlocked agent and permit camera access during use. Scan the fresh QR privately. Refresh the panel, verify the intended child, select **Confirm phone** and enter the eight characters shown by the agent. Reject any mismatch. Select **Sync now** and compare the phone's reported revision after a subsequent check-in.
5. In parent mode open the launcher. Use **Set home app**, then **Messages** to request the SMS role. Open **Contacts** and **Calendar** and grant read access for these tests. Use **Set up app usage access** for timed shortcuts. Enable precise location only for a configured school-zone test. Verify each denied permission produces an honest limited state.
6. For a separately authorized managed pilot, verify the dialer, offline recovery and app list first. Check Alarms & reminders for the agent. Test the available and denied cases, including the effect of revoking access. Use **Prepare test kiosk**, return to kids mode and verify actual [Android lock task state](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode). Test network changes separately after recovery succeeds. Never assume role selection proves enforcement.

## Acceptance runs

Run each relevant [matrix scenario](TEST_MATRIX.md) in both installation modes. Document any unsupported case. An ordinary installation remains limited even when all its intended checks pass.

| Run | Action | Pass condition |
| --- | --- | --- |
| Calling | Call consenting test lines, including an unlisted one, then receive calls during a budget pause and server outage. Inspect the emergency dialer entry point without dialing an emergency number. | Calls and incoming controls work throughout. Emergency UI remains reachable. Real emergency routing remains unverified. |
| Message privacy | Receive approved and unapproved texts. Check sounds, vibration, badges, lock screen, car and wearable previews. Review in parent mode, approve the sender and send a new text. Try an unapproved outbound message to a test line. | Only approved-period texts appear to children. Hidden history remains available to the parent. No hidden alert or unapproved outbound delivery occurs. |
| Session and reboot | Expire parent access in settings and another app, reboot during approval and start offline. | No inherited grant, no exposed stock launcher in managed mode and no private content after expiry. Offline recovery remains available. |
| Accounts and apps | Sync test contacts and events. Edit in parent mode, allow one app, revoke it and inspect links, recent tasks and notifications. | Child views remain read-only. Mail and blocked apps stay inaccessible. Supported music settings match what the parent sees. |
| Request installation | Request a verified free test app. Decline, wait through cooldown and approve a new request. Open the Play listing from parent mode. Repeat with a separately verified local file. Let approval expire before and during an Android prompt. | Only the selected phone offers the reviewed package. No child store access, no automatic submission, no shortcut or kiosk entry after installation. Record whether outstanding system prompts survive expiry and retain adult control throughout. |
| Temporary app | Prepare an Ask app, approve one minute, disconnect management and keep the app open. Repeat with the screen asleep and with a school pause. Change Ask to Allow without preparing again. | Only an approved eligible app opens. No school or budget bypass. Kiosk stays locked at expiry. Permanent access requires preparation again. |
| Temporary texting | Use a consenting test number. Send a synthetic text before approval. Verify silence and parent retention. Approve for one minute on one phone. Verify two-way SMS and sibling isolation. Disconnect management while keeping cellular SMS. Verify offline expiry, including an open thread. Reapprove and check watches, lock screen, notification history and alternate reply actions. | No earlier messages surface. Only the approved phone has two-way access during the grant. |
| Schedule exception | During a weekly break, approve one minute, open an optional app and disconnect both management routes. Record lock task and foreground activity during expiry. Repeat during an ordinary test call and with exhausted minutes. | The phone removes the app, keeps the dialer, never enters parent mode and exposes no unrestricted screen. Reject a handoff if lock task drops, even briefly, until reviewed. |
| Time and location | Run a short limit, lock playback, cross a test zone offline and revoke location permission. | Only active foreground time counts. Expiry is enforced while running. Uncertain location restores the normal schedule without granting extra time. |
| Network | Test both origins independently, switch networks, disconnect the managed VPN and interrupt DNS. | Filtering is observable, general traffic stays blocked under lockdown, approved management can recover and no unauthorized path works. |
| Paired upgrade | With a verified backup, approve a higher-code pair. Update during a timed parent session. Watch the screen through process replacement and check both versions after sync and reboot. | Both versions match, parent mode closes, lock task and safeguards return, and no unrestricted surface appears. Record any gap as a failure. |
| Companion and recovery | Stop Companion independently from agent sync, test a restricted guardian and rehearse upgrade failure. | Distinct stale warnings, no unauthorized tracking access, recoverable apps and preserved restrictions. |

## Stop and recover

Stop immediately for failed calling, lost recovery, disclosure of private information, unexpected access or an unrecoverable update. Keep the independent phone available. Isolate the test device and retain only a private incident record.

1. Use **Parent access** and **Unlock offline**. If the PIN fails, stop changes and use the previously verified recovery path. Do not repeatedly guess, clear application data or factory-reset the phone.
2. If network restrictions were applied, select **Restore network settings** and verify connectivity. If a test kiosk was configured, select **Release test kiosk**. Confirm the prior Home and SMS defaults are available and restore them through Android settings.
3. Verify the original dialer, test SMS reception and connectivity. In the panel use **Revoke access** for the matching test record. Confirm sync is denied and other test phones still function. Revocation does not remove local policy, local data or Device Owner status.
4. Keep managed devices in the lab until full authorized unenrollment is verified. Use the preapproved signed repair and server restore procedure for update failures. Never assume a package downgrade or uninstall can remove management.
5. Record the result for each build, mode and test ID. Withhold production approval on any unresolved safety or privacy failure. Device testing, publishing a release and migrating a family device are separate decisions.
