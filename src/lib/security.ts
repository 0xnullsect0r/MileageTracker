/**
 * Request hardening used by the proxy (src/proxy.ts). Pure functions over
 * plain headers, so the tests exercise them without booting Next.
 *
 * Neither piece applies to /api/v1 or /api/health. The Android app talks to
 * /api/v1 with a bearer token and no Origin header, and the compose
 * healthcheck hits /api/health with curl — a cookie-oriented guard has
 * nothing to protect there and everything to break.
 */

/** Paths that are JSON-for-machines, never cookie-authenticated pages. */
const MACHINE_PATHS = ["/api/v1", "/api/health"];

export function isMachinePath(pathname: string): boolean {
  return MACHINE_PATHS.some((p) => pathname === p || pathname.startsWith(`${p}/`));
}

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

interface HeaderSource {
  get(name: string): string | null;
}

/**
 * Same-origin gate for state-changing requests (Server Actions, form
 * posts). The session cookie is already sameSite=lax and Next checks the
 * Origin of Server Actions itself; this is defence in depth, in one place.
 *
 * - Safe methods pass.
 * - /api/v1 and /api/health pass: bearer tokens, not cookies.
 * - With an Origin header (every browser sends one on POST), its host must
 *   match Host or X-Forwarded-Host. A cross-site page cannot set
 *   X-Forwarded-Host without a CORS preflight, so accepting it is safe and
 *   keeps a reverse proxy that rewrites Host working.
 * - `Origin: null` (sandboxed frames, some redirects) is refused.
 * - No Origin at all is a non-browser client; it passes unless
 *   Sec-Fetch-Site says the browser saw it as cross-site.
 *
 * Returns the reason to refuse, or null to let the request through.
 */
export function crossOriginRefusal(method: string, pathname: string, h: HeaderSource): string | null {
  if (SAFE_METHODS.has(method.toUpperCase())) return null;
  if (isMachinePath(pathname)) return null;

  const origin = h.get("origin");
  if (origin === null) {
    return h.get("sec-fetch-site") === "cross-site" ? "cross-site request without Origin" : null;
  }
  if (origin === "null") return "opaque Origin";

  let originHost: string;
  try {
    originHost = new URL(origin).host.toLowerCase();
  } catch {
    return "malformed Origin";
  }

  const allowed = [h.get("host"), h.get("x-forwarded-host")?.split(",")[0]]
    .filter((v): v is string => Boolean(v))
    .map((v) => v.trim().toLowerCase());
  if (allowed.length === 0) return "missing Host";
  return allowed.includes(originHost) ? null : `origin ${originHost} is not ${allowed.join(" / ")}`;
}

/**
 * Security headers for pages. Everything the web app loads is same-origin:
 * fonts are self-hosted by fontsource and bundled by Next, charts are SVG,
 * receipts stream from /attachments. There are no third-party scripts.
 *
 * Scripts: Next's App Router streams its payload in inline <script> tags.
 * With a per-request nonce (every page here renders dynamically), Next
 * reads it back from the request's CSP header and stamps it on its own
 * scripts, so nothing else inline can run. Without one (the tests, or a
 * caller that only wants the static headers) it falls back to
 * 'unsafe-inline'. Dev mode also needs 'unsafe-eval' for React's tooling.
 *
 * Styles keep 'unsafe-inline': React writes style attributes (chart
 * geometry, bar widths) that a nonce cannot cover.
 */
export function securityHeaders(
  env: { NODE_ENV?: string; COOKIE_SECURE?: string },
  nonce?: string,
): Record<string, string> {
  const dev = env.NODE_ENV !== "production";
  const scripts = nonce ? `'self' 'nonce-${nonce}' 'strict-dynamic'` : "'self' 'unsafe-inline'";
  const csp = [
    "default-src 'self'",
    `script-src ${scripts}${dev ? " 'unsafe-eval'" : ""}`,
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data: blob:",
    "font-src 'self' data:",
    `connect-src 'self'${dev ? " ws: wss:" : ""}`,
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ].join("; ");

  const headers: Record<string, string> = {
    "content-security-policy": csp,
    "x-content-type-options": "nosniff",
    "x-frame-options": "DENY",
    "referrer-policy": "same-origin",
    "permissions-policy": "camera=(), microphone=(), geolocation=(), usb=(), payment=(), interest-cohort=()",
  };
  // HSTS only when the app expects HTTPS. On a plain-HTTP LAN deployment
  // (COOKIE_SECURE=false) it would lock users out of their own server.
  if (env.COOKIE_SECURE !== "false") {
    headers["strict-transport-security"] = "max-age=31536000";
  }
  return headers;
}
