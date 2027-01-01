import Link from "next/link";
import { Label, Rule, buttonClass } from "@/components/ui";

export default function NotFound() {
  return (
    <main className="mx-auto max-w-[1400px] px-4 py-16 sm:px-8">
      <div className="max-w-xl">
        <Label>
          <span className="num">404</span>
        </Label>
        <h1 className="mt-2 text-[2rem] font-semibold tracking-tight">Nothing at this address.</h1>
        <Rule className="mt-6" />
        <p className="mt-4 text-ink-muted">
          The link may be mistyped, or the vehicle or entry it pointed to has been archived or deleted.
        </p>
        <div className="mt-8">
          <Link href="/" className={buttonClass()}>
            Back to the garage
          </Link>
        </div>
      </div>
    </main>
  );
}
