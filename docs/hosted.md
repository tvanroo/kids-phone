# Kids Phone by Mac Relay

The default path for a new family is the hosted console. No Mac, Home Assistant (HA), Workspace account or home network setup is required. Self-hosting on HA remains free. Cloud families can optionally link HA under Integrations. Use one policy model, permission vocabulary, Android contract and family workflow across both editions.

## Service promise

- One household subscription at **US$19.99 annually**, with all features and no per-child, per-phone or additional parent charges. No monthly checkout or paid safety upgrades.
- Start a 30-day full trial without a card. Notify parents before expiry. Never convert automatically. Clearly disclose when accepting the paid plan ends the trial.
- Remind the payer 14 days and 48 hours before renewal. Include amount, date and a direct link. Turning renewal off keeps the full paid term. Send receipts and support self-service payment updates.
- Show the current refund before confirmation. One confirmation immediately ends cloud service and initiates a refund to the original payment method. No survey, retention flow, support ticket, cooldown, fee or minimum balance. Target under 30 seconds. Show submission and settlement separately.
- Use actual paid UTC period boundaries. Within the first 24 hours of purchase or 72 hours after a renewal, return the full remaining charge. Otherwise multiply paid service cents by unused seconds, divide by period seconds, round up to a cent and deduct prior credits once. Never exceed the outstanding refundable amount. At expiry no unused time remains. Handle duplicate payments automatically.
- Billing never controls Android lockdown, emergency calling, saved restrictions or local parent recovery. Preserve local administration and provide export and a tested self-hosting migration path before taking payments. Deletion must cancel and settle outstanding refunds. Keep financial records separate from family content.
- No ads, sale of family data or AI access through the brand's existing connectors. Keep promotions off children's devices.

## Implementation sequence and release gates

| Track | Deliverable | Required evidence |
| --- | --- | --- |
| H1 · Local preview | Independent browser console, shared profile and contact engine, annual checkout simulation, activity journal, cancellation and export | Two isolated households, concurrent retries, expired trials, exact cents, renewal windows, responsive browser tests |
| H2 · Account service | Real parent authentication, recovery, invitations, roles, payer permission, scoped sessions, storage and backups | Verify isolation across families and revoked parents, secure deletion, restoration and independent security review |
| H3 · Management parity | Shared contacts, approvals, apps, schedules, phone pairing, protection status and optional native location | Two emulators on separate households, pending vs applied revisions, parent recovery and offline tests. Complete Android hardware gates separately |
| H4 · Connectivity | Isolated Cloud Bridge transport and optional HA link with revocable grants | Test with no Mac or HA, then link and unlink HA. Verify wrong-household rejection, offline reconnection, replay handling and no private payload logs |
| H5 · Payment sandbox | Annual price allowlist, authenticated checkout, verified provider events, durable cancellation and refund jobs, reminder delivery, receipts and reconciliation | Test duplicate and reordered events, stale quotes, cancellation racing renewal, failed payments, prior credits, refund retries and processor downtime. Never enable monthly checkout or require manual approval |
| H6 · Exit and launch | Encrypted portable export, import, local management, subscription recovery and self-service deletion | Demonstrate migration both ways without weakening restrictions, cancellation without a connected phone, failed refund recovery and deletion. Verify support load and household costs before launch |

H2 has a local staging implementation. Production gates remain open for H2–H6. Cloud is authoritative for a hosted household. HA is authoritative for a self-hosted household. Never let both write independently. Keep billing out of the phone policy schema. Reuse deployment and subscription infrastructure only through separately scoped service identities and product rules.

## Run the local staging console

From the repository root, run `python3 -m hosted.preview` and open the printed loopback address. Use fictional data only. Create a synthetic parent username and a disposable passphrase of at least 15 characters. Store the recovery code privately. A reset rotates it and ends previous sessions. In Parents, invite a second username with a 24-hour single-use code. Use a separate browser context to join. Viewers can read family and contacts. Parents can also edit both. The owner controls billing and access. Sessions last 12 hours. Stopping the process deletes the temporary database.

The preview uses simulated payments and reminder entries. It cannot charge, send email, enroll devices or connect to a real household. Local export contains only children and contact data in plain JSON. It is unsuitable for real data or cloud deployment. The existing HA distribution is unchanged.

Run `python3 -m pytest -q tests/test_hosted.py tests/test_identity.py`. With Playwright and Chromium available run `PYTHONPATH=. python3 tests/hosted_browser.py`. Set CHROME_BIN to a local Chrome executable when needed. Tests advance the clock on the server only.
