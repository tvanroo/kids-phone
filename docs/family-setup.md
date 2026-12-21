# Setting up a family phone in staging

Start with one test phone and a parent in Home Assistant. A family can use Kids Phone without a Workspace domain. Keep the phone with a parent during testing.

1. Choose a child and pair the phone from Family. This QR connects the Agent to Home Assistant. It cannot grant Android Device Owner privileges.
2. Check the Family card. Ordinary installation lets kids leave the launcher. A supervised test of a fully managed phone requires separate [provisioning](https://developer.android.com/work/dpc/dedicated-devices), usually during initial setup. Confirm a supported path for the device before resetting it.
3. Use Phone details to review the active policy, default launcher, SMS role and permissions. Google Messages and Kids Phone cannot both be the default SMS app. Test SMS separately from kiosk lock. A companion app's SMS permission does not demonstrate filtering or RCS support.
4. On a managed test phone try Home, Back, Recents, notifications, links and Settings. Check calling, approved apps, rejected texts and hidden notifications. Repeat offline and after reboot. Test parent recovery and automatic relocking. Stop if any escape or recovery check fails. A recent report describes one point in time.

## Optional Google account

In Family, select Accounts for the paired phone. Check the account provider's supervision and enrollment rules first. Workspace administrators should verify organizational unit settings. A directory group alone cannot enroll phones in Kids Phone.

Send a setup request and review it on the same phone in parent mode within 15 minutes. Complete sign-in directly with Android. Stop if asked to enroll with an unexpected manager. Removal opens Android settings for the parent to select the account. Confirm the result on the phone. The dashboard records parent confirmation and cannot independently verify sign-in. An installed management app alone does not prove ownership.

Sharing visible accounts is optional. Android may omit accounts. A temporary snapshot can contain email addresses and may survive in backups. App restrictions cannot distinguish individual accounts within an allowed app. Companion permission checks do not start a sharing session.

## Optional hosted transport proposal

Keep direct connections available. A parent could opt into a hosted connection when the phone needs to reach Home Assistant away from home. Each household would initiate an outbound connection with a separate identity. Limit forwarding to paired Kids Phone traffic. Never forward arbitrary Home Assistant requests.

Home Assistant authorizes changes. The phone must authenticate the household endpoint end to end and enforce the last approved policy offline. A relay must have no authority to approve contacts, unlock a device or issue policies. Exclude message bodies, addresses, location, credentials and payloads from service logs. Test cross-household isolation, replay rejection, revocation, network loss and recovery before rollout.

This transport is a proposal. It grants no Android privileges. Google's [management API](https://developers.google.com/android/management/introduction) uses Android Device Policy as its sole controller. Assess [eligibility](https://developers.google.com/android/management/permissible-usage) and test a separate enforcement design before considering that path.
