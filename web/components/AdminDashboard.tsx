"use client";

import Link from "next/link";
import { useEffect, useState } from "react";

import { Brand } from "./Brand";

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

const OUTCOME_STYLE: Record<string, string> = {
  answered: "text-emerald-300",
  cached: "text-emerald-300",
  refused_guard: "text-amber-300",
  refused_model: "text-amber-300",
  rate_limited: "text-amber-300",
  error: "text-rose-300",
};

export function AdminDashboard() {
  const [tab, setTab] = useState<"audit" | "regression">("audit");
  const [audit, setAudit] = useState<{ items: AuditRow[]; stats: Record<string, number> } | null>(null);
  const [report, setReport] = useState<Report | null | "none">(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    fetch("/api/v1/admin/audit?limit=200")
      .then((r) => (r.ok ? r.json() : Promise.reject(r.status)))
      .then(setAudit)
      .catch((s) => setError(s === 403 ? "Admin role required." : "Could not load the audit log."));
    fetch("/api/v1/admin/regression")
      .then((r) => (r.status === 404 ? "none" : r.ok ? r.json() : Promise.reject(r.status)))
      .then(setReport)
      .catch(() => setReport("none"));
  }, []);

  return (
    <div className="mx-auto max-w-6xl px-4 py-6">
      <header className="mb-6 flex items-center justify-between">
        <div className="flex items-center gap-4">
          <Brand className="text-lg" />
          <span className="text-sm text-muted">Admin</span>
        </div>
        <Link href="/" className="text-sm text-muted hover:text-white">
          ← Back to chat
        </Link>
      </header>

      <div className="mb-4 flex gap-1 rounded-lg border border-line bg-panel p-1 text-sm" role="tablist">
        {(["audit", "regression"] as const).map((t) => (
          <button
            key={t}
            role="tab"
            aria-selected={tab === t}
            onClick={() => setTab(t)}
            className={`rounded-md px-3 py-1.5 ${tab === t ? "bg-white/10" : "text-muted hover:text-white"}`}
          >
            {t === "audit" ? "Audit log" : "Regression dashboard"}
          </button>
        ))}
      </div>

      {error && <p className="text-rose-300">{error}</p>}

      {tab === "audit" && audit && (
        <section className="space-y-4">
          <div className="flex flex-wrap gap-2">
            {Object.entries(audit.stats).map(([k, v]) => (
              <span key={k} className="rounded-lg border border-line bg-panel px-3 py-1.5 text-sm">
                <span className={OUTCOME_STYLE[k] ?? ""}>{k}</span> <span className="tabular-nums">{v}</span>
              </span>
            ))}
          </div>
          <div className="overflow-x-auto rounded-lg border border-line">
            <table className="w-full text-left text-sm">
              <thead className="bg-panel text-muted">
                <tr>
                  {["Time", "User", "Role", "Model", "Question", "Outcome", "Rows", "Latency", "Cost"].map((h) => (
                    <th key={h} className="px-3 py-2 font-medium whitespace-nowrap">
                      {h}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {audit.items.map((r) => (
                  <tr key={r.id} className="border-t border-line align-top">
                    <td className="px-3 py-2 whitespace-nowrap text-muted">
                      {new Date(r.ts * 1000).toLocaleString("en-GB")}
                    </td>
                    <td className="max-w-32 truncate px-3 py-2" title={r.user_sub}>
                      {r.user_sub}
                    </td>
                    <td className="px-3 py-2">{r.role}</td>
                    <td className="px-3 py-2 whitespace-nowrap">{r.model}</td>
                    <td className="max-w-md px-3 py-2">
                      <details>
                        <summary className="cursor-pointer">{r.question}</summary>
                        <pre className="mt-1 font-mono text-xs whitespace-pre-wrap text-sky-200">
                          {r.executed_sql ?? r.generated_sql ?? "(no SQL)"}
                        </pre>
                        <p className="mt-1 text-[11px] text-muted">request {r.request_id}</p>
                      </details>
                    </td>
                    <td className={`px-3 py-2 whitespace-nowrap ${OUTCOME_STYLE[r.outcome] ?? ""}`}>
                      {r.outcome}
                      {r.error_code ? ` (${r.error_code})` : ""}
                    </td>
                    <td className="px-3 py-2 tabular-nums">{r.row_count ?? "—"}</td>
                    <td className="px-3 py-2 tabular-nums">{r.latency_ms != null ? `${r.latency_ms} ms` : "—"}</td>
                    <td className="px-3 py-2 tabular-nums">{r.cost_usd != null ? `$${r.cost_usd.toFixed(4)}` : "—"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!audit.items.length && <p className="p-4 text-sm text-muted">No questions asked yet.</p>}
          </div>
        </section>
      )}

      {tab === "regression" &&
        (report === "none" ? (
          <p className="text-muted">
            No regression report yet. Run <code className="font-mono">jq-regress run</code> to create one.
          </p>
        ) : report ? (
          <section className="space-y-6">
            <p className="text-sm text-muted">
              Generated {new Date(report.generated_at).toLocaleString("en-GB")} · threshold{" "}
              {(report.threshold * 100).toFixed(0)}% ·{" "}
              <span className={report.passed ? "text-emerald-300" : "text-rose-300"}>
                {report.passed ? "PASS" : "FAIL"}
              </span>
            </p>
            <div className="grid gap-3 sm:grid-cols-3">
              {report.models.map((m) => (
                <div key={m.id} className="rounded-xl border border-line bg-panel p-4">
                  <p className="text-sm text-muted">{m.label}</p>
                  <p
                    className={`text-3xl font-semibold tabular-nums ${
                      m.pass_rate >= report.threshold ? "text-emerald-300" : "text-rose-300"
                    }`}
                  >
                    {(m.pass_rate * 100).toFixed(1)}%
                  </p>
                  <p className="mt-1 text-xs text-muted">
                    {m.passed}/{m.total} · p50 {(m.latency_p50_ms / 1000).toFixed(1)}s · p95{" "}
                    {(m.latency_p95_ms / 1000).toFixed(1)}s · ${m.total_cost_usd.toFixed(4)} total
                  </p>
                </div>
              ))}
            </div>
            <div className="overflow-x-auto rounded-lg border border-line">
              <table className="w-full text-left text-sm">
                <thead className="bg-panel text-muted">
                  <tr>
                    <th className="px-3 py-2 font-medium">Case</th>
                    {report.models.map((m) => (
                      <th key={m.id} className="px-3 py-2 font-medium">
                        {m.label}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {report.models[0]?.cases.map((c, i) => (
                    <tr key={c.id} className="border-t border-line">
                      <td className="px-3 py-1.5 font-mono text-xs">{c.id}</td>
                      {report.models.map((m) => {
                        const r = m.cases[i];
                        return (
                          <td key={m.id} className="px-3 py-1.5" title={r?.reason}>
                            {r?.passed ? <span className="text-emerald-300">✓</span> : <span className="text-rose-300">✗</span>}
                          </td>
                        );
                      })}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>
        ) : (
          <p className="text-muted">Loading…</p>
        ))}
    </div>
  );
}
