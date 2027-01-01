import { NextRequest } from "next/server";
import { describe, expect, it } from "vitest";
import proxy from "../src/proxy";
import { crossOriginRefusal, securityHeaders } from "../src/lib/security";

const BASE = "https://logbook.example.com";

function request(path: string, init: { method?: string; headers?: Record<string, string> } = {}) {
  return new NextRequest(new URL(path, BASE), {
    method: init.method ?? "GET",
    headers: { host: "logbook.example.com", ...init.headers },
  });
}

/** NextResponse.next() marks the response so Next carries on to the route. */
const passedThrough = (res: Response) => res.headers.get("x-middleware-next") === "1";

describe("proxy: same-origin guard", () => {
  it("leaves a bearer-token POST to /api/v1 alone (no Origin, no cookie)", () => {
    const res = proxy(
      request("/api/v1/entries", {
        method: "POST",
        headers: { authorization: "Bearer mt_abc123", "content-type": "application/json" },
      }),
    );
    expect(res.status).toBe(200);
    expect(passedThrough(res)).toBe(true);
    // Nor does it dress the JSON API up with page headers.
    expect(res.headers.get("content-security-policy")).toBeNull();
    expect(res.headers.get("strict-transport-security")).toBeNull();
  });

  it("leaves /api/v1 alone even when a foreign Origin is present", () => {
    const res = proxy(
      request("/api/v1/sync", {
        method: "POST",
        headers: { authorization: "Bearer mt_abc123", origin: "https://elsewhere.example" },
      }),
    );
    expect(passedThrough(res)).toBe(true);
  });

  it("leaves the compose healthcheck alone", () => {
    const res = proxy(request("/api/health"));
    expect(passedThrough(res)).toBe(true);
    expect(res.headers.get("content-security-policy")).toBeNull();
  });

  it("blocks a cross-origin cookie POST", () => {
    const res = proxy(
      request("/vehicles/new", {
        method: "POST",
        headers: { cookie: "mt_session=stolen", origin: "https://evil.example", "next-action": "abc" },
      }),
    );
    expect(res.status).toBe(403);
    expect(passedThrough(res)).toBe(false);
  });

  it("blocks a cross-origin login POST (login CSRF)", () => {
    const res = proxy(request("/login", { method: "POST", headers: { origin: "https://evil.example" } }));
    expect(res.status).toBe(403);
  });

  it("lets a same-origin cookie POST through", () => {
    const res = proxy(
      request("/vehicles/new", {
        method: "POST",
        headers: { cookie: "mt_session=ok", origin: BASE, "next-action": "abc" },
      }),
    );
    expect(passedThrough(res)).toBe(true);
  });

  it("adds security headers to pages", () => {
    const res = proxy(request("/", { headers: { cookie: "mt_session=ok" } }));
    const csp = res.headers.get("content-security-policy") ?? "";
    expect(csp).toContain("default-src 'self'");
    expect(csp).toContain("frame-ancestors 'none'");
    expect(res.headers.get("x-content-type-options")).toBe("nosniff");
    expect(res.headers.get("x-frame-options")).toBe("DENY");
    expect(res.headers.get("referrer-policy")).toBe("same-origin");
  });

  it("adds them to the sign-in redirect as well", () => {
    const res = proxy(request("/reports"));
    expect(res.status).toBe(307);
    expect(res.headers.get("x-frame-options")).toBe("DENY");
  });

  it("leaves the receipt route's own CSP in charge", () => {
    const res = proxy(request("/attachments/123", { headers: { cookie: "mt_session=ok" } }));
    expect(res.headers.get("content-security-policy")).toBeNull();
    expect(res.headers.get("x-content-type-options")).toBe("nosniff");
  });
});

describe("crossOriginRefusal", () => {
  const h = (kv: Record<string, string>) => new Headers(kv);

  it("passes safe methods whatever the origin", () => {
    expect(crossOriginRefusal("GET", "/", h({ origin: "https://evil.example", host: "a.test" }))).toBeNull();
  });

  it("accepts X-Forwarded-Host from a proxy that rewrites Host", () => {
    expect(
      crossOriginRefusal("POST", "/", h({ origin: "https://logbook.example.com", host: "app:3000", "x-forwarded-host": "logbook.example.com" })),
    ).toBeNull();
  });

  it("passes a non-browser POST with no Origin", () => {
    expect(crossOriginRefusal("POST", "/", h({ host: "a.test" }))).toBeNull();
  });

  it("refuses a cross-site POST that lost its Origin", () => {
    expect(crossOriginRefusal("POST", "/", h({ host: "a.test", "sec-fetch-site": "cross-site" }))).not.toBeNull();
  });

  it("refuses opaque and malformed origins", () => {
    expect(crossOriginRefusal("POST", "/", h({ host: "a.test", origin: "null" }))).not.toBeNull();
    expect(crossOriginRefusal("POST", "/", h({ host: "a.test", origin: "not a url" }))).not.toBeNull();
  });
});

describe("securityHeaders", () => {
  it("sends HSTS unless COOKIE_SECURE is false", () => {
    expect(securityHeaders({ NODE_ENV: "production" })["strict-transport-security"]).toBeDefined();
    expect(securityHeaders({ NODE_ENV: "production", COOKIE_SECURE: "true" })["strict-transport-security"]).toBeDefined();
    expect(securityHeaders({ NODE_ENV: "production", COOKIE_SECURE: "false" })["strict-transport-security"]).toBeUndefined();
  });

  it("allows eval only in development", () => {
    expect(securityHeaders({ NODE_ENV: "production" })["content-security-policy"]).not.toContain("unsafe-eval");
    expect(securityHeaders({ NODE_ENV: "development" })["content-security-policy"]).toContain("unsafe-eval");
  });
});

describe("proxy: script nonce", () => {
  it("issues a fresh nonce per request and hands it to Next on the request", () => {
    const a = proxy(request("/", { headers: { cookie: "mt_session=ok" } }));
    const b = proxy(request("/", { headers: { cookie: "mt_session=ok" } }));
    const nonceOf = (res: Response) => /'nonce-([^']+)'/.exec(res.headers.get("content-security-policy") ?? "")?.[1];
    expect(nonceOf(a)).toBeTruthy();
    expect(nonceOf(a)).not.toBe(nonceOf(b));
    expect(a.headers.get("content-security-policy")).not.toContain("'unsafe-inline' 'strict");
    // NextResponse.next({ request }) forwards overridden request headers.
    expect(a.headers.get("x-middleware-request-content-security-policy")).toContain(`'nonce-${nonceOf(a)}'`);
  });
});
