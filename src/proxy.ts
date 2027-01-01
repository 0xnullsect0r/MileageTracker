import { NextResponse, type NextRequest } from "next/server";
import { log } from "@/lib/log";
import { crossOriginRefusal, isMachinePath, securityHeaders } from "@/lib/security";

/**
 * Optimistic gate only (Next 16 calls this a Proxy; it was middleware).
 *
 * It checks for the PRESENCE of a session cookie so signed-out visitors are
 * redirected rather than rendering a shell. It deliberately does not touch
 * the database — this runs on every route including prefetches — and it does
 * NOT validate the session. Every page and Server Action re-checks
 * server-side via requireUser()/requireAdmin(); this is not authorization.
 *
 * It also refuses cross-origin state-changing requests and adds security
 * headers to pages (src/lib/security.ts).
 *
 * /api/v1 carries no cookie: devices send a bearer token, and every route
 * checks it with requireApiUser(). A redirect to /login would be useless
 * there, and the origin guard and page headers leave it (and /api/health)
 * exactly as the app and the compose healthcheck expect.
 */
const PUBLIC = ["/login", "/api/health", "/api/v1"];

export default function proxy(req: NextRequest) {
  const { pathname } = req.nextUrl;
  if (isMachinePath(pathname)) return NextResponse.next();

  const refusal = crossOriginRefusal(req.method, pathname, req.headers);
  if (refusal) {
    log("warn", { msg: "cross-origin request refused", method: req.method, path: pathname, reason: refusal });
    return new NextResponse("Cross-origin request refused.", { status: 403 });
  }

  const nonce = btoa(crypto.randomUUID());
  const headers = securityHeaders(process.env, nonce);

  let response: NextResponse;
  if (!isPublic(pathname) && !req.cookies.has("mt_session")) {
    const url = req.nextUrl.clone();
    url.pathname = "/login";
    url.search = pathname === "/" ? "" : `?next=${encodeURIComponent(pathname)}`;
    response = NextResponse.redirect(url);
  } else {
    // Next reads the nonce from the request's CSP header and puts it on the
    // inline scripts it renders.
    const forwarded = new Headers(req.headers);
    forwarded.set("content-security-policy", headers["content-security-policy"]!);
    response = NextResponse.next({ request: { headers: forwarded } });
  }

  for (const [name, value] of Object.entries(headers)) {
    // Receipts ship their own, stricter sandboxing CSP from the route.
    if (name === "content-security-policy" && pathname.startsWith("/attachments/")) continue;
    response.headers.set(name, value);
  }
  return response;
}

function isPublic(pathname: string): boolean {
  return PUBLIC.some((p) => pathname === p || pathname.startsWith(`${p}/`));
}

export const config = {
  matcher: ["/((?!_next/static|_next/image|favicon.ico|icon.svg|manifest.webmanifest).*)"],
};
