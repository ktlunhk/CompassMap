# Compass Map (Android Java project)

Compass + GPS + map app. Plain Java: **no AndroidX, no lambdas**,
minSdk 21, compileSdk/targetSdk 36 (Android 16, the Google Play
requirement), Android Gradle Plugin 8.13.2, Gradle 8.13, JDK 17.

## Build
Release bundle for Google Play: push to GitHub and download the
`compassmap-aab` artifact from the Actions run
(`.github/workflows/build-aab.yml`), or locally with
`gradle bundleRelease`. Signing comes from environment variables /
GitHub secrets — see `docs/PLAY_CHECKLIST.md`. The whole Play
submission pack (privacy policy, store listing, declarations,
checklist) is in `docs/`.

Note: this modern Gradle setup no longer builds in old AIDE the way
v1.14 did. The Java source style is unchanged; GitHub Actions is the
release build path. Allow the Location permission when asked.

Play status (v1.34, versionCode 35): **no signed AAB exists yet** and
`bundleRelease` is **unverified** — Gradle has not run on this tree;
the first GitHub Actions run (once the workflow is in the repo) is
the proof. Zip-only gaps the repo push cannot carry:
`.github/workflows/build-aab.yml` (GitHub App lacks workflow
permission), `docs/play-icon-512.png` and the feature graphic
`docs/play-feature-graphic-1024x500.png` (binaries; that is the
canonical feature-graphic name). The privacy page is **committed,
not live**: GitHub Pages is not enabled yet, so
https://ktlunhk.github.io/CompassMap/privacy.html still returns 404.
Phone screenshots for the listing are still needed. See
`docs/PLAY_CHECKLIST.md`.

## Features
- **v1.34 audit fixes**: tight pill layout reserves the
  bottom-right OSM attribution slot (undo capped left of
  it, REC above it) so attribution is never covered in
  landscape guiding + recording + delete; default-compass
  protected rects follow the actual normal/tight pill
  placements and a default compass moves off the pills
  when they appear; Show on map / GPX import fit the
  track in the real visible gap (below top card, above
  bottom bar, left of zoom column) instead of a fixed
  allowance; pill-stack mode uses canonical heights with
  hysteresis (no 1 Hz normal/tight flapping) and the undo
  button really shrinks in tight mode; DMS coordinates
  shrink to 7sp so they fit at large font; spot/track
  subtitles put hidden/note before coordinates/date; tight
  REC width follows the current text (distance drops
  before the time ellipsizes); saved track duration is
  the live elapsed captured at Stop. versionCode 35.
- **v1.33 audit fixes**: REC/undo/attribution pill stack now
  respects the top card (landscape guiding + recording no
  longer covers the guide banner; tight layouts park
  attribution bottom-right and put REC beside Undo). Pin
  colour dots wrap to two rows so all six fit at 360dp.
  Tools dismisses before Tracks, so track-delete Undo and
  Show on map are never hidden behind it; Show on map and
  GPX import fit the whole track. Recording: background/GPS
  gaps over 60 s and impossible jumps start a new segment
  (no straight leg, background time excluded from elapsed),
  seed fix must be <=30 s old, persistence throttled with
  flush on pause, stop is one atomic write. GPX import
  preserves segment boundaries, rejects NaN/out-of-range
  points, and parses fractional seconds of any digit count;
  export writes one <trkseg> per segment. Privacy policy
  (both copies) now covers recorded tracks/GPX. Smaller:
  Units/Coordinates subtitles follow their pills, spot rows
  unsqueezed (distance in subtitle, no chevron), DMS
  coordinates shrink to fit instead of clipping seconds,
  bearings never print 360. versionCode 34.
- **v1.32 track recording + GPX, no-magnetometer fallback**:
  Tools gains Record track (live points/distance/elapsed,
  ~5 m sampling, poor-accuracy fixes skipped) with a red
  REC pill on the main screen (tap opens Tools; top card,
  compass and bottom bar unchanged) and a Tracks list
  (rename, show/hide line on the map, delete with undo).
  Tracks export/import as GPX 1.1 through the system file
  picker, same mechanism as spot Export/Import (trkpt with
  ele/time; import merges segments, caps at 50,000 points,
  waypoint-only files are reported, not imported). The
  in-progress recording is persisted on every point, so if
  Android kills the app mid-track the points so far return
  as a saved track on the next start; recording pauses
  while the app is backgrounded (no foreground service, no
  new permissions). Track stats follow the metric/imperial
  setting. On a phone with no rotation-vector and no
  magnetic-field sensor, heading comes from the GPS course
  while moving (>= ~1 m/s) and holds when stationary (chip
  says "move to update" / "(held)", accuracy dot grey,
  Tools accuracy/field rows say there is no compass
  sensor); true/magnetic conversion and all dial markers
  stay correct, and phones with a magnetometer behave
  exactly as v1.31. versionCode 33.
- **v1.31 spot + tools improvements**: Spots list gains
  search (name/note, clear button, no-matches state) and a
  persisted Distance / Name / Date sort (display order only;
  distance falls back to date until a location is known).
  Pins get a colour (six-colour palette in Edit; map pin and
  list icon follow, hidden stays grey) and an optional note
  (200 chars, shown in the list and spot options). Spot
  options gain "Open in maps app" (geo: intent). Tools gains
  metric/imperial units (every distance/speed/altitude/
  accuracy readout; metric default unchanged), decimal/DMS
  coordinates (top row, spot dialogs; tap copies the shown
  format; share/export stay decimal), a target bearing lock
  (lock current heading or type a bearing in the displayed
  °T/°M frame; magenta triangle on the dial, persisted), and
  a night/red theme (dark-red chrome and dial, tiles dimmed
  under a dark-red wash while pins/guide/blue dot stay
  bright; off restores the exact day look). Colour/note/
  hidden round-trip through Export / Import and undo-delete;
  older saves load as red/no-note. All offline, no new
  permissions. versionCode 32.
- **v1.30 hide spots**: each row in the Spots list has a
  Hide/Show pill — a hidden spot stays saved (greyed in the list,
  marked "hidden") but its pin and label leave the map and take
  no taps. A Hide all / Show all button sits beside Export /
  Import. The guided spot's pin still draws while guiding, even
  if hidden. The flag is stored per spot in the existing spots
  JSON ("hidden": true; absent = visible, so older versions and
  the Flutter build still read the spots) and round-trips through
  Export / Import and undo-delete. versionCode 31.
- **v1.29 bottom-bar label fix**: in v1.28 the five-button
  bottom bar truncated "Share" to "Sha..." on device. Weights
  rebalanced (Center 1.3 → 1.2, Share 1.0 → 1.1), button text
  14sp → 13sp, tighter button padding/margins, and the default
  Button minimum width removed so it cannot distort the weight
  split. All five labels fit a 360dp portrait bar; bar height
  and top card unchanged. versionCode 30.
- **v1.28 compass tools**: new Tools button opens a Compass
  tools dialog — true/magnetic north toggle (persisted; dial,
  heading chip and guide bearing labelled °T/°M; guide marker,
  sun and Qibla markers shift with the dial by the declination
  so directions stay correct in both modes), compass accuracy
  state with a green/amber/orange/red dot on the dial and a
  figure-8 calibration guide with live readout, magnetic field
  strength in µT with an interference warning outside
  25–65 µT, sunrise/sunset times computed offline plus a
  yellow sun-azimuth marker on the dial rim (default on), and
  a green Qibla marker (default off). Altitude and speed are
  now always in the top-card detail line (dash when the fix
  lacks them; the line is single-line so the card never grows).
  Bottom bar now has five buttons with single-space labels.
  All offline, no new permissions. versionCode 29.
- **v1.27 top-card spacing, tightest**: coordinates row
  minimum height 32dp → 24dp everywhere (portrait and
  compact/landscape, which was 28dp), picked by the user from
  a rendered spacing mock after v1.26 still looked loose on
  the phone. versionCode 28.
- **v1.26 top-card spacing**: the coordinates row's minimum
  height drops from 48dp to 32dp in portrait, removing the
  wide dead gap above and below the coordinates (the text was
  centred in a 48dp tap target). The row is full card width,
  so tap-to-copy stays easy to hit; compact/landscape keeps
  its 28dp row. versionCode 27.
- **v1.25 compass dial letters fix**: ticks, letters and the
  red needle now rotate together, so the needle points to true
  north and the N letter travels with it (facing east, needle
  and N point left; letters stay upright). In v1.24 the needle
  rotated against a fixed dial, so facing east it pointed at
  the W letter. The fixed top index mark (direction the phone
  faces), degree pill and orange guide marker are unchanged;
  a spot due north now sits at the N letter. versionCode 26.
- **v1.24 compass needle fix**: the red needle rotates to
  point to true north as the phone turns — before, the dial
  rotated and the needle stayed fixed pointing up, which read
  as a stuck needle. A small fixed index mark at the top of
  the rim shows the direction the phone faces. Heading now
  prefers the fused rotation-vector sensor (accel+magnetic
  fallback), remapped for screen rotation, keeping
  declination, smoothing and the unreliable flag.
  versionCode 25.
- **v1.23 remaining-UI fixes**: default/reset compass position
  is scored against the actual laid-out top card, zoom card,
  bottom bar, undo pill, attribution and blue-dot area, and a
  default compass repositions when guiding starts/stops or
  chips wrap (it no longer covers the guide ✕ / status pill in
  portrait or split-screen); in narrow/short split panes with
  no free column the dial shrinks (60-84dp, drawing scales) and
  parks below the zoom card clear of guide text, attribution
  and undo; top-card width leaves a real 8dp gap to the zoom
  column with no overlap floor; guide detail is shortened and
  may use 3 lines so the turn instruction always fits; chip
  wrap has measured states up to one chip per row; compact
  top card at large font / short height (detail and, in short
  large-font layouts, coordinates hide) and the map centre
  offset is computed from actual card bottoms at any height.
  versionCode 24.
- **v1.22 remaining-UI fixes**: compass default/reset position is
  orientation-aware (landscape/short-height it sits in the free
  column between the top card and the zoom card, so + stays
  tappable; rotation keeps a dragged compass at its relative
  place), attribution lift corrected to clear the undo pill,
  short-height layout (narrow top card, hidden detail line, undo
  pill clear of Aa) applies in split-screen portrait too,
  landscape top-card width subtracts side insets, guide bar shows
  the spot name and the distance/turn directions on separate
  lines with a real ✕ stop button (long names ellipsize alone),
  pin labels flip clear of the zoom column and drop below the
  pin near the map top, chip wrap uses measured text widths.
  versionCode 23.
- **v1.21 similar-UI fixes**: landscape layout (top card narrows
  so the zoom/Aa card is clear of it, detail line hides, map
  centre offsets into the visible gap so the blue dot is not
  under the top card while following/guiding; portrait centre
  unchanged), dialogs re-layout and re-clamp on rotation and
  drag inside the visible area, display-cutout insets, keyboard
  mode set before dialog show with the scroll cap based on the
  visible height, chip row wraps instead of clipping the status
  pill, attribution pill clears the bottom bar (lift above the
  undo pill corrected in v1.22), pin labels flip at the right edge, coordinates
  get a 48dp tap target, crash screen uses light bar icons on
  its dark background. versionCode 22.
- **v1.20 map boundary fix**: the map is inset inside the
  status/navigation bars, so tiles and labels no longer draw
  behind the system icons; the bars sit on a clean solid colour.
  Floating cards and the compass keep their positions inside the
  visible area. versionCode 21.
- **v1.19 compass boundary fix**: compass drag/restore/reset
  bounds now use the visible area inside the system bars, so the
  dial can no longer be dragged partly below the lower boundary
  (or past any edge). versionCode 20.
- **v1.18 compass on top**: the draggable compass now always
  renders fully above the top card, bottom bar, zoom card, guide
  bar and undo pill wherever it is dragged (highest elevation,
  restacked on layout/insets/overlay changes), and drag/restore/
  rotation clamp keeps the whole dial on screen. versionCode 19.
- **v1.17 review round**: screen stays on while "Guide me there" is
  guiding; new About screen (version, map attribution, privacy);
  battery, compass and tile-queue improvements; accessibility pass
  (content descriptions, 48dp targets, including the crash screen).
  **"Cache this area" removed** — bulk/pre-downloading tiles is
  against the OpenStreetMap tile usage policy; tiles you actually
  view are still cached as before. Bug fixes: crash handler now
  chains to the system handler after saving the trace (crashes count
  in Play metrics), the crash screen no longer leaves a duplicate
  saved-crash dialog on the next launch (Close / Back / Relaunch all
  mark it consumed), the trace survives rotation, a Relaunch button
  restarts the app from the crash screen, and the unread
  `last_crash.txt` file is no longer written. versionCode 18.
- **v1.16 crash fix / diagnostics**: v1.15 was reported opening and
  closing at once on a Samsung Galaxy A37 5G (Android 17). Startup
  hardened (explicit main-looper Handler, system-bar appearance applied
  after setContentView and guarded, insets listener only relayouts on
  change and consumes insets, sensor/location/permission calls guarded)
  and a crash handler now shows the exact stack trace on a readable
  screen (screenshot or Copy) instead of silently closing; the trace
  is also saved and shown on next launch if the crash screen cannot
  start. versionCode 17.
- **v1.15 Google Play conversion**: targetSdk/compileSdk 36, modern
  Gradle (AGP 8.13.2, namespace, `android:exported`, backup rules),
  edge-to-edge insets so the floating cards clear the status and
  navigation bars on Android 15+, GitHub Actions workflow building
  the signed .aab, and a Play submission pack in `docs/` (privacy
  policy, store listing, data-safety/declaration answers, checklist,
  512px store icon). Original PNG launcher icon unchanged.
- **v1.14**: accuracy circle is semi-transparent again (a stale-fix
  dimming change had painted it as a solid disc for coarse fixes),
  with a thin ring; the Aa button is taller so its percentage line
  is not clipped. Original PNG launcher icons are in both the zip
  and this repo since 2026-12-20 — zip and repo match.
- **v1.13 review round**: Go button jumps to pasted coordinates /
  geo: / Google Maps links (show or save); spots Export / Import via
  the system file picker (JSON, duplicates skipped); "Cache this
  area" in spot options downloads a small tile set (zooms 15-17)
  for offline use (**removed in v1.17**, OSM tile policy — see
  above); missing tiles fall back to the blurry parent
  tile instead of blank squares; stale GPS fix turns the status
  pill amber with its age and dims the blue dot; arrival vibrates
  once and shows even without a compass heading. Bug fixes: tile
  failure backoff now actually records failures, turning Location
  on after the prompt starts updates, compass calibration warning
  sticks until accuracy recovers, one corrupt spot no longer wipes
  all spots. Aa button shows its percentage, one zoom-17 rule for
  Center / show spot / last known / Go, spot names capped at 40
  chars and map labels ellipsized.
- **v1.12 launcher icon**: original PNG launcher icons restored
  (mipmap-*/ic_launcher.png). The vector experiments (v1.8-v1.11)
  rendered badly on the user's launcher. Original PNG icons uploaded to GitHub 2026-12-20 via the website;
  repo and zip icons match from v1.14.
- **v1.11 launcher icon**: same map-and-compass pattern drawn about
  1.5x larger, nearly edge to edge, because the launcher insets the
  drawable and the v1.10 pattern rendered too small.
- **v1.10 launcher icon**: map-and-compass combination - cream map
  panel with roads, river, park, orange route, blue dot and red pin,
  with the compass dial overlapping bottom-right, all inside the
  launcher safe zone.
- **v1.9 launcher icon fix**: the v1.8 vector dial was drawn too large
  and launchers cropped it. The dial now sits inside the centre safe
  zone (radius 31 of 108) with a bolder needle.
- **Launcher icon**: original PNGs (`mipmap-*/ic_launcher.png`,
  map + compass). The v1.8-v1.11 vector drawable experiments were
  removed in v1.12.
- **v1.8 closer default zoom**: first fix, Center, last-known and
  show-spot now go to zoom 17 (was 16), so OpenStreetMap renders more
  building and street names by default. Aa still only enlarges the
  names that the current zoom level includes.
- **v1.7 review fixes**: edit a spot (rename / move to current location),
  spots list sorted nearest-first, true-north compass (magnetic declination
  corrected, so guide turn directions match the map), offline tile retry
  backoff, tile disk cache capped at 100 MB with 14-day refresh, fewer
  sensor-driven redraws, "?" help dialog for hidden gestures, and the
  status pill now says Last known (with age) until a fresh fix arrives.
- **Bigger street / building names (v1.5)**: tiles are drawn scaled up
  (160% by default) so map labels are larger; tap the **Aa** button under
  the zoom +/- to cycle 100% / 160% / 250% / 400% / 650% / 1000%.
  Long-press **Aa** to reset to 160%. The choice is remembered.
  Higher values show much less area and tiles get softer / pixelated,
  which is expected at extreme sizes like 1000%.
- **Draggable windows (v1.4)**: the save-spot, spots-list, spot-options
  and delete windows can be dragged around the screen by the handle pill
  at the top (or the header / empty areas). Buttons, the name field and
  list scrolling keep their own touches. Double-tap the handle to
  re-centre the window.
- **Spots UI (v1.3)**: save / list / options / delete are custom rounded
  dialogs (pin icon, distance pills, action rows with icons), including a
  proper empty state. No default Android alert dialogs anywhere.
- **Draggable compass (v1.3)**: drag the compass dial anywhere on the map;
  it snaps to the left/right edge when dropped near one and remembers its
  position across restarts. Double-tap it to reset to the right side.
- **UI (v1.2)**: floating rounded cards over the map, GPS status pill
  (searching / fixed / no permission), heading + following chips, compass
  and zoom controls stacked on the right, bottom action bar with Center as
  the primary blue button. Still all built in code, no layout XML.
- **Compass**: dial on the right side in portrait, in the free
  column between the top card and zoom card in landscape
  (accelerometer + magnetometer), heading in
  degrees + cardinal direction in the top panel. If it says "unreliable",
  wave the phone in a figure-8 to calibrate.
- **GPS**: blue dot with accuracy circle and heading cone on the map.
  Top panel shows latitude, longitude, accuracy, altitude, speed, provider.
- **Map**: OpenStreetMap tiles drawn by a custom `MapView` (no map library).
  - Drag with one finger to pan
  - Pinch with two fingers to zoom, double-tap to zoom in, `+` / `-` buttons
  - **Center** button (bottom bar): jump back to your location and follow it again
    (dragging the map turns following off; the button turns blue while following)
  - Tiles need internet the first time an area is viewed, then the
    viewed tiles are cached on the phone (app cache folder). There is
    no bulk/offline area download (removed in v1.17).
- **Share location**: Share button sends your coordinates + a Google Maps
  link through any app (WhatsApp, email, ...).
- **Spots**:
  - **Save** button saves your current location with a name you can edit
  - **Long-press** anywhere on the map to save a spot at that point
  - **Spots** button lists saved spots with distance from you; tap one for
    **Show on map / Guide me there / Edit / Share / Delete**
  - Tapping a red pin on the map opens the same options
  - Spots are stored in SharedPreferences (`SpotStore.java`), so they
    survive restarting the app.
- **Guide me there** (v1.1): pick it from a spot's options and the app
  walks you back to it — an orange line on the map from the blue dot to
  the spot, an orange marker on the compass rim (walk so it sits at the
  top), and a live orange line in the top panel with an arrow, distance,
  bearing and "turn left/right N°". Tap that orange line or its
  ✕ button to stop.

## Files
- `MainActivity.java` — UI (built in code, no layout XML), GPS, compass sensors, spots dialogs, sharing
- `MapView.java` — tile map: projection, tile download + disk cache, drag/pinch/double-tap/long-press, blue dot, pins
- `CompassView.java` — compass dial drawing
- `Spot.java`, `SpotStore.java` — saved spot data + storage
- `CompassApp.java`, `CrashActivity.java` — crash handler (saves the
  trace, shows it, then chains to the system handler) + crash screen

## Notes
- Before the first GPS fix the map shows Hong Kong; it centres on you as
  soon as a fix arrives. Indoors, GPS can take a while — the network
  provider usually gives a rough fix first.
- Map data © OpenStreetMap contributors (attribution is drawn on the map).
  Please don't bulk-download tiles; normal browsing use is fine.
