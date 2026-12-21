# Family contacts preview

Use synthetic contacts on isolated test phones. Update both Android apps and Home Assistant, then sync. Choose **Contacts** at the top of Kids Phone, choose **Family list** for contacts shared with every child or select a child for personal additions, then choose **Add contact**. Save a name, a phone number and an optional postal address. Sharing with all children makes the complete entry visible to all of them. Group names are shared and membership is per child.

Each child sees their own additions plus the Family list. Editing a shared entry affects every child. To change group membership, select a child first. Texting rules still apply.

In **Family list → Home country**, check the suggestion from Home Assistant’s configured country or a majority of recognizable contact numbers. Save the country directly or save your first contact to accept the suggestion. The saved country stays fixed when you travel. Enter a local number with its area code or start with + for an international number. Check the formatted number before saving. Numbers are processed locally using libphonenumber-js and stored in international format. Changing the country leaves existing contacts intact.

**Find address** is optional. Type a street and town, then choose Find address to send the contents of that field to [Photon by komoot](https://github.com/komoot/photon#demo-server) from your browser. The provider can see the query and your IP address. No API key is needed. Choose a suggestion to fill the field, check house and unit numbers, then save. Suggestions use [OpenStreetMap](https://www.openstreetmap.org/copyright) data and are not postal verification. The public demo is for occasional use and can be unavailable. For private addresses, enter them manually without using Find address.

On the launcher, **Contacts** opens the Kids Phone directory in kids mode once the server supplies it. Parent mode retains the existing Android contacts view. After **Sync contacts**, **Add a friend** accepts local numbers using the saved family country or Home Assistant’s configured country. If neither is set, the phone uses a majority of recognizable approved numbers on that phone. Without a clear default, use + and the country code. Travel and SIM changes do not change the default. Check the international preview before choosing **Save and ask a parent**. The phone stores one unsent draft locally and retries on sync. Refresh the family dashboard and open **Contacts → child → Requests** to review new contacts. A request gives no SMS access. Review the number independently before granting access. Declining removes the pending entry on the next sync.

The existing family and individual number lists remain authoritative. Editing raw lists can remove contact metadata. Existing approvals can be named without changing their message history boundary. Offline phones retain their last synced address book and approvals. Recheck the phone after removing access. Household backups contain names, numbers and addresses. Keep backups private.

This preview does not change calling or Google account contacts. It does not establish kiosk containment or protect messages in other SMS apps.

## Texting policies

Choose **Policies** at the top of Kids Phone and select a child. Switching between **Contacts** and **Policies** keeps the same child selected. Parents need contacts, profiles and location permissions. The initial Everyday rule includes every approved number. Add a schedule or choose a location from the child's configured profile zones, set each direction independently, and choose **Use in preview**. Try a time and location, move rules up or down, then choose **Save texting policies**. A manual override takes precedence until its deadline. Automatic selection uses the first matching rule. The last rule always applies if none of the others match.

Group membership is additive within each direction. An individual selection or any selected group grants that direction. All approved contacts includes future approvals. Rules are specific to one child. A profile that disables sending or reading still takes precedence. Pending requests are excluded. The Messages picker lists eligible recipients. Incoming messages blocked at receipt remain hidden in kids mode even after a rule changes.

**Before enabling**, update both apps. Earlier versions receive an empty usable number list under an active plan. Custom policies disable legacy temporary contact grants for that child. Location rules use a recent, sufficiently accurate fix available to the Agent with background location permission. Missing location falls back to schedules. The preview describes automatic rules and does not prove the phone has synced, has reliable location, or holds the SMS role. Overrides use the phone clock. Review automatic time settings before testing.

## Isolated checks

Run `python tests/directory_home.py` with the test dependencies for a packaged Home Assistant smoke test. On a disposable, unpaired KidsPair emulator with the test APKs and SMS role, run the existing SMS role rehearsal first. Run Agent DirectoryFixture and then Launcher DirectoryAccessTest with the instrumentation argument `-e directoryTest disposable`. These checks use synthetic data and verify the authorization boundary without sending carrier messages.
