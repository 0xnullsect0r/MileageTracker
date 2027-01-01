# PLAN — Logbook for Android (phone + Android Auto)

Status: BUILT. Web v1.3.0 (API + places) deployed; Android android-v1.0.0 released 2026-12-31 (M1–M4 done). Remaining: owner-only Play setup and on-car checks (§11, §12).
automatically, "Trip saved." notification). Written 2026-12-31.

## 1. Goal

A native Android app for the Logbook mileage tracker (web: https://mileage.nullsect0r.dev,
repo `~/MileageTracker`, GitHub `0xnullsect0r/MileageTracker`) that:

1. **Records trips automatically.** You bind a vehicle to the car's Bluetooth / Android Auto
   device. When the car connects, a trip starts. When it disconnects, the trip ends and is
   saved: start and end time, distance, car, default purpose. It syncs to the web app with
   nothing to tap.
2. **Runs on Android Auto** (Car App Library) in Ari's 2024 VW GTI Autobahn (MIB3, wireless
   AA). It offers quick entries (fuel, expense, note, trip purpose) with big targets and
   next to no typing.
3. **Gets distance right.** Filtered GPS distance is the default. The app tries the car's real
   odometer through Android Auto automatically and uses it when the car provides it. Every
   trip shows where its distance came from, and manual odometer entries calibrate the GPS.
4. **Says "Trip saved."** When a trip ends and is saved, a phone notification reads "Trip
   saved." Tapping it opens the entry for editing.
5. **Works offline.** A local outbox syncs to a new token-authenticated JSON API on the web
   app.
6. Has the **same architecture and release pipeline** as Ari's other apps (Blindspot,
   Lapboard, GhostKit, Aetheris), styled in the **web app's own look**.

## 2. Key finding: can we read the odometer?

**Short answer: Android Auto's odometer API exists, but it is not reliable. It works only
while the car app is open on the car screen, only for apps installed from Play, and only if
the car sends the value. Most cars reported so far send nothing, and there are no reports
either way for VW MIB3. So the baseline is GPS with calibration. The app tries CarInfo on
every session and switches to the car's reading the moment one arrives. Ari decided against
an OBD-II dongle.**

| Source | What it takes | Verdict for the GTI |
|---|---|---|
| Car App Library `CarInfo.addMileageListener` (`Mileage.getOdometerKilometers`, car-app ≥1.8; the meters getter is deprecated) | Car API level ≥3, `androidx.car.app:app-projected`, the permission `com.google.android.gms.permission.CAR_MILEAGE`, the app **running on the car screen**, and installed **from Play** (below). | **Unknown, probably empty.** The OEM decides what it sends. Home Assistant companion users report that most `CarInfo` values are UNAVAILABLE/UNIMPLEMENTED (Corsa-e, Subaru Ascent, Leaf). Nobody has reported on VW MIB3 either way. We use it opportunistically only: if it returns a value, it wins. |
| Android Automotive OS `CarPropertyManager` (`PERF_ODOMETER`) | A car running AAOS with Google built in. | **Not applicable.** The GTI runs MIB3 with *projected* Android Auto, not AAOS. |
| Bluetooth OBD-II dongle | — | **Dropped by Ari.** For the record: the VW UDS cluster read `714 → 22 2203` works on 2018–2024 MQB Tiguans and would be the accurate route if ever wanted. |
| VW connected-car cloud (myVW / Car-Net) | A Car-Net subscription. There is only an unofficial, reverse-engineered API (community libraries), which changes without notice and may break VW's terms. | **Not in v1.** It could give the real odometer after each trip without the car app being open. Noted as a possible later add-on only if Ari asks. |
| Fused location (GPS) distance | Fine location plus background location. | **Always available.** GPS under-reads by about 0.5–2% against the odometer. We correct for that with a per-car calibration factor learned from manual odometer entries. |

Sources: developer.android.com/training/cars/apps/library/car-hardware-api ·
developer.android.com/jetpack/androidx/releases/car-app · developer.android.com/training/cars/testing ·
community.home-assistant.io/t/car-sensors-from-android-auto/745844 ·
github.com/OBDb/Volkswagen-Tiguan/pull/665 · csselectronics.com OBD2 PID table.

**Install constraint (important):** Android Auto refuses Car App Library apps that weren't
installed from Play. The Android Auto "unknown sources" developer toggle does not cover them.
So Ari's phone runs the **Play flavour from the Internal testing track**, which skips review.
The GitHub APK with the self-updater stays, for parity and for non-car use. Installing it
over the Play build changes the installer of record and hides the app from the car. The app
detects the installer (`PackageManager.getInstallSourceInfo`) and warns about this in
Settings.

**Cheap pre-check (Ari, 5 minutes, optional):** install the Home Assistant companion app, turn
on its Android Auto car sensors, and open it in the GTI. If `car_odometer` shows a value, the
CarInfo path works on this car.

### Trying CarInfo as hard as possible
- Declare `CAR_MILEAGE` and `CAR_SPEED`. Request both at runtime through the car host
  (`CarContext.requestPermissions`) the first time the car app opens.
- Use `app-projected`. Register `addMileageListener` plus `fetchModel` and `fetchEnergyProfile`
  as soon as any `Session` is created. That happens when the Logbook car app is opened, and
  also when the host binds the service to show the app's notifications or its icon. Keep the
  listeners for the whole session.
- Read `Mileage.getOdometerKilometers()`, or `getOdometerMeters()` on car-app <1.8, and check
  `CarValue.getStatus() == STATUS_SUCCESS`. Record the status as well (`UNKNOWN`,
  `UNIMPLEMENTED`, `UNAVAILABLE`) so the health check can say "Car does not share odometer"
  rather than staying silent.
- Nudge Ari to open Logbook on the car screen: a "Trip started" car notification
  (`CarAppExtender`) with an "Open" action. Each drive where the car app is opened at least
  once gets a chance at a real reading.
- If the car ever sends a value: save it as a true reading with source `CAR`, use it for the
  trip's start and end readings (first and last value in the session), and recalibrate the
  GPS factor from it.
- Unknown until tested on Ari's car. The first drive with the Play internal build answers
  the question, and the health check shows the result.

### Distance resolution order (per trip)
1. **CAR:** CarInfo mileage readings from the trip (start and end values, or the last true
   reading plus the value at the end).
2. **GPS (estimated):** last known odometer + GPS distance × calibration factor, marked as an
   estimate.
3. **MANUAL:** manual correction. Ari can enter the odometer at any time (trip end, fuel-up, the AA
   screen, the phone). The app then:
   - snaps the trip's end reading to that value,
   - spreads the difference proportionally over the estimated trips since the last true
     reading (only trips not yet locked by the server or edited by hand),
   - updates the car's calibration factor = Σ true Δ / Σ GPS Δ over the last ≤10
     calibrated spans, clamped to 0.95–1.10.

### GPS cleanup filters (pure Kotlin, unit-tested in `:core`)
- Drop fixes with horizontal accuracy > 25 m, fixes older than 10 s, and mock locations.
- Drop any jump that implies a speed > 70 m/s (about 157 mph) or an acceleration > 8 m/s².
- Stationary gate: ignore movement < max(accuracy, 8 m) when speed is < 1 m/s, to kill drift
  at lights and in parking.
- 1-D Kalman-style smoothing on lat/lng weighted by accuracy, then haversine sum.
- Gap fill: if the gap is > 60 s with no fixes (tunnel, parking garage), add the straight-line
  distance × 1.15 and flag the trip `gapFilled`.
- Sampling: `Priority.PRIORITY_HIGH_ACCURACY`, 2 s interval, minimum 5 m update distance.
  Android Auto's `CarSensors` car location is used when the OEM provides it.

## 3. Decisions (defaults unless Ari overrides)

- **Repo layout:** a monorepo like Blindspot. The Android app lives in
  `~/MileageTracker/apps/android`, and the API lives in the existing Next.js app.
- **Release tags:** Android tags are `android-v*` (e.g. `android-v1.0.0`) so they don't trigger
  the Docker image workflow (`v*.*.*`).
- **Package / applicationId:** `dev.nullsect0r.logbook`. App name "Logbook".
- **Stack** (same as Blindspot):
  - Build: Gradle 8.14.3, AGP 8.13.2, Kotlin 2.3.21 + KSP, Java 17 (CI on Temurin 21),
    compileSdk/targetSdk 36, minSdk 29.
  - UI: Compose BOM 2025.12.00, Car App Library `androidx.car.app:app` + `app-projected`
    (use the latest stable ≥1.7; 1.8 if stable, for `getOdometerKilometers`).
  - Data and background: Room, WorkManager, DataStore.
  - Network: OkHttp + kotlinx.serialization.
  - Location: play-services-location (fused) in the Play flavour. The GitHub flavour uses the
    platform `LocationManager` (GPS + network), the same as Blindspot's no-GMS rule. The
    location source sits behind an interface in `:core`.
  - Tests: Roborazzi screenshots, JUnit for `:core`.
- **Modules:**
  - `:core` (pure Kotlin): trip state machine, GPS filters, calibration, distance resolution,
    units/ticks maths, sync DTOs, update version logic.
  - `:app`: Android code, with `car/` for Android Auto.
- **Flavours:** `github` (self-updater) and `play`. Same applicationId and signing key.
  No F-Droid: Android Auto needs Play anyway.
- **Look:** the web app's palette and type, not the ink/bone brand family palette. Keep the
  family's *structure*: a token file, a `ui/theme` style check, square-ish corners, IBM Plex.
  - Light: paper `#f7f5f0`, raised `#ffffff`, ink `#16191d`, muted `#585349`, rule `#d7d2c7`,
    signal `#a0530a` (signal-bright `#e8920b` for large fills only).
  - Dark: paper `#15171a`, raised `#1e2124`, ink `#ede9e0`, signal `#f2a93c`.
  - Categories: business `#1f6fb2`, personal `#2e7d4f`, gas `#a0530a`, service `#3e6e6e`,
    info `#6b6558`.
  - Fonts: IBM Plex Sans and IBM Plex Mono (Mono for readings and numbers). Radius 2 dp.
  - Android Auto templates follow the host theme. Set the car app's primary color to signal
    `#f2a93c` (dark) via `carColorPrimary`.
  - No purple, no gradients, no glass (see CLAUDE.md).
- **Auth:** per-device bearer tokens (below). Login by email and password once. The token is
  kept in EncryptedSharedPreferences, or a Keystore-wrapped DataStore.
- **Default purpose for auto trips:** per car binding. Default is the category with
  `kind=TRIP, isBusiness=false` (personal). It can be changed after the fact with one tap
  on the notification, the AA screen or the phone log.

## 4. Web app changes (API v1)

The web app currently has **no JSON API and no token auth**: everything is Server Actions
plus a cookie session. Add:

### Schema (new drizzle migration)
- `api_tokens`: `id uuid`, `userId`, `name` (device name), `tokenHash` (sha256, like
  sessions), `createdAt`, `lastUsedAt`, `revokedAt`. Revoking on password change or
  deletion matches what sessions do.
- `entries` gets:
  - `clientId uuid UNIQUE NULL` for idempotent upsert from devices,
  - `startedAt timestamptz NULL`, `endedAt timestamptz NULL`,
  - `startReadingTicks bigint NULL`,
  - `distanceSource text NULL` (`CAR` | `GPS` | `MANUAL`), shown per trip on web and phone,
  - `gpsMeters integer NULL`,
  - `readingEstimated boolean default false`,
  - `source text NULL` (`android`).
- An index on `entries.updatedAt`. `categories` gets `updatedAt`.
- The web UI shows estimated readings with a leading `~` and a "from phone" marker, and a
  trip's start and end time when present. Fuel-economy maths (`src/lib/derive.ts`) already
  works on readings and needs no change. The web edit form can clear `readingEstimated`.

### Endpoints (`src/app/api/v1/**/route.ts`, JSON, zod-validated, bearer auth via a new `requireApiUser()` in `src/lib/auth.ts`)
- `POST /api/v1/auth/token` `{email, password, deviceName}` → `{token, user}`. Uses the same
  argon2 check and rate limiter as login. `DELETE /api/v1/auth/token` revokes the current
  token.
- `GET /api/v1/me` → user plus the large-text preference.
- `GET /api/v1/vehicles` → active vehicles with unit settings and `latestReadingTicks`.
- `GET /api/v1/categories` → all non-archived categories.
- `GET /api/v1/entries?since=<iso>&vehicleId=` → entries changed since (including
  `deletedAt` tombstones) plus `serverTime`.
- `PUT /api/v1/entries/{clientId}` → idempotent upsert. The body uses the same fields as
  `saveEntry`, plus the new trip fields. Returns the stored entry with derived
  distance/economy. Last write wins on `updatedAt`, except an entry edited on the web after
  the client's `baseUpdatedAt` returns `409` with the server copy (the client keeps the
  server copy and shows "edited on the web").
- `DELETE /api/v1/entries/{clientId}` → soft delete.
- `POST /api/v1/entries/{clientId}/attachments` → multipart receipt photo (M6+; optional).
- Shared logic: pull the body of `saveEntry` into `src/lib/entries.ts` so the Server Action and
  the API share validation, the audit log and reminder completion.
- Account page: "Devices" list with revoke.

## 5. Android data model (Room)

- `Vehicle` and `Category`: server mirrors.
- `CarBinding`:
  - `vehicleId`, `btAddress`, `btName`, `cdmAssociationId`, `defaultCategoryId`,
    `autoTrips: Boolean`,
  - `lastCarInfoStatus`,
  - `calibrationFactor` (default 1.0), `lastTrueReadingTicks`, `lastTrueReadingAt`.
- `Trip` (local working state):
  - `clientId`, `vehicleId`, `startedAt`, `endedAt?`, `startTicks?`, `endTicks?`,
    `gpsMeters`, `distanceSource`, `estimated`, `gapFilled`, `categoryId`, `note`,
  - `state` (RECORDING / ENDING / DONE).
- `TrackPoint`: `tripId`, time, lat, lng, accuracy, speed. Kept 30 days for re-computation,
  then pruned. Never uploaded.
- `Entry`: a local mirror of the server entry, plus `dirty`, `baseUpdatedAt`, `syncError`.
  Trips become entries with a TRIP category.
- `Outbox`: ordered ops (`UPSERT_ENTRY`, `DELETE_ENTRY`, `UPLOAD_ATTACHMENT`), attempt count,
  next-try time.

### Sync
- A WorkManager `SyncWorker`:
  - unique work, runs with network connected,
  - exponential backoff from 30 s,
  - also triggered after every local write and on app open,
  - periodic every 6 h.
- Order of work: push the outbox in order, then pull `entries?since=lastServerTime`, then
  refresh vehicles and categories when they are older than 1 h.
- Idempotency comes from `clientId`, so retries never duplicate. A 401 logs out and shows a
  notification. A 409 keeps the server copy.

## 6. Automatic trips

### State machine (`:core`, pure, unit-tested)
`IDLE → (car connected) → RECORDING → (car disconnected) → ENDING (debounce 4 min) → DONE`

- Reconnecting during ENDING continues the same trip. This covers gas stops and restarts.
  If the car is off for more than 4 minutes, the trip is split.
- Trips under 0.2 mi **and** 3 minutes are discarded as noise (a setting).
- At DONE: resolve the distance (section 2), build the entry, write it to the outbox, and post
  the notification.

### "Trip saved." notification
- Channel `trip_events`, named "Trip events", default importance. It is separate from the
  `trip_recording` ongoing channel, which is low importance and belongs to the foreground
  service.
- Title: **"Trip saved."** Text: "12.4 mi · Personal · GTI", with a `~` when the distance is
  estimated from GPS and "odometer" when it came from the car.
- Tapping opens the phone's Edit Entry screen for that `clientId` (a deep link with a
  `PendingIntent`, `FLAG_IMMUTABLE`).
- Actions: [Business] or [Personal], whichever isn't already set (updates the entry and
  re-queues sync), and [Edit].
- **Android Auto:** the car usually disconnects at trip end, so "Trip saved." is a phone
  notification. The car app posts car notifications through `CarAppExtender`: "Trip started"
  when recording begins, and "Trip saved." for a merged or ended trip while the car is still
  connected (e.g. ending a trip by hand from the car screen). Tapping opens the car app's
  trip screen with Purpose and Odometer actions.

### Wake-up chain (Android 14+/16 safe)
1. **Primary: CompanionDeviceManager.** In Settings → Cars → "Bind this car", CDM shows a
   device picker (`AssociationRequest` with a `BluetoothDeviceFilter`, single device). Ari
   picks the GTI's Bluetooth entry.
   - Call `startObservingDevicePresence`: the String form on API <36, the
     `ObservingDevicePresenceRequest` form on 36+.
   - `LogbookCompanionService : CompanionDeviceService` gets `onDeviceEvent` /
     `onDeviceAppeared` and `onDeviceDisappeared`.
   - CDM association exempts the app from the rule against starting a foreground service from
     the background. Declare `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND` and
     `REQUEST_COMPANION_RUN_IN_BACKGROUND`.
2. `TripService`: a foreground service of type `location|connectedDevice`. It holds
   `ACCESS_BACKGROUND_LOCATION` (granted as "Allow all the time") so that a location-type
   service started from the background under the CDM exemption is allowed.
   - **Must be verified on Ari's phone in M5.**
   - If Android refuses, the service starts as `connectedDevice` only. It then posts a
     high-priority "Tap to record trip" notification and listens to the Android Auto session.
3. **Secondary: the Android Auto session.** When `CarAppService.onCreateSession` fires (AA
   connected and Logbook opened, or the AA service is bound), make sure a trip is recording
   for the bound car. `androidx.car.app.connection.CarConnection` also gives
   projection-state LiveData while the process is alive.
4. **Backup: Blindspot's `Receivers.kt` pattern.** A manifest `ACL_CONNECTED` /
   `ACL_DISCONNECTED` receiver filtered to the bound address. It is used to *end* trips and as
   a logged diagnostic only, never as the only start path.
- A battery-optimization exemption prompt and a Settings health check ("Auto trips: ready ✓ /
  needs Background location / needs Battery unrestricted / Android Auto not from Play") with
  a fix button for each.

### Permissions
- `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, and `ACCESS_BACKGROUND_LOCATION`, asked
  for separately after fine location with an explanation screen, as Play requires.
- `BLUETOOTH_CONNECT` (CDM and the ACL receiver). No scan permission: CDM does the picking.
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`.
- `POST_NOTIFICATIONS`.
- `REQUEST_COMPANION_RUN_IN_BACKGROUND`, `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`.
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (the prompt itself).
- `com.google.android.gms.permission.CAR_MILEAGE` and `CAR_SPEED` (granted through the car
  host).
- `INTERNET`, `RECEIVE_BOOT_COMPLETED` (re-arm presence observing).
- `REQUEST_INSTALL_PACKAGES`, in the github flavour only.
- The Play listing needs a background-location declaration plus a video showing auto trips.
  Internal testing doesn't block on it, but production would.

## 7. Android Auto app

- Manifest: a `CarAppService` with category `androidx.car.app.category.IOT`. IOT is the
  closest Play-allowed category for a non-navigation utility and allows Grid/List/Pane/
  Message templates. `minCarApiLevel` is 3 (for CarInfo mileage). Add
  `automotive_app_desc.xml` with `template`.
- Host validator: `ALLOW_ALL_HOSTS_VALIDATOR` in debug, the `hosts_allowlist_sample` array in
  release (Blindspot pattern).
- **Home (`GridTemplate`, ≤6 items, one-word labels):**
  - the trip status as the title ("Recording · 8.2 mi" / "No trip"),
  - Fuel · Expense · Note · Purpose (toggles Business/Personal for the current trip) ·
    Odometer · Car (switch the bound vehicle).
  - Action strip: Start/Stop trip (manual override).
- **Fuel:** while driving, one tap on "Fuel stop" saves a draft fuel entry now (time, current
  estimated odometer, location). It is marked incomplete and the phone notification asks for
  gallons and price later.
  - When parked (`CarHardwareManager`/host parked state, or `InputSignInMethod` availability),
    a numeric keyboard sequence opens: Gallons → Price/gal → Odometer (pre-filled with the
    estimate; "Keep" button). It uses `SignInTemplate` + `InputSignInMethod` with
    `INPUT_TYPE_DEFAULT` and the numeric keyboard hint, one field per screen.
  - Cost is computed as price × qty, matching the web app.
- **Expense and Note:** a `ListTemplate` of presets (Parking, Toll, Car wash, Client visit,
  Tip…). The presets are editable on the phone, and each can carry a default amount. Pick one
  and it's saved, with an optional parked-only amount entry.
  - Voice: on hosts that offer it, the `SearchTemplate` keyboard has the host mic button.
    There's no custom speech UI; the Car App Library doesn't allow one.
- **Odometer:** parked-only numeric entry. It runs the calibration in section 2.
- **Small screen (GTI):**
  - Templates are drawn by the host, so the main job is obeying `ConstraintManager` limits
    (`CONTENT_LIMIT_TYPE_GRID` / `_LIST` / `_PANE`) and keeping titles ≤ 20 chars and row
    text to one line.
  - Test in DHU at 800×480 and 1280×720 (the MIB3 is 10" wide).
  - Follow Lapboard's pane cap and Blindspot's "never assume width" approach.
  - No custom surface: we don't need a map.
- Opening the car app also starts `CarInfo` mileage and speed listeners. Any non-null odometer
  value is stored on the active trip.

## 8. Phone app

Compose, with the web app's look (Plex, paper/ink, signal accent, tabular numerals in Plex
Mono). Screens:
- **Log:** per vehicle, readings, trips marked ~estimated, sync state per row.
- **Add:** trip / fuel / service / note. It mirrors the web form: any two of
  qty/price/cost fill in the third.
- **Trip detail:** times, distance source, a small static track map (optional, M8+).
- **Cars:** binding, auto-trips toggle, default purpose, calibration factor, last CarInfo status.
- **Settings:** server URL (default `https://mileage.nullsect0r.dev`), account and devices,
  large text (follows the server preference), health check, updates (github flavour).
- Vehicle switcher in the top bar, as on the web.

## 8b. Saved places (Ari, 2026-12-31)

Ari can save named GPS points ("Home", "School"). A trip that starts or ends near one fills
itself in.

- **Model (synced):** `Place`
  - `id` (client uuid), `name`, `lat`, `lng`, `radiusM` (null = global default),
    `updatedAt`, `deletedAt`.
  - Global default radius is **150 m** (Settings, 50–1000 m). Each place can override it.
- **Trip fields:**
  - every Trip/Entry keeps `startLat/startLng/endLat/endLng`,
  - plus `startPlaceId?` and `endPlaceId?`,
  - plus `startAddress?` and `endAddress?`, a raw reverse-geocoded address where the
    platform `Geocoder` is present, blank otherwise.
- **Matching** (`:core` `PlaceMatcher`, pure, unit-tested):
  - the start point is the first fix with accuracy ≤ 50 m in the first 2 min; the end point
    is the last such fix,
  - a point matches the nearest place whose radius contains it (haversine); on a tie the
    smaller radius wins.
- **Auto-fill** (only when Ari hasn't edited the text):
  - both ends match: description (the web log's destination column) = "School", notes =
    "From Home to School",
  - only the end matches: description = "School", notes = "To School" (plus the start address
    if one exists),
  - only the start matches: description = the end address or blank, notes = "From Home".
  - Places are re-matched if they are edited before the entry is synced or hand-edited.
- **Notification:** "Trip saved." shows "Home → School · 4.2 mi". Tapping opens Edit, as
  before.
- **Ways to save a place:**
  1. "Save current location": a one-shot high-accuracy fix, then enter a name.
  2. Pick on a map: MapLibre Android with the tile source Blindspot uses, the same in both
     flavours with no Google Maps dependency. It is a draggable pin with a radius circle.
  3. On a trip entry: "Save start as place" / "Save end as place", with the name pre-filled
     from the address.
  Places are edited (name, pin, radius) and deleted from the Places screen (Settings →
  Places).
- **Server:**
  - table `places` (columns as above plus `createdBy`) and nullable entry columns
    `startLat, startLng, endLat, endLng, startPlaceId, endPlaceId`,
  - endpoints `GET /api/v1/places?since=` (with tombstones), `PUT /api/v1/places/{id}`,
    `DELETE /api/v1/places/{id}`,
  - a read-only Places list on the web account/admin page.
  - Until the server side exists, places live locally and only push once the endpoint
    answers (404 means "server lacks places", shown in the health check).
- **Privacy:** coordinates are only uploaded for start and end points, never the full track,
  as before.

## 9. Build, CI, release (copy Blindspot)

- Copy from `~/Projects/blindspot-navkit/apps/android/` and `.github/workflows/`:
  - the Gradle setup, signing from env (`ANDROID_KEYSTORE_*`), version from tag
    (`LOGBOOK_VERSION`, versionCode `major*10000+minor*100+patch`),
  - `scripts/check-style.sh` (theme confinement) and `scripts/check-no-gms.sh` (github
    flavour only, since Play uses fused location).
- `.github/workflows/android-ci.yml`:
  - triggers on paths `apps/android/**`,
  - runs style, unit tests, lint, Roborazzi, `assembleGithubRelease`, `bundlePlayRelease`.
- `.github/workflows/android-release.yml`:
  - on `android-v*`: verify → apk (`Logbook-$v.apk` + per-ABI + `-play.aab` + mapping) →
    play (`r0adkll/upload-google-play`, pinned SHA as in Blindspot, **track `internal`**,
    skipped without the `PLAY_SERVICE_ACCOUNT_JSON` secret or on `-` tags) → release
    (`SHA256SUMS`, `softprops/action-gh-release@v2`).
- Self-updater: port `blindspot-navkit/apps/android/app/src/github/java/dev/nullsect0r/blindspot/Updater.kt`
  plus `core/.../update/AppUpdate.kt`.
  - It points at `repos/0xnullsect0r/MileageTracker/releases` and **filters to tags starting
    with `android-v`**, because `/latest` may be a Docker release. Verify SHA256 and install
    with PackageInstaller.
  - Play flavour: the update button opens the store.
- Secrets needed in the MileageTracker repo: `ANDROID_KEYSTORE_B64` and the three passwords
  (a new key, or reuse the family's key: builder asks), plus `PLAY_SERVICE_ACCOUNT_JSON`.
- Play Console: a new app `dev.nullsect0r.logbook`, where the first AAB is uploaded by hand
  (Play needs one manual upload before the API works), then the Internal testing track with
  Ari as a tester.

## 10. Milestones

Each milestone is run by builders and ends with commits pushed to `main`. It gets a tag only
when the milestone says so. Milestone 1 is split across two builders that can run in
parallel: 1A server, 1B Android. 1B codes against the API contract in section 4.

**M1A — Web API v1 + schema** (Next.js app in `~/MileageTracker`)
- Deliverable:
  - the drizzle migration (api_tokens, entry trip fields incl. `distanceSource`, indexes,
    categories.updatedAt),
  - `requireApiUser`, the `/api/v1/*` routes, shared `src/lib/entries.ts`,
  - the Devices list on the account page,
  - trips on the web show `~` for estimated readings, the start and end time, and the source.
- Check: `pnpm test` with new vitest tests covering:
  - token auth,
  - an idempotent PUT (the same clientId twice gives one row),
  - `since` returning tombstones,
  - 409 on a stale baseUpdatedAt.
  `pnpm build` passes, and the existing tests stay green.
- Time budget: 60 min

**M1B — Android skeleton, sync, automatic trips, "Trip saved.", CI and release**
- Deliverable:
  - `apps/android` with `:core` and `:app`, github/play flavours, theme tokens (section 3),
    login plus token storage, settings (server URL),
  - Room plus outbox plus SyncWorker against the section 4 API,
  - a minimal Log list with the source shown per trip,
  - the `:core` trip state machine, GPS filters, calibration, distance resolution,
  - `TripService`, CDM binding (Cars screen) with presence observing,
    `LogbookCompanionService`, the fallback chain, and the health check,
  - the `trip_events` channel with the "Trip saved." notification deep-linking to an Edit
    screen,
  - `android-ci.yml` and `android-release.yml`, and the self-updater with the `android-v`
    filter.
- Check:
  - `./gradlew :core:test :app:testGithubDebugUnitTest :app:assembleGithubDebug :app:bundlePlayRelease :app:lintGithubDebug`
    passes.
  - The `:core` tests use GPX fixtures: highway, urban drift, tunnel gap, jump outlier, with
    the cleaned distance within 2% of the reference.
  - Debounce merges a 3-minute stop and splits a 5-minute stop.
  - MockWebServer sync tests (outbox order, idempotent retry, 409).
  - actionlint on the workflows.
- Time budget: 90 min

**M2 — Android Auto app + CarInfo odometer + saved places**
- Places deliverable (§8b):
  - server: the `places` migration plus the entry coordinate columns, `/api/v1/places`,
    and vitest tests,
  - Android: the Place model and sync, `PlaceMatcher` and auto-fill,
  - the three ways to save a place, and the Places screen (edit/delete, radius).
  - Places check: `:core` tests (both ends match, one end, none, overlapping radii, radius
    override) and vitest for the places CRUD, `since` and tombstones.
- M1B must already record start and end coordinates on every trip (requested mid-build),
  so trips recorded before M2 can be matched and saved as places.
- Android Auto deliverable:
- Deliverable:
  - the CarAppService (IOT, minCarApiLevel 3),
  - the Home grid, the Fuel/Expense/Note/Odometer/Purpose/Car flows, parked-only inputs,
  - CarInfo mileage/speed listeners with status recording and the `CAR` source,
  - car notifications ("Trip started", "Trip saved.") via CarAppExtender.
- Check: Robolectric `TestCarContext` tests for each screen's template and its item count
  against the constraint limits, and the mileage-status handling. DHU only if it is already
  installed.
- Time budget: 75 min

**M3 — Phone app polish**
- Deliverable:
  - the full Add forms (trip/fuel/service/note, two-of-three fuel maths),
  - trip detail, the vehicle switcher, large text,
  - manual odometer calibration UI, expense/note preset editor.
- Check: Roborazzi at 360/411 dp, light and dark, large text; unit tests for the fuel maths
  (they must match the web app).
- Time budget: 60 min

**M4 — Release 1.0**
- Deliverable: fastlane listing text, the background-location disclosure, the
  `android-v1.0.0` tag, the GitHub release (APKs + SHA256SUMS), and the AAB on Internal
  testing once the Play secret exists.
- Check: the release workflow is green, and the self-updater finds `android-v1.0.0`.
- Time budget: 30 min

**On-car acceptance (Ari, after M2 + Play internal install):** see section 11.

## 11. Test plan summary

- **Unit (`:core`):** GPS filters on GPX fixtures, calibration, distance resolution priority,
  the trip state machine/debounce, units/ticks conversion (it must match `src/lib/units.ts`:
  100 ticks per mile/km), update version compare, CarInfo status handling.
- **Server:** vitest for the API (auth, idempotency, since/tombstones, 409). An existing e2e
  test still passes.
- **UI:** Roborazzi phone screenshots, light and dark, with large text on. Car screen tests
  with `TestCarContext`.
- **On-car acceptance (Ari):** (a) an auto trip round trip, (b) a gas stop within 4 minutes
  merges, (c) a parked fuel entry from the AA screen, (d) a manual odometer correction adjusts
  the estimate and the factor, (e) a trip in airplane mode syncs when back online with no
  duplicate.

## 12. Owner-only items
- Play Console: create the app `dev.nullsect0r.logbook`, upload the first AAB by hand, add
  Ari as an Internal tester, and add the `PLAY_SERVICE_ACCOUNT_JSON` secret.
  Android Auto needs the Play install.
- The signing key secrets in the MileageTracker repo (`ANDROID_KEYSTORE_B64` plus the
  passwords). Default: reuse the family key.
- On the phone: grant "Allow all the time" location and set battery to Unrestricted.
- In the car: bind the GTI, take the test drives in section 11, and open Logbook on the car
  screen once to find out whether MIB3 shares the odometer.
