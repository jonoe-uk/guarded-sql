import { redirect } from "next/navigation";

import { DivisionLockup } from "@/components/brand/Logo";
import { Chevron, Database, Gauge, Shield } from "@/components/icons";
import { ThemeToggle } from "@/components/ThemeToggle";
import { authMode } from "@/lib/config";
import { getViewer } from "@/lib/session";

export const dynamic = "force-dynamic";

const ROLES = [
  { id: "viewer", title: "Viewer", body: "Suppliers and projects only" },
  { id: "analyst", title: "Analyst", body: "All tables except invoice amounts" },
  { id: "admin", title: "Admin", body: "Everything, plus the audit log and regression results" },
];

const POINTS = [
  { icon: Database, title: "Plain English to T-SQL", body: "Questions become a single read-only query on a Fabric Warehouse." },
  { icon: Shield, title: "Checked before it runs", body: "Every query is parsed and limited to the tables and columns your role allows." },
  { icon: Gauge, title: "Measured, not guessed", body: "A 40-question golden set grades each model on results, in CI." },
];

export default async function Login() {
  if (await getViewer()) redirect("/");

  return (
    <main className="relative grid min-h-dvh lg:grid-cols-[1.1fr_1fr]">
      <ThemeToggle className="absolute top-4 right-4 z-10" />

      <section className="flex flex-col justify-between gap-12 border-hairline px-6 py-10 sm:px-12 lg:border-r lg:py-14">
        <DivisionLockup height={26} className="self-start" />

        <div className="max-w-xl">
          <p className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">Guarded SQL · public demo · synthetic data</p>
          <h1 className="mt-5 font-display text-[clamp(2.5rem,6vw,4rem)] leading-[1.04] font-semibold tracking-[-0.02em]">
            Your data, in plain English.
          </h1>
          <div className="accent-band mt-8 h-2 w-24 rounded-full" aria-hidden="true" />
          <ul className="mt-10 space-y-6">
            {POINTS.map(({ icon: Icon, title, body }) => (
              <li key={title} className="flex gap-4">
                <span className="grid size-10 shrink-0 place-items-center rounded-full border border-hairline bg-raised">
                  <Icon />
                </span>
                <div>
                  <p className="font-medium">{title}</p>
                  <p className="mt-0.5 text-muted">{body}</p>
                </div>
              </li>
            ))}
          </ul>
        </div>

        <p className="font-mono text-[11px] tracking-[0.04em] text-muted">
          JONOE Technologies Ltd · all data is synthetic
        </p>
      </section>

      <section className="flex items-center justify-center bg-raised px-6 py-12 sm:px-12">
        <div className="w-full max-w-sm">
          <h2 className="font-display text-[28px] leading-tight font-semibold tracking-[-0.01em]">Sign in</h2>

          {authMode === "auth0" ? (
            <div className="mt-6 space-y-4">
              { }
              <a
                href="/auth/login"
                className="flex min-h-12 items-center justify-center rounded-full bg-ink px-6 font-medium text-surface transition hover:opacity-90"
              >
                Continue
              </a>
              <p className="text-sm text-muted">
                Read-only demo accounts for each role are listed in the project README.
              </p>
            </div>
          ) : (
            <>
              <p className="mt-2 text-muted">Local development: choose a role to explore.</p>
              <div className="mt-6 space-y-3">
                {ROLES.map((r) => (
                  <form key={r.id} action="/api/dev-login" method="post">
                    <input type="hidden" name="role" value={r.id} />
                    <button className="group flex w-full items-center gap-4 rounded-[20px] border border-control bg-surface px-5 py-4 text-left transition hover:border-ink">
                      <span className="flex-1">
                        <span className="block font-display text-[17px] font-semibold">{r.title}</span>
                        <span className="mt-0.5 block text-sm text-muted">{r.body}</span>
                      </span>
                      <Chevron className="text-muted transition group-hover:translate-x-0.5 group-hover:text-ink" />
                    </button>
                  </form>
                ))}
              </div>
            </>
          )}
        </div>
      </section>
    </main>
  );
}
