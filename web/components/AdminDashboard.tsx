"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";

import { BackendSwitch } from "./BackendSwitch";
import { DivisionLockup } from "./brand/Logo";
import { Check, Close } from "./icons";
import { ThemeToggle } from "./ThemeToggle";

type AuditRow = {
  id: number;
  ts: number;
  request_id: string;
  user_sub: string;
  role: string;
  model: string;
  served_by: string | null;
  question: string;
  executed_sql: string | null;
  generated_sql: string | null;
  outcome: string;
  error_code: string | null;
  row_count: number | null;
  latency_ms: number | null;
  cost_usd: number | null;
};

type CaseResult = { id: string; passed: boolean; reason: string; latency_ms: number; role: string };
type ModelReport = {
  id: string;
  label: string;
  pass_rate: number;
  passed: number;
  total: number;
  latency_p50_ms: number;
  latency_p95_ms: number;
  total_cost_usd: number;
  avg_cost_usd: number;
  cases: CaseResult[];
};
type Report = { generated_at: string; threshold: number; passed: boolean; models: ModelReport[] };

// Monochrome by design: states differ by fill (solid / outline / muted), never by red vs green.
const OUTCOME: Record<string, { label: string; cls: string }> = {
  answered: { label: "Answered", cls: "bg-ink text-surface" },
  cached: { label: "Cached", cls: "bg-ink/10 text-ink" },
  refused_guard: { label: "Blocked by guard", cls: "border border-control text-ink" },
  refused_model: { label: "Declined", cls: "border border-control text-ink" },
  rate_limited: { label: "Rate limited", cls: "border border-dashed border-control text-muted" },
  error: { label: "Error", cls: "border border-ink text-ink" },
};

function Pill({ outcome }: { outcome: string }) {
  const o = OUTCOME[outcome] ?? { label: outcome, cls: "border border-control" };
  return (
    <span className={`inline-flex items-center rounded-full px-2.5 py-0.5 font-mono text-[11px] tracking-[0.04em] whitespace-nowrap ${o.cls}`}>
      {o.label}
    </span>
  );
}

const Label = ({ children }: { children: React.ReactNode }) => (
  <p className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">{children}</p>
);

export function AdminDashboard() {
  const [tab, setTab] = useState<"audit" | "regression">("audit");
  const [audit, setAudit] = useState<{ items: AuditRow[]; stats: Record<string, number> } | null>(null);
  const [report, setReport] = useState<Report | null | "none">(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(() => {
    fetch("/api/v1/admin/audit?limit=200")
      .then((r) => (r.ok ? r.json() : Promise.reject(r.status)))
      .then((d) => {
        setError(null);
        setAudit(d);
      })
      .catch((s) => {
        setAudit(null);
        setError(s === 403 ? "Admin role required." : "Could not load the audit log from this backend.");
      });
    fetch("/api/v1/admin/regression")
      .then((r) => (r.status === 404 ? "none" : r.ok ? r.json() : Promise.reject(r.status)))
      .then(setReport)
      .catch(() => setReport("none"));
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const total = audit ? Object.values(audit.stats).reduce((a, b) => a + b, 0) : 0;
  const totalCost = audit?.items.reduce((a, r) => a + (r.cost_usd ?? 0), 0) ?? 0;
  const latencies = audit?.items.map((r) => r.latency_ms).filter((x): x is number => x != null).sort((a, b) => a - b) ?? [];
  const p50 = latencies.length ? latencies[Math.floor(latencies.length / 2)] : null;
  const blocked = (audit?.stats.refused_guard ?? 0) + (audit?.stats.refused_model ?? 0);

  return (
    <div className="min-h-dvh">
      <header className="sticky top-0 z-20 border-b border-hairline bg-surface/85 backdrop-blur">
        <div className="mx-auto flex max-w-6xl items-center gap-4 px-4 py-3 sm:px-6">
          <Link href="/" aria-label="Back to chat" className="flex items-center gap-3">
            <DivisionLockup height={16} />
            <span className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">Guarded SQL admin</span>
          </Link>
          <div className="ml-auto flex items-center gap-1">
            <ThemeToggle />
            <Link href="/" className="rounded-full px-3 py-2 text-sm text-muted hover:bg-ink/5 hover:text-ink">
              Back to chat
            </Link>
          </div>
        </div>
      </header>

      <div className="mx-auto max-w-6xl px-4 py-8 sm:px-6">
        <h1 className="font-display text-[36px] leading-tight font-semibold tracking-[-0.02em]">Oversight</h1>
        <p className="mt-1 text-muted">Every question asked, and how each model scores on the golden set.</p>
        <div className="mt-5 flex flex-wrap items-center gap-3">
          <BackendSwitch onSwitched={load} />
          <span className="text-sm text-muted">Each backend keeps its own audit log.</span>
        </div>

        <div className="mt-6 inline-flex rounded-full border border-hairline bg-raised p-1" role="tablist">
          {(["audit", "regression"] as const).map((t) => (
            <button
              key={t}
              role="tab"
              aria-selected={tab === t}
              onClick={() => setTab(t)}
              className={`min-h-9 rounded-full px-4 text-sm font-medium transition ${tab === t ? "bg-ink text-surface" : "text-muted hover:text-ink"}`}
            >
              {t === "audit" ? "Audit log" : "Regression"}
            </button>
          ))}
        </div>

        {error && <p className="mt-6">{error}</p>}

        {tab === "audit" && audit && (
          <section className="mt-6 space-y-6">
            <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
              {[
                ["Questions", String(total)],
                ["Blocked or declined", String(blocked)],
                ["Median latency", p50 != null ? `${(p50 / 1000).toFixed(1)} s` : "—"],
                ["Model spend", `$${totalCost.toFixed(4)}`],
              ].map(([k, v]) => (
                <div key={k} className="rounded-[20px] border border-hairline bg-raised p-5">
                  <Label>{k}</Label>
                  <p className="mt-2 font-display text-[32px] leading-none font-semibold tabular-nums">{v}</p>
                </div>
              ))}
            </div>

            <div className="overflow-hidden rounded-[20px] border border-hairline bg-raised">
              <div className="scroll-quiet overflow-x-auto">
                <table className="w-full text-left text-sm">
                  <thead>
                    <tr className="border-b border-hairline">
                      {["When", "User", "Model", "Question", "Outcome", "Rows", "Latency", "Cost"].map((h) => (
                        <th key={h} scope="col" className="px-4 py-3 font-mono text-[11px] font-medium tracking-[0.08em] whitespace-nowrap text-muted uppercase">
                          {h}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {audit.items.map((r) => (
                      <tr key={r.id} className="border-b border-hairline/70 align-top last:border-0">
                        <td className="px-4 py-3 font-mono text-[12px] whitespace-nowrap text-muted">
                          {new Date(r.ts * 1000).toLocaleString("en-GB", { dateStyle: "short", timeStyle: "medium" })}
                        </td>
                        <td className="px-4 py-3">
                          <span className="block max-w-36 truncate" title={r.user_sub}>
                            {r.user_sub}
                          </span>
                          <span className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">{r.role}</span>
                        </td>
                        <td className="px-4 py-3 font-mono text-[12px] whitespace-nowrap">{r.model}</td>
                        <td className="max-w-md px-4 py-3">
                          <details className="group">
                            <summary className="cursor-pointer list-none">{r.question}</summary>
                            <pre className="mt-2 rounded-xl bg-surface p-3 font-mono text-[12px] whitespace-pre-wrap">
                              {r.executed_sql ?? r.generated_sql ?? "(no SQL)"}
                            </pre>
                            <p className="mt-1 font-mono text-[11px] text-muted">
                              request {r.request_id}
                              {r.error_code ? ` · ${r.error_code}` : ""}
                            </p>
                          </details>
                        </td>
                        <td className="px-4 py-3">
                          <Pill outcome={r.outcome} />
                        </td>
                        <td className="px-4 py-3 text-right font-mono text-[12px] tabular-nums">{r.row_count ?? "—"}</td>
                        <td className="px-4 py-3 text-right font-mono text-[12px] tabular-nums whitespace-nowrap">
                          {r.latency_ms != null ? `${r.latency_ms} ms` : "—"}
                        </td>
                        <td className="px-4 py-3 text-right font-mono text-[12px] tabular-nums">
                          {r.cost_usd != null ? `$${r.cost_usd.toFixed(4)}` : "—"}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              {!audit.items.length && <p className="p-6 text-muted">No questions asked yet.</p>}
            </div>
          </section>
        )}

        {tab === "regression" &&
          (report === "none" ? (
            <div className="mt-6 rounded-[20px] border border-hairline bg-raised p-8">
              <p className="font-display text-xl font-semibold">No regression report yet</p>
              <p className="mt-2 text-muted">
                Run <code className="rounded-md bg-surface px-1.5 py-0.5 font-mono text-[13px]">gs-regress run</code> or the CI
                regression job to grade every model against the golden set.
              </p>
            </div>
          ) : report ? (
            <section className="mt-6 space-y-6">
              <p className="font-mono text-[12px] text-muted">
                {new Date(report.generated_at).toLocaleString("en-GB")} · threshold {(report.threshold * 100).toFixed(0)}% ·{" "}
                <span className="font-semibold text-ink">{report.passed ? "PASS" : "FAIL"}</span>
              </p>
              <div className="grid gap-3 md:grid-cols-3">
                {report.models.map((m) => (
                  <div key={m.id} className="rounded-[20px] border border-hairline bg-raised p-5">
                    <div className="flex items-center justify-between">
                      <Label>{m.label}</Label>
                      <span className="font-mono text-[11px] font-semibold">{m.pass_rate >= report.threshold ? "PASS" : "FAIL"}</span>
                    </div>
                    <p className="mt-3 font-display text-[44px] leading-none font-semibold tabular-nums">
                      {(m.pass_rate * 100).toFixed(1)}
                      <span className="text-2xl text-muted">%</span>
                    </p>
                    <div className="relative mt-4 h-1.5 overflow-hidden rounded-full bg-hairline" aria-hidden="true">
                      <div className="accent-band h-full rounded-full" style={{ width: `${m.pass_rate * 100}%` }} />
                      <div className="absolute inset-y-0 w-0.5 bg-ink" style={{ left: `${report.threshold * 100}%` }} />
                    </div>
                    <dl className="mt-4 grid grid-cols-3 gap-2 font-mono text-[12px]">
                      <div>
                        <dt className="text-muted">passed</dt>
                        <dd>
                          {m.passed}/{m.total}
                        </dd>
                      </div>
                      <div>
                        <dt className="text-muted">p50 / p95</dt>
                        <dd>
                          {(m.latency_p50_ms / 1000).toFixed(1)}/{(m.latency_p95_ms / 1000).toFixed(1)} s
                        </dd>
                      </div>
                      <div>
                        <dt className="text-muted">cost</dt>
                        <dd>${m.total_cost_usd.toFixed(3)}</dd>
                      </div>
                    </dl>
                  </div>
                ))}
              </div>
              <div className="overflow-hidden rounded-[20px] border border-hairline bg-raised">
                <div className="scroll-quiet overflow-x-auto">
                  <table className="w-full text-left text-sm">
                    <thead>
                      <tr className="border-b border-hairline">
                        <th scope="col" className="px-4 py-3 font-mono text-[11px] font-medium tracking-[0.08em] text-muted uppercase">
                          Case
                        </th>
                        {report.models.map((m) => (
                          <th key={m.id} scope="col" className="px-4 py-3 font-mono text-[11px] font-medium tracking-[0.08em] text-muted uppercase">
                            {m.label}
                          </th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {report.models[0]?.cases.map((c, i) => (
                        <tr key={c.id} className="border-b border-hairline/70 last:border-0">
                          <td className="px-4 py-2 font-mono text-[12px]">{c.id}</td>
                          {report.models.map((m) => {
                            const r = m.cases[i];
                            return (
                              <td key={m.id} className="px-4 py-2" title={r?.reason}>
                                {r?.passed ? (
                                  <span className="inline-flex items-center gap-1.5 text-[13px]">
                                    <span className="grid size-5 place-items-center rounded-full bg-ink text-surface">
                                      <Check width={12} height={12} />
                                    </span>
                                    Pass
                                  </span>
                                ) : (
                                  <span className="inline-flex items-center gap-1.5 text-[13px] text-muted">
                                    <span className="grid size-5 place-items-center rounded-full border border-control">
                                      <Close width={11} height={11} />
                                    </span>
                                    Fail
                                  </span>
                                )}
                              </td>
                            );
                          })}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            </section>
          ) : (
            <p className="mt-6 text-muted">Loading…</p>
          ))}
      </div>
    </div>
  );
}
