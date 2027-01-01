# Operations

Day-to-day running of a Logbook stack. Setup is in the [README](../README.md);
backups in [BACKUPS.md](BACKUPS.md); releases in [UPGRADING.md](UPGRADING.md).

## The stack

| Service | Role | Healthcheck |
|---|---|---|
| `app` | Next.js on port 3000 (published as `APP_PORT`). Runs migrations and bootstrap at start. | `GET /api/health` returns 200 |
| `db` | Postgres 17, volume `pgdata`. Not published. | `pg_isready` |
| `parser` | Reads `.numbers` uploads for the importer. Not published. | its own `/health` |
| `watchtower` | Pulls new `app` and `parser` images when `:latest` moves. | none |

`app` waits for `db` and `parser` to be healthy before it starts.

## Is it healthy?

```sh
docker compose ps                                 # every service "healthy"
curl -s localhost:3000/api/health                 # {"status":"ok","db":"ok",...}
curl -s 'localhost:3000/api/health?deep=1'        # adds migrations and parser
```

`/api/health` answers 503 only when the app cannot reach Postgres, which is
what the compose healthcheck acts on. `?deep=1` also reports how many
migrations are applied and whether the parser answers; a parser that is down
shows `"status":"degraded"` but still 200, because only imports need it. Point
an uptime monitor at the deep form if you want to hear about the parser too.

## Logs

```sh
docker compose logs -f app
docker compose logs --since 1h app | grep '"level":"warn"'
```

The app writes one JSON object per line (`level`, `ts`, `msg`, and fields
such as `userId`, `path`, `reason`). Worth knowing:

| `msg` | Means |
|---|---|
| `signed in` | A web sign-in; `userId` says who. |
| `sign-in failed` / `sign-in rate limited` | Wrong password, or the 8-in-15-minutes limit tripped. A stream of these from one `ip` is someone guessing. |
| `cross-origin request refused` | A form post from another site, or a reverse proxy rewriting `Host` without setting `X-Forwarded-Host`; see below. |
| `health: database unreachable` | Postgres is down or the password in `.env` no longer matches. |

An error page in the browser shows a *Reference* code; search the log for it
to find the full error.

## Reverse proxy

Anything that terminates TLS and forwards to `APP_PORT` works. It must:

- pass the original `Host`, or set `X-Forwarded-Host` to it. If neither
  matches the address in the browser, every form post is refused with 403
  and logged as `cross-origin request refused`.
- set `X-Forwarded-For` (overwriting, not appending a client's value), for
  sign-in rate limiting.
- allow request bodies up to `MAX_UPLOAD_MB` for imports and receipts.

Caddy does all of this by default (`reverse_proxy localhost:3000`). For
nginx:

```nginx
location / {
  proxy_pass http://127.0.0.1:3000;
  proxy_set_header Host $host;
  proxy_set_header X-Forwarded-For $remote_addr;
  proxy_set_header X-Forwarded-Proto $scheme;
  client_max_body_size 32m;
}
```

Serving plain HTTP on a LAN instead? Set `COOKIE_SECURE=false`, or the
browser will not keep the session cookie and the server sends HSTS.

## People and devices

- **Add someone / reset a password / make an admin:** `/admin/users`.
  Every change is recorded at `/admin/audit`.
- **A lost phone:** the owner opens *Your account → Devices* and revokes it;
  it stops syncing on its next request. An administrator can revoke all of
  someone's devices and web sessions at once by resetting their password.
- **Locked out of the only admin account:** set a new password directly.

  ```sh
  docker compose exec app node -e '
    const { hash } = require("@node-rs/argon2");
    hash(process.argv[1]).then((h) => console.log(h));
  ' 'a-new-long-password'
  docker compose exec db psql -U logbook -d logbook -c \
    "update users set password_hash = '<hash from above>', must_change_password = true where email = 'you@example.com';"
  ```

## When something is wrong

| Symptom | Look at |
|---|---|
| `app` keeps restarting | `docker compose logs app`: a failed migration or `DATABASE_URL`/password mismatch shows in the first lines. |
| Every save gives 403 | The proxy is not passing `Host` (see above). |
| Signed out after every click | `COOKIE_SECURE=true` over plain HTTP. |
| Import fails, everything else works | `docker compose ps parser` and the deep health check. |
| Phone says its token is invalid | It was revoked, the owner's password changed, or a backup older than the sign-in was restored. Sign in again in the app. |
| Disk filling | `docker system df`; old backups in `backups/`; `uploads` volume size. |
