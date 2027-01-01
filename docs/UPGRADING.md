# Upgrading

## How a release reaches a server

1. A version tag (`v1.4.0`) is pushed. The Release workflow typechecks,
   tests, builds the `app` and `parser` images, publishes them to GHCR as
   `:1.4.0`, `:sha-…` and `:latest`, and cuts a GitHub Release.
2. On a server following `latest` (the default `IMAGE_TAG`), watchtower
   notices within `WATCHTOWER_POLL_INTERVAL` seconds, pulls the new images,
   and recreates `app` and `parser` with their existing settings. Postgres is
   never touched.
3. The new `app` applies any pending migrations, runs bootstrap (idempotent),
   then starts serving. Until the healthcheck passes, compose reports it
   starting.

Pre-release tags (`v1.4.0-rc.1`) are published under their own version only
and never move `:latest`.

Changes to `docker-compose.yml` itself are not shipped by watchtower. `git
pull` brings them, and the `.githooks/post-merge` hook (enabled with `git
config core.hooksPath .githooks`) runs `docker compose up -d` when that file
changed.

## Migrations

- They live in `drizzle/` and run in order at every start; the applied ones
  are recorded in `drizzle.__drizzle_migrations`. `/api/health?deep=1`
  shows how many are applied.
- They are forward-only. There are no down migrations: the way back from a
  bad release is the backup taken before it.
- A migration that fails stops the container before it serves anything, and
  the old data is left as it was up to the failed statement. Check
  `docker compose logs app`, then pin the previous version (below) and
  restore the pre-upgrade dump if the schema was partly changed.

## Controlling when it happens

Pin a version in `.env`, then apply it:

```sh
IMAGE_TAG=1.3.0
```

```sh
docker compose up -d
```

A pinned tag never moves, so watchtower leaves it alone. To upgrade on your
own schedule: take a backup ([BACKUPS.md](BACKUPS.md)), set the next
version, `docker compose up -d`, check `docker compose ps` and sign in. Set
`IMAGE_TAG=latest` again to go back to automatic updates.

## Rolling back

```sh
docker compose exec -T db pg_dump -U logbook -Fc logbook > backups/before-rollback.dump
# in .env: IMAGE_TAG=<the last good version>
docker compose up -d
```

An older image runs fine against a newer schema only when the newer
migrations just added things. If the release changed or removed columns the
old code uses, restore the dump taken before the upgrade as well.

## The Android app

The phone app and the server talk through `/api/v1`. Changes there are
meant to be additive (new fields and routes; existing ones keep their
meaning), so update the server before, or together with, the app: a newer
app may rely on something an older server does not have yet.

Devices stay signed in across server upgrades; their tokens are in the
database. Restoring an older backup can undo recent sign-ins or revocations;
see [BACKUPS.md](BACKUPS.md).
