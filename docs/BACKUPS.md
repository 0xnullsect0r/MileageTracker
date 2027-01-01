# Backups

Two things hold data, and both need backing up together:

| Volume | What is in it |
|---|---|
| `pgdata` | Postgres: every vehicle, entry, reminder, document, place, account and device token. |
| `uploads` | Receipts and vehicle photos (`UPLOAD_DIR`, `/app/uploads` in the container). Rows in `entry_attachments` point at these files by name. |

Everything else (the images, `node_modules`, the parser) is rebuilt from the
release. Keep a copy of `.env` somewhere safe as well; without
`POSTGRES_PASSWORD` a restored volume is awkward to open.

Run these from the checkout that holds `docker-compose.yml`, so the project
name, and therefore the volume names, match.

## Taking a backup

```sh
mkdir -p backups
stamp=$(date +%F)

# Database: a consistent logical dump, taken while the app keeps running.
docker compose exec -T db pg_dump -U logbook -Fc logbook > "backups/logbook-$stamp.dump"

# Receipts and photos.
docker compose exec -T app tar -C /app/uploads -cf - . > "backups/uploads-$stamp.tar"
```

`-Fc` is Postgres's compressed custom format; restore it with `pg_restore`.
Use the user and database names from your `.env` if you changed them.

### Every night

A crontab line on the host (`crontab -e`), keeping two weeks:

```cron
30 3 * * * cd /srv/MileageTracker && mkdir -p backups && docker compose exec -T db pg_dump -U logbook -Fc logbook > backups/logbook-$(date +\%F).dump && docker compose exec -T app tar -C /app/uploads -cf - . > backups/uploads-$(date +\%F).tar && find backups -mtime +14 -delete
```

Copy `backups/` off the machine too: a backup on the same disk is not one.

### Before an upgrade

Watchtower installs new releases on its own and migrations run as the new
container starts. Migrations are forward-only, so the dump is your way back.
If you want one before each release, pin `IMAGE_TAG` (see
[UPGRADING.md](UPGRADING.md)), take a backup, then move the pin.

## Restoring

This replaces what is there. Stop the app first so nothing writes mid-restore.

```sh
docker compose stop app
docker compose exec -T db pg_restore -U logbook -d logbook --clean --if-exists < backups/logbook-2026-12-01.dump
docker compose run --rm --no-deps -T --entrypoint sh app -c 'rm -rf /app/uploads/* && tar -C /app/uploads -xf -' < backups/uploads-2026-12-01.tar
docker compose start app
```

On start the app applies any migrations newer than the dump, so restoring an
older backup onto a newer release works. Restoring a dump taken by a *newer*
release onto an older one does not; pin `IMAGE_TAG` to at least that version
first.

Device tokens are part of the database. After restoring an old dump, phones
signed in after that dump will be told their token is invalid and need to
sign in again; a token revoked after the dump comes back to life, so revoke
it again under *Your account → Devices*.

## Check that it works

A backup you have never restored is a hope. Every few months, restore the
latest one into a throwaway stack and sign in:

```sh
mkdir /tmp/logbook-drill && cp docker-compose.yml .env /tmp/logbook-drill/
cd /tmp/logbook-drill
echo "APP_PORT=3999" >> .env
docker compose -p logbook-drill up -d db
docker compose -p logbook-drill exec -T db sh -c 'until pg_isready -U logbook; do sleep 1; done'
docker compose -p logbook-drill exec -T db pg_restore -U logbook -d logbook < /srv/MileageTracker/backups/logbook-$(date +%F).dump
docker compose -p logbook-drill up -d app
# Open http://<server>:3999, sign in, check the latest entries are there.
docker compose -p logbook-drill down -v && rm -rf /tmp/logbook-drill
```

Its own project name gives it its own volumes, so the real stack is never
touched.
