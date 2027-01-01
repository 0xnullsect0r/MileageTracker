# Security

## Reporting a vulnerability

Open a private [GitHub security advisory](https://github.com/0xnullsect0r/MileageTracker/security/advisories/new)
rather than a public issue. Say which version you found it on (the image tag,
or `sha-…` build) and how to reproduce it.

## The shape of the thing

One self-hosted garage per `docker compose` stack, behind a reverse proxy the
operator runs and which terminates TLS. Everyone signed in shares the garage;
administrators manage accounts. The Android app talks to the same server over
`/api/v1` with a per-device token.

## What the app trusts

- **Your reverse proxy.** With `TRUST_PROXY=true` (the default) the app takes
  the client address from `X-Forwarded-For` for sign-in rate limiting. The
  proxy must overwrite that header, not pass through a client's.
- **The compose network.** Postgres and the parser are not published to the
  host; only the app's port is.
- **Administrators.** They can add, remove and reset anyone.

## What it does not trust

- **Uploaded spreadsheets.** `.numbers` files are parsed by the `parser`
  sidecar: read-only filesystem, all capabilities dropped,
  `no-new-privileges`, a 512 MB memory cap, no volumes and no database
  credentials. A compromised parser can crash; it cannot read the log.
- **Receipts and photos.** Size-capped (`MAX_UPLOAD_MB`), identified by their
  first bytes against an allowlist (JPEG, PNG, WebP, PDF) rather than by
  name or declared type, stored under generated names, served only to
  signed-in users, and sent back with `nosniff` and a sandboxing CSP.
- **Browser requests from other sites.** See *Requests* below.

## Accounts and sessions

- Passwords are hashed with argon2id. None is ever logged or written to the
  audit log. The first administrator must choose a new password at first
  sign-in, and bootstrap refuses to create that account from the
  `.env.example` placeholder password in production.
- Sessions live in Postgres. The cookie (`mt_session`: `HttpOnly`,
  `SameSite=Lax`, `Secure` unless `COOKIE_SECURE=false`) carries a random
  token; the table stores only its SHA-256.
- Failed sign-ins are limited to 8 per 15 minutes per IP address and per
  account, on the web and on `/api/v1/auth/token`.
- Changing your password, an administrator resetting it, or deleting the
  account ends every web session **and** revokes every device token for that
  person immediately.

## Devices (`/api/v1`)

- Signing in from the Android app mints a device token (`lb_…`). The phone
  keeps it; the server keeps only its SHA-256, with the device name and when
  it last synced.
- Every `/api/v1` route checks the token itself. A person who still has to
  change their first password is refused until they do it on the web.
- **Revoking a device:** *Your account → Devices → Revoke*. The token stops
  working on its next request. A lost phone is revoked there, or all of a
  person's devices at once by changing their password.

## Requests

Applied in `src/proxy.ts` (logic in `src/lib/security.ts`), on every route
except `/api/v1/**` and `/api/health`, which are machine endpoints that carry
no cookie:

- **Same-origin guard.** A POST or other state-changing request whose
  `Origin` matches neither `Host` nor `X-Forwarded-Host` is refused with 403,
  as is `Origin: null` or a cross-site request that lost its Origin. This sits
  on top of `SameSite=Lax` and Next's own Server Action origin check.
- **Content-Security-Policy.** `default-src 'self'`; scripts only with a
  per-request nonce; `frame-ancestors 'none'`, `form-action 'self'`,
  `base-uri 'self'`, `object-src 'none'`. Styles allow `'unsafe-inline'`
  because React writes style attributes. Nothing is loaded from a third
  party: fonts are self-hosted.
- `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`,
  `Referrer-Policy: same-origin`, and a `Permissions-Policy` that turns off
  camera, microphone, geolocation, USB and payment APIs.
- `Strict-Transport-Security` unless `COOKIE_SECURE=false` (plain HTTP on a
  LAN, where HSTS would lock people out).

## Audit log

Account changes by administrators (create, reset password, change role,
delete) are recorded with the acting user's id and shown read-only at
`/admin/audit`.

## Out of scope

- Isolation between people in the same garage: everyone signed in sees
  and can edit every vehicle.
- Denial of service by a signed-in user.
- A compromised host, Docker daemon or reverse proxy. Watchtower holds the
  Docker socket by design.
