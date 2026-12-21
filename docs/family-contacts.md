# Family contacts preview

Use synthetic contacts on isolated test phones. Update both Android apps and Home Assistant, then sync. Choose **Contacts** at the top of Kids Phone, select a child and choose **Add contact**. Save a name, an international number starting with + and an optional postal address. Sharing with all children makes the complete entry visible to all of them. Group names are shared and membership is per child.

On the launcher, **Contacts** opens the Kids Phone directory in kids mode once the server supplies it. Parent mode retains the existing Android contacts view. **Add a friend** stores one unsent draft locally and retries on sync. Refresh the family dashboard and open **Contacts → Requests** to review new contacts. A request gives no SMS access. Review the number independently before granting access. Declining removes the pending entry on the next sync.

The existing family and individual number lists remain authoritative. Editing raw lists can remove contact metadata. Existing approvals can be named without changing their message history boundary. Offline phones retain their last synced address book and approvals. Recheck the phone after removing access. Household backups contain names, numbers and addresses. Keep backups private.

This preview does not change calling or Google account contacts. It does not establish kiosk containment or protect messages in other SMS apps.

## Texting policies

Choose **Policies** at the top of Kids Phone and select a child. Switching between **Contacts** and **Policies** keeps the same child selected. Parents need contacts, profiles and location permissions. The initial Everyday rule includes every approved number. Add a schedule or choose a location from the child's configured profile zones, set each direction independently, and choose **Use in preview**. Try a time and location, move rules up or down, then choose **Save texting policies**. A manual override takes precedence until its deadline. Automatic selection uses the first matching rule. The last rule always applies if none of the others match.

Group membership is additive within each direction. An individual selection or any selected group grants that direction. All approved contacts includes future approvals. Rules are specific to one child. A profile that disables sending or reading still takes precedence. Pending requests are excluded. The Messages picker lists eligible recipients. Incoming messages blocked at receipt remain hidden in kids mode even after a rule changes.

**Before enabling**, update both apps. Earlier versions receive an empty usable number list under an active plan. Custom policies disable legacy temporary contact grants for that child. Location rules use a recent, sufficiently accurate fix available to the Agent with background location permission. Missing location falls back to schedules. The preview describes automatic rules and does not prove the phone has synced, has reliable location, or holds the SMS role. Overrides use the phone clock. Review automatic time settings before testing.

## Isolated checks

Run `python tests/directory_home.py` with the test dependencies for a packaged Home Assistant smoke test. On a disposable, unpaired KidsPair emulator with the test APKs and SMS role, run the existing SMS role rehearsal first. Run Agent DirectoryFixture and then Launcher DirectoryAccessTest with the instrumentation argument `-e directoryTest disposable`. These checks use synthetic data and verify the authorization boundary without sending carrier messages.
