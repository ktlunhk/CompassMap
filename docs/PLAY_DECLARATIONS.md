# Play Console declarations — suggested answers

These match how Compass Map actually behaves in v1.34. Re-check them
if the app changes. v1.17 notes: "Cache this area" (bulk tile
pre-download) was removed for the OpenStreetMap tile policy — tile
requests are only for the area being viewed, with viewed tiles
cached on-device; the new About screen and keep-screen-on while
guiding collect no data. v1.28 compass tools (true/magnetic
north, calibration, field strength, sunrise/sunset, sun and
Qibla markers) are computed on-device from sensors and the
existing location; they collect and send nothing. v1.32 track
recording stores GPS tracks on-device only (exported as GPX
only when the user picks a file); no foreground service and
no new permissions, so the declarations below are unchanged. No signed AAB exists yet and
bundleRelease is unverified until the first Actions run; the
privacy page is committed, not live (Pages not enabled, URL 404),
and screenshots are still needed — see docs/PLAY_CHECKLIST.md.

## Data safety form
- Does your app collect or share any of the required user data types?
  **Yes** (declare location because map tile requests reveal the
  viewed area; see below). If Play's definitions are read strictly as
  "data transmitted off device", precise location is used on-device
  only, but tile requests send the viewed map area to OpenStreetMap,
  so declaring is the safe, honest answer.
- Location → Precise location:
  - Collected: Yes. Shared: Yes (map tile requests to OpenStreetMap
    reveal the viewed area; sharing a spot/location happens only when
    the user taps Share and picks an app).
  - Processed ephemerally / not stored by the developer: the
    developer has no server and stores nothing.
  - Required or optional: Optional (app still shows the map without
    location permission; compass works without it).
  - Purpose: App functionality.
- Approximate location: same answers as precise (the app requests
  both fine and coarse permission).
- No other data types: no personal info, no financial info, no
  health, no messages, no photos, no app activity, no device IDs.
- Is data encrypted in transit? Yes (HTTPS tile downloads).
- Can users request data deletion? No account exists; uninstalling
  deletes all local data. (Play asks for a deletion URL only when
  accounts exist — not applicable.)

## Content rating questionnaire (IARC)
- Category: Utility / Maps. No violence, sex, language, gambling,
  drugs, or user-generated content shared publicly.
- Shares user location with other users? Only when the user
  explicitly shares through another app — answer the questionnaire
  wording as presented; expected rating: Everyone / PEGI 3.

## Ads declaration
- Contains ads: **No**.

## Target audience and content
- Target age group: 18+ (or 13+; the app is not designed for
  children). Not appealing to children: answer accordingly so the
  Families policy does not apply.

## App access
- All functionality is available without login or special access.
  Reviewers only need to grant the location permission.

## Government / financial / health declarations
- Not a government app, no financial features, no health features.

## Permissions notes (if Play asks)
- ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION: core feature —
  show the user on the map and guide them to saved spots. Foreground
  only; no background location.
- No background location, no SMS/call-log, no contacts, no storage
  permissions (export/import uses the system file picker).
