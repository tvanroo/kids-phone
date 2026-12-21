# Parent-assisted local APK installation

Use a disposable test phone and an isolated household. This workflow handles a single Android package file supplied by a parent. Neither Home Assistant nor Kids Phone downloads a file from an arbitrary URL. Split APKs, bundles, signer changes, multiple signers, downgrades and Kids Phone platform updates are outside this workflow.

Check [available storage](platform-updates.md#check-available-storage) before installing. Allow for a cache copy and an installer copy of the approved APK plus working space. If storage runs low, free space without removing Kids Phone data. Sync and check both the installation request and the exact APK approval before retrying.

## Review the exact artifact

1. Choose a publisher you trust and get the APK directly from that publisher. For a GitHub release, confirm the project, publisher and release independently. Stop if you cannot independently establish the signing certificate fingerprint, expected file digest and version code. A checksum copied from the same untrusted file is insufficient.
2. Use the Android build tools to inspect the file. Compare the results with the publisher's evidence. Stop if verification fails or anything differs.

```sh
tools="$ANDROID_HOME/build-tools/37.0.0"
"$tools/apksigner" verify --print-certs "$APK"
"$tools/aapt2" dump badging "$APK" | head -1
shasum -a 256 "$APK"
```

For a [child-initiated installation](../README.md#installation-requests), keep the package set to **Request installation** instead of changing it to Hide. Approve the request on the intended phone first, then complete steps 4–6 with **unlock** in addition to the four listed permissions. The file approval is tied to that request. A new request for the same package needs a fresh file approval.

3. In the household dashboard, set the exact package ID to **Hide** in the child's effective profile and save. Review child overrides. This keeps the app out of the launcher's shortcut list and the optional kiosk allowlist. It does not disable background execution. Use **Block** separately if suspension is needed after installation.
4. Sign in with **manage**, **profiles**, **devices** and **updates**. Expand **Approve a local APK** on the intended confirmed phone. Choose the hidden package and enter the numeric Android version code, the file SHA-256 and the signer certificate SHA-256. Use 64 lowercase hexadecimal characters for each fingerprint. Review the device and both fingerprints before confirming.
5. Transfer the verified file to the test phone using a method you control. The file size limit is 256 MiB. Enter a parent session, sync the agent, choose **Select approved APK** and select the file. Review the grant and choose **Verify and install**. Device Owner can install immediately. An ordinary installation requires Android permission to request installs and may prompt separately. Keep control of the phone until any prompt closes.
6. Check the submission status in parent mode and verify the package, version and publisher on the phone. Sync again. The panel shows observed app state. An approval disappearing means it was consumed, cancelled or expired. It does not certify installation. Only after verification, set **Allow**, sync and prepare the test kiosk again if access is appropriate.

## Cancellation, retries and recovery

The approval lasts up to 15 minutes and ends no later than the associated handoff. A policy revision, removal of the issuer's required permissions or device revocation invalidates it. Use **Cancel APK approval** before submission to withdraw it. A stale tab cannot cancel a newer approval. The phone must reach Home Assistant again after staging and before asking Android to install. Last-known offline configuration cannot authorize a new install.

Submission uses the grant once. A lost response or failed installation may require a new approval. Check the actual installed version before retrying. Do not assume cancelling in the panel can interrupt an Android installation already submitted. Dismiss any pending system prompt, restore a known-good policy and recheck the device. An app update can migrate or remove data. For recovery use a compatible publisher-signed repair version and an independently verified backup.

See [Android APK verification](https://developer.android.com/tools/apksigner), [package installation sessions](https://developer.android.com/reference/android/content/pm/PackageInstaller.Session) and [the project security notes](../SECURITY.md).
