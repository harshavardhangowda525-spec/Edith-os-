# Business integrations

## Infinity Lead OS / Client CRM / ORBIT AI
Each system is connected by **base URL + API key** in Settings > Business integrations.
The app calls:

```
GET {baseUrl}/edith/v1/summary
Authorization: Bearer <api key>
Accept: application/json
```

Response (all arrays optional, times are Unix milliseconds):

```json
{
  "followUps":  [{"client": "...", "action": "...", "dueAt": 0, "urgent": false, "done": false}],
  "enquiries":  [{"name": "...", "summary": "...", "receivedAt": 0, "source": "..."}],
  "proposals":  [{"client": "...", "title": "...", "status": "Sent", "value": "..."}],
  "tasks":      [{"client": "...", "title": "...", "dueAt": 0}],
  "meetings":   [{"title": "...", "startAt": 0, "endAt": 0, "location": "...", "isMeet": true}],
  "priorities": ["..."]
}
```

This endpoint does **not exist yet** in those products - implementing it there is a blocker owned by the
Infinity Web & Apps backend. Until then each source shows "Not connected" and no data is invented.
`python3 -m edith_sim.mock_integration` (in `simulator/`) serves clearly labelled SAMPLE data for testing.

Keys are stored encrypted (Android Keystore). Use HTTPS for anything beyond the local network.

## Google Calendar
Read from the phone's calendar provider (events synced by the Google Calendar app) with `READ_CALENDAR`.
No Google API key needed. Meet links are detected from location/description.

## Gmail
Not implemented in V1: reading Gmail requires Google OAuth verification. Gmail previews arrive through
notification sync (subject/sender as Android exposes them), never full inbox history.
