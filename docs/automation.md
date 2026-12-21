# Request notifications in Home Assistant

Request events are off by default. They can alert a parent that the Kids Phone panel needs attention. They never authorize an action.

## Set up a test reminder

1. Sign in as a designated Kids Phone user with both **manage** and **unlock** permissions.
2. In Kids Phone, open **Request notifications**, select **On** under **Send request events**, then choose **Save event preference**. This applies to the entire household. Reviewing installation requests also requires **profiles**, **devices** and **updates**. Reviewing temporary app access and schedule exceptions also requires **profiles**. Reviewing temporary texting requests requires both **profiles** and **contacts** in addition to the two permissions above.
3. Create a Home Assistant automation and paste the YAML below in its YAML editor. It starts disabled. Enable it for the test.
4. From a paired test phone, request extra time, a schedule exception, an installation, temporary app access, temporary texting or parent access. Check for a single reminder, then refresh the Kids Phone panel to review the request. Checking the phone again while the request is pending should leave one reminder.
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
