# Setting up a family phone in staging

> **Terminology note:** User-facing Family Phone screens call kiosk lock **Child Lock**, the kid home screen **Kid Mode**, and policy/quarantine features **Schedules & Apps** and **Blocked until approved**.

Start with one test phone and a parent in Home Assistant. A family can use Kids Phone without a Workspace domain. Keep the phone with a parent during testing.

1. Choose a child and pair the phone from Family. This QR connects the Agent to Home Assistant. It cannot grant Android Device Owner privileges.
2. Check the Family card. Ordinary installation lets kids leave the launcher. A supervised test of a fully managed phone requires separate [provisioning](https://developer.android.com/work/dpc/dedicated-devices), usually during initial setup. Confirm a supported path for the device before resetting it.
3. Use Phone details to review the active policy, default launcher, SMS role and permissions. Google Messages and Kids Phone cannot both be the default SMS app. Test SMS separately from kiosk lock. A companion app's SMS permission does not demonstrate filtering or RCS support.
4. On a managed test phone try Home, Back, Recents, notifications, links and Settings. Check calling, approved apps, rejected texts and hidden notifications. Repeat offline and after reboot. Test parent recovery and automatic relocking. Stop if any escape or recovery check fails. A recent report describes one point in time.

## Phone policies in Home Assistant

Open **Kids Phone → Phone policies**. The editor requires the manage, profiles, contacts and devices permissions together. An existing child keeps their original settings until a parent saves assignments.

1. In **Everyday & overrides**, select **Assign policies** for one child. Pick one policy per type. Contacts determines who can exchange messages. Messages determines how. Existing texting restrictions can still narrow access.
2. Choose Required, Required Background and Optional lists separately. If an app appears twice, Background wins, then Required, then Optional. Open **Phone policies → Family → App status** to review the last phone observations. Check any warning on the phone before handoff. App reports expire after 15 minutes and after policy edits. Verify the installation and permissions on the phone. The Home Assistant app picker searches built-in and saved listings locally. Pasting a Play link adds a package choice without uploading it to a catalog.
3. Select a calendar policy and child settings. Leaving these unassigned hides calendars and locks the curated controls. Save assignments.
4. To add school hours, open **Schedules → Use School**, review the weekdays and local times, then save. Return to **Assign policies → School**, enable the period and override only the types that should change. One matching period wins by highest priority. Unchanged types inherit Everyday.
5. Check the reported period and app states after the phone syncs. An older Agent may ignore the schedule. Treat missing or outdated reports as unverified. Check behavior on the phone before handoff.

**Use original settings** removes the child's shared assignments. Review the original profile first because this can restore broader access, including locally synced calendars.

## Optional Google account

In Family, select Accounts for the paired phone. Check the account provider's supervision and enrollment rules first. Workspace administrators should verify organizational unit settings. A directory group alone cannot enroll phones in Kids Phone.

Send a setup request and review it on the same phone in parent mode within 15 minutes. Complete sign-in directly with Android. Stop if asked to enroll with an unexpected manager. Removal opens Android settings for the parent to select the account. Confirm the result on the phone. The dashboard records parent confirmation and cannot independently verify sign-in. An installed management app alone does not prove ownership.

Sharing visible accounts is optional. Android may omit accounts. A temporary snapshot can contain email addresses and may survive in backups. App restrictions cannot distinguish individual accounts within an allowed app. Companion permission checks do not start a sharing session.

## Optional hosted transport proposal

Keep direct connections available. A parent could opt into a hosted connection when the phone needs to reach Home Assistant away from home. Each household would initiate an outbound connection with a separate identity. Limit forwarding to paired Kids Phone traffic. Never forward arbitrary Home Assistant requests.

Home Assistant authorizes changes. The phone must authenticate the household endpoint end to end and enforce the last approved policy offline. A relay must have no authority to approve contacts, unlock a device or issue policies. Exclude message bodies, addresses, location, credentials and payloads from service logs. Test cross-household isolation, replay rejection, revocation, network loss and recovery before rollout.

This transport is a proposal. It grants no Android privileges. Google's [management API](https://developers.google.com/android/management/introduction) uses Android Device Policy as its sole controller. Assess [eligibility](https://developers.google.com/android/management/permissible-usage) and test a separate enforcement design before considering that path.
