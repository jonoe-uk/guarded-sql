import { redirect } from "next/navigation";

import { Brand } from "@/components/Brand";
import { authMode } from "@/lib/config";
import { getViewer } from "@/lib/session";

export const dynamic = "force-dynamic";

const ROLES = [
  { id: "viewer", title: "Viewer", body: "Suppliers and projects only." },
  { id: "analyst", title: "Analyst", body: "All tables except invoice amounts." },
  { id: "admin", title: "Admin", body: "Everything, plus the audit log and regression dashboard." },
];

export default async function Login() {
  if (await getViewer()) redirect("/");

  return (
    <main className="flex min-h-screen items-center justify-center p-6">
      <div className="w-full max-w-md space-y-6">
        <div className="text-center">
          <Brand className="text-3xl" />
          <p className="mt-3 text-sm text-muted">
            Natural-language questions over a synthetic vendor dataset in Microsoft Fabric.
          </p>
        </div>

        {authMode === "auth0" ? (
          <div className="space-y-4 rounded-2xl border border-line bg-panel p-6">
            <a
              href="/auth/login"
              className="block rounded-xl bg-accent-strong px-4 py-3 text-center font-medium text-white"
            >
              Sign in
            </a>
            <p className="text-xs text-muted">
              Read-only demo accounts for each role (viewer, analyst, admin) are listed in the project README.
            </p>
          </div>
        ) : (
          <div className="space-y-3 rounded-2xl border border-line bg-panel p-6">
            <p className="text-xs tracking-wide text-muted uppercase">Local development: pick a role</p>
            {ROLES.map((r) => (
              <form key={r.id} action="/api/dev-login" method="post">
                <input type="hidden" name="role" value={r.id} />
                <button className="w-full rounded-xl border border-line px-4 py-3 text-left hover:border-accent/60">
                  <span className="font-medium">{r.title}</span>
                  <span className="block text-sm text-muted">{r.body}</span>
                </button>
              </form>
            ))}
          </div>
        )}
        <p className="text-center text-xs text-muted">A JONOE Technologies Ltd demo · all data is synthetic</p>
      </div>
    </main>
  );
}
