# Logbook for Android: privacy policy

Last updated: 31 December 2026

Logbook for Android (`dev.nullsect0r.logbook`) is the phone and Android Auto app for a
self-hosted Logbook server. It is built by Ari Cummings and published from this repository.
This page says what the app collects, where it goes, and how to remove it.

## The short version

- Your log lives on the Logbook server you sign in to. There is no Logbook cloud service.
- The app has no ads, no analytics, no crash reporting and no tracking SDKs. Nothing is sold
  or shared with anyone else.
- Location is recorded only while a car you bound in the app is connected, including when the
  app is closed. The full GPS track stays on the phone.

## What the app collects

**Location (including background location).** When a bound car's Bluetooth connects, the app
records the phone's GPS position (latitude, longitude, accuracy, speed) about every two
seconds until the car disconnects. This happens even when the app is closed or not in use, so
trips are recorded without touching the phone. Android asks you for "Allow all the time"
location for this, after the app shows a full-screen explanation. Nothing is recorded when no
bound car is connected. "Save current location" on the Places screen takes one position when
you tap it.

The recorded track is used to work out the trip's distance, its start and end times, and
whether it started or ended at one of your saved places.

**Car data.** Through Android Auto the app reads the car's odometer and speed where the car
provides them, to get trip distances right. It stores the Bluetooth name and address of the
car you bind so it can tell when that car connects.

**What you enter.** Trips, fuel, service records, notes, amounts, vehicles, saved places and
preset buttons.

**Your account.** The server address, your email, and an access token for your server. The
token is stored encrypted on the phone. Your password is sent to your server once to sign in
and is not stored.

## What leaves the phone, and where it goes

- **To your Logbook server** (the address you entered): each finished trip (distance, start
  and end time, start and end coordinates, where the distance came from, purpose and vehicle),
  the entries you add or edit, your saved places, and odometer readings. The full GPS track is
  never uploaded.
- **Map tiles** for the place map come from OpenFreeMap (`tiles.openfreemap.org`). Those
  requests include the map area you are looking at, as any map tile request does.
- **Street addresses** for trip ends are looked up with Android's built-in geocoder, where the
  phone has one; which service answers depends on your phone. The address is kept on the phone
  and not uploaded.
- **Google Play build:** location comes from Google Play services' fused location provider,
  which is covered by Google's own privacy policy.
- **GitHub build:** the app checks this repository's releases on GitHub for updates. The
  request contains nothing about you beyond what any web request carries.

## What stays on the phone

- The GPS track of each trip. It is deleted 30 days after it was recorded.
- Street addresses of trip ends, and the app's settings.

## Keeping and deleting your data

- Entries and places on your server are kept until you delete them there or on the phone.
  As the server's operator, you control its data and backups.
- Signing out in Settings revokes the phone's access token on the server.
- Uninstalling the app, or clearing its storage in Android settings, deletes everything the
  app kept on the phone, including any GPS tracks.
- You can turn background location off at any time in Android settings. Automatic trips stop;
  you can still add trips by hand.

## Children

The app is a vehicle log and is not directed at children.

## Changes and contact

Changes to this policy are made in this file, and its history is public in this repository.
Questions: open an issue at https://github.com/0xnullsect0r/MileageTracker/issues.
