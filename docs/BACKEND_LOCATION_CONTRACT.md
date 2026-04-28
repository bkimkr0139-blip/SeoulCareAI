# Backend contract — location-tracking feature

The Android app's `LocationMonitorService` posts GPS fixes to Base44 on a configurable cadence
(30–600 s, default 60 s) while the elder's location-consent toggle is on. The pieces below
need to exist on the Base44 side for the dashboard map + trace view to work.

## 1. `recordLocation` function

```
POST /api/apps/{appId}/functions/recordLocation
Authorization: Bearer <user JWT>
Content-Type: application/json
```

### Request body

```json
{
  "subject_id": "demo-subject",
  "lat": 37.5665,
  "lng": 126.978,
  "accuracy_m": 8.4,
  "recorded_at_ms": 1714276800000,
  "consent_at_ms": 1714276200000,
  "source": "gps",
  "battery_pct": 78,
  "speed_mps": 1.2
}
```

| field            | type   | required | notes                                                       |
| ---------------- | ------ | -------- | ----------------------------------------------------------- |
| `subject_id`     | string | ✓        | matches `Subject.id`                                        |
| `lat`            | number | ✓        | WGS-84                                                      |
| `lng`            | number | ✓        | WGS-84                                                      |
| `accuracy_m`     | number | ✓        | radius in meters; `-1` if provider didn't supply            |
| `recorded_at_ms` | number | ✓        | wall-clock ms at fix capture                                |
| `consent_at_ms`  | number | ✓        | when the elder last enabled consent — proves consent active |
| `source`         | string | ✓        | `"gps"` / `"network"` / `"fused"`                           |
| `battery_pct`    | number |          | 0–100 if available                                          |
| `speed_mps`      | number |          | only present if device reports speed                        |

### Response

```json
{ "ok": true, "id": "<LocationPing id>" }
```

Server should reject if `consent_at_ms == 0` (no active consent) or `subject_id` mismatches
the JWT's subject claim.

## 2. `LocationPing` entity

```
GET /api/apps/{appId}/entities/LocationPing?subject_id=...&from=...&to=...
```

Fields stored: same as request body, plus server-side `id`, `created_at`, and an audit
`auth_user_id` (who pushed it). Index on `(subject_id, recorded_at_ms desc)` so the dashboard
can pull the day's trace efficiently.

## 3. Guardian dashboard view (web)

Two views over `LocationPing` for a given `subject_id`:

- **Current** — most recent ping. Render as a pin on the map (Naver/Kakao/Google) with
  accuracy circle + age badge ("3분 전"). Refresh every 30 s.
- **Trace** — last 24 h of pings sorted by `recorded_at_ms`. Render as a polyline.
  Filter pings with `accuracy_m > 100` to avoid the line jumping during indoor / poor-fix
  windows. Add a date-picker so guardians can review prior days.

Map provider recommendation for KR users: Naver Maps or Kakao Maps (Google Maps degrades over
Korean address density). Either accepts WGS-84 lat/lng directly.

## 4. Privacy / retention

Suggested defaults for the SeoulCare deployment:

- Retain raw `LocationPing` 30 days, then aggregate into hourly centroids.
- Surface the retention policy in the elder's consent dialog — the Android side already
  describes "현재 위치와 이동 동선" but does not yet quote a retention period. Update
  `LocationConsentCard` rationale text once the policy is fixed.
- Provide a "delete all my location history" button in the guardian dashboard that hits
  `DELETE /api/apps/{appId}/entities/LocationPing?subject_id=...`.
