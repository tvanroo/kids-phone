# Request notifications in Home Assistant

Request events are off by default. They can alert a parent that the Kids Phone panel needs attention. They never authorize an action.

## Set up a test reminder

1. Sign in as a designated Kids Phone user with both **manage** and **unlock** permissions.
2. In Kids Phone, open **Request notifications**, select **On** under **Send request events**, then choose **Save event preference**. This applies to the entire household. Reviewing installation requests also requires **profiles**, **devices** and **updates**. Reviewing temporary app access and schedule exceptions also requires **profiles**. Reviewing temporary texting requests requires both **profiles** and **contacts** in addition to the two permissions above.
3. Create a Home Assistant automation and paste the YAML below in its YAML editor. It starts disabled. Enable it for the test.
4. From a paired test phone, request a schedule exception, an installation, temporary app access, temporary texting or parent access. Check for a single reminder, then refresh the Kids Phone panel to review the request. Checking the phone again while the request is pending should leave one reminder.
5. Turn off request events in the panel and disable the test automation. Dismiss the reminder separately.

```yaml
alias: Kids Phone review reminder
initial_state: false
triggers:
  - trigger: event
    event_type: kids_phone_request_pending
actions:
  - action: persistent_notification.create
    data:
      notification_id: kids_phone_review
      title: Kids Phone
      message: Open Kids Phone to review pending requests.
mode: single
```

The fixed notification ID keeps one reminder visible. The automation switches off after each Home Assistant restart because of `initial_state: false`. Remove that line to let Home Assistant remember your choice. See the [event trigger](https://www.home-assistant.io/docs/automation/trigger/), [automation settings](https://www.home-assistant.io/docs/automation/yaml/) and [persistent notification](https://www.home-assistant.io/integrations/persistent_notification/) documentation.

## Privacy and delivery

The event data contains one field named `kind`. Its value is `time`, `schedule`, `app`, `install`, `contact` or `unlock`. The event omits phone numbers, names, identifiers, message contents, coordinates and approval credentials. Home Assistant listeners and traces may still reveal the request type and timing. Persistent notifications may be visible to others. Keep this option off if sharing that information is inappropriate.

Only new pending requests from authenticated, confirmed phones trigger events. The integration verifies the household write before publishing, skips existing requests and retains a per-phone request digest for a day to suppress repeat alerts after pruning. An interrupted delivery can be missed. The panel is the authoritative review queue. Other event publishers can imitate a reminder, so never treat it as proof of a request or use it to approve one.

## Pause optional apps at bedtime

1. A parent with **manage**, **profiles** and **devices** opens the child's **Automation pause** section. If the child has a school zone, the parent also needs location and native zone read access.
2. Choose one allowed or requestable app, or all optional apps. The default duration is 15 minutes, adjustable from 1 to 60. Confirm **Enable automation pause**. This is off for every child until authorized.
3. Copy the action shown under the rule into the example below, replacing the entire action including the example ID. Choose a time in the Home Assistant server's time zone. Test the action on a disposable household before enabling the automation.

```yaml
alias: Kids Phone bedtime pause
initial_state: false
triggers:
  - trigger: time
    at: "19:30:00"
actions:
  - action: kids_phone.pause_apps
    data:
      rule: "replace_with_rule_id_from_panel"
mode: single
```

4. Run the automation, sync the phone and sync once more to report the pause. Use **Refresh status**. Check the app itself. **Stop current pause** ends only this pause on the next sync. **Disable automation pause** also retires the rule. Neither option grants access through another restriction.

An approved automation can start one pause per child every 24 hours. Duplicate triggers, restarts, stopping, disabling and replacing a rule do not reset that wait. The timer starts on Home Assistant. A phone that stays offline can miss it entirely. Once received, a pause expires locally. Calls and approved texting remain available. Ordinary installations limit launcher shortcuts. Update both Android packages before testing.

The rule ID selects one saved action. It can appear in Home Assistant configuration, logs or traces. Any unattended automation with this ID can invoke that action. Protect automation editing and triggering accordingly. Calls with a user identity also require current parental access. No service accepts an arbitrary package, duration, unlock, profile change or request decision. Saving a new rule rotates the ID. A household policy revision makes existing rules stale, so review each one and replace its ID in YAML. The example starts disabled after every restart.

## Switch profiles on low battery

This optional action assigns a **persistent** profile to one child. All of that child's phones receive the new setting on sync. Returning to the old profile is a separate change. Start with a disposable household and a profile copy with shorter daily hours. Keep the original available for recovery.

1. Sign in as a parent with all seven Kids Phone permissions and native read access to the relevant Home Assistant zones. Save any pending edits. Under the child, open **Profile automation**, select **Target profile** and choose **Preview switch**.
2. Review the effective settings, including the child's saved overrides. Only unchanged settings, lower shared daily minutes, later starts or an earlier end can qualify for automatic activation. Other effects, including a different DNS host, require a second approval after triggering. A conflicting household request, automation or installation approval can also require review.
3. Choose **Arm switch**. Copy the action into a trusted Home Assistant automation. Replace the example action including its ID, and select the actual battery level sensor from Companion. Anyone who can run the unattended action using its ID can trigger this one switch. Protect access to traces, editing and triggering.

```yaml
alias: Kids Phone low battery profile
initial_state: false
triggers:
  - trigger: numeric_state
    entity_id: sensor.example_battery_level
    below: 15
actions:
  - action: kids_phone.activate_profile
    data:
      rule: "replace_with_rule_id_from_panel"
mode: single
```

4. The example starts disabled. Use **Run actions** to test, or enable it before the sensor crosses below 15 percent. Trigger within 24 hours. Repeated triggers cannot extend a review or apply the change twice.
5. Choose **Refresh status**. If **Pending approval** appears, review every change and choose **Approve switch** or **Cancel switch** within 15 minutes. Check the household counts, including running pauses. If another rule changes during review, refresh and review again within the original deadline. If counts are restricted, have a parent with access to the affected zones review the switch. No part of a pending change applies before approval. A switch saves a new household revision, retiring automation rules, temporary scoped grants and outstanding package approvals across the household. A parent can cancel an armed rule before it runs.
6. Sync each phone twice and refresh the dashboard. A matching report confirms the cached revision. Check the actual restrictions separately, especially DNS, VPN and kiosk settings requiring on-device preparation. Offline phones retain their previous settings until sync. To undo a saved switch, select the previous profile in the child editor and save, then sync again.

Rearm with a new ID after use, expiration or a policy revision. Review zone availability and permissions if a profile is missing. If a target conflicts with the child's overrides, correct those settings before arming.
