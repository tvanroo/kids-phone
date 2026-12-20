# Development validation

This record covers one disposable Android API 36 emulator and synthetic data. It establishes individual behaviors only. The build remains unsuitable for a child’s phone.

| Check | Observation |
| --- | --- |
| Build | Agent and launcher debug APKs and agent instrumentation APK built. Three JVM tests covered approval changes, parent expiry and budget boundaries. |
| Device roles | The emulator granted the SMS and Home roles. Its development provisioning command accepted the agent as Device Owner. This provides no evidence of production enrollment eligibility. |
| Offline access | The initial test set and verified a generated PIN, ended the session and rejected an older policy. A later test exercised device-proof storage and rejection of a mismatched device ID. |
| SMS | The emulator stored two synthetic inbound messages with read and seen flags. The approved text appeared in kids mode. Parent mode showed both texts. After approving the other sender, a new text appeared while the old one stayed hidden. |
| Session timeout | On the final launcher build the one-minute emulator parent session showed lock task state NONE. At expiry the launcher displayed kids mode and Android reported LOCKED. |
| Startup | Early builds briefly presented the stock launcher before entering lock task mode. A persistent Home assignment alone still showed that gap. With direct boot support and automatic lock task entry, the first sample after reboot and dismissal of the emulator keyguard showed Kids Phone locked. Polling cannot rule out shorter gaps. |
| Home Assistant | The integration registration test exercised initial administrator claim, child creation, QR rendering and rejection of missing device credentials. HTTP and panel registration used test doubles. An isolated local server responded, without a real household or device pairing. |
| Repository | Tests rejected prohibited content in staged files and in an intermediate outgoing commit. The commit message hook also rejected an identity without a GitHub noreply address. |

## Remaining acceptance work

* Repeat enrollment and QR pairing over trusted HTTPS with two disposable phones. Verify the full panel, user permissions, expired approvals, revocation and recovery when the server is unavailable.
* Measure the first visible screen on cold boot, after OS updates and with a secure keyguard. Confirm policy and SMS delivery before first unlock. Check the dialer, incoming calls, system notices and emergency access under supervision without placing test calls to emergency services.
* Verify expiry while another app is foregrounded, process death, time changes and loss of Home or SMS roles. Check notifications, badges, share sheets, Bluetooth, wearables and other apps with SMS access.
* Before any family pilot, test the remaining enforcement features and the complete recovery procedure on a dedicated spare device. Keep ordinary installation clearly identified as limited.
