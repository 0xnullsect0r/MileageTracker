"use client";

import Link from "next/link";
import { useEffect } from "react";
import { Label, Rule, buttonClass } from "@/components/ui";

/**
 * Error boundary for every page. No stack trace reaches the browser: the
 * digest is the handle to find the full error in `docker compose logs app`.
 */
export default function ErrorPage({ error, reset }: { error: Error & { digest?: string }; reset: () => void }) {
  useEffect(() => {
    console.error(error);
  }, [error]);

  return (
    <main className="mx-auto max-w-[1400px] px-4 py-16 sm:px-8">
      <div className="max-w-xl">
        <Label>Error</Label>
        <h1 className="mt-2 text-[2rem] font-semibold tracking-tight">This page didn't load.</h1>
        <Rule className="mt-6" />
        <p className="mt-4 text-ink-muted">
          Nothing you entered has been lost. Try again; if it keeps happening, the server log has the
          details.
        </p>
        {error.digest && (
          <p className="mt-2 text-sm text-ink-muted">
            Reference <span className="num">{error.digest}</span>
          </p>
        )}
        <div className="mt-8 flex flex-wrap items-center gap-x-6 gap-y-2">
          <button type="button" onClick={reset} className={buttonClass("primary")}>
            Try again
          </button>
          <Link href="/" className={buttonClass("quiet")}>
            Back to the garage
          </Link>
        </div>
      </div>
    </main>
  );
}
