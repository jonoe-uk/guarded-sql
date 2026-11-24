"use client";

import { useState } from "react";

import { BACKENDS } from "@/lib/backends";

import { MarkTile } from "./brand/Logo";
import { Alert, Check, Chevron, Copy } from "./icons";
import { ResultTable } from "./ResultTable";
import type { Message } from "./types";

const ERROR_HINTS: Record<string, string> = {
  table_not_permitted: "Your role can't read that table",
  column_not_permitted: "Your role can't read some of the columns this needs",
  forbidden_statement: "Only read-only questions are allowed",
  forbidden_function: "That query uses a function that isn't allowed",
  rate_limited: "You're asking questions too quickly",
  query_timeout: "The query took too long and was stopped",
  db_error: "The warehouse rejected the query",
};

const STEPS = ["Writing SQL", "Checking access", "Running query", "Summarising"] as const;

function stepFor(m: Message): number {
  if (m.columns) return 3;
  if (m.sql) return 2;
  return 0;
}

function Steps({ m }: { m: Message }) {
  const active = stepFor(m);
  return (
    <div className="space-y-3" aria-live="polite">
      <div className="slash-progress" />
      <ol className="flex flex-wrap gap-x-5 gap-y-1 font-mono text-[11px] tracking-[0.08em] uppercase">
        {STEPS.map((s, i) => (
          <li key={s} className={`flex items-center gap-1.5 ${i <= active ? "text-ink" : "text-muted"}`}>
            {i < active ? (
              <Check width={12} height={12} />
            ) : (
              <span className={`size-1.5 rounded-full ${i === active ? "bg-ink" : "bg-hairline"}`} />
            )}
            {s}
          </li>
        ))}
      </ol>
    </div>
  );
}

function SqlBlock({ m }: { m: Message }) {
  const [open, setOpen] = useState(false);
  const [copied, setCopied] = useState(false);
  if (!m.sql) return null;

  async function copy() {
    try {
      await navigator.clipboard.writeText(m.sql ?? "");
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    } catch {
      /* clipboard unavailable */
    }
  }

  return (
    <div className="overflow-hidden rounded-[20px] border border-hairline bg-raised">
      <div className="flex items-center gap-2 pr-2">
        <button
          type="button"
          onClick={() => setOpen((o) => !o)}
          aria-expanded={open}
          className="flex min-h-11 flex-1 items-center gap-2 px-5 text-left font-mono text-[11px] tracking-[0.08em] text-muted uppercase hover:text-ink"
        >
          <Chevron width={14} height={14} className={`transition-transform ${open ? "rotate-90" : ""}`} />
          Generated SQL
          {m.attempts && m.attempts > 1 ? <span className="normal-case tracking-normal">· repaired once</span> : null}
        </button>
        <button
          type="button"
          onClick={copy}
          className="grid size-9 place-items-center rounded-full text-muted hover:bg-ink/5 hover:text-ink"
          aria-label={copied ? "Copied" : "Copy SQL"}
        >
          {copied ? <Check width={16} height={16} /> : <Copy width={16} height={16} />}
        </button>
      </div>
      {open && (
        <div className="border-t border-hairline">
          <pre className="scroll-quiet overflow-x-auto px-5 py-4 font-mono text-[13px] leading-relaxed whitespace-pre-wrap">
            {m.sql}
          </pre>
          {m.explanation && m.explanation !== "scripted" && (
            <p className="border-t border-hairline px-5 py-3 text-sm text-muted">{m.explanation}</p>
          )}
        </div>
      )}
    </div>
  );
}

export function MessageView({ m }: { m: Message }) {
  const meta = m.meta
    ? [
        m.meta.backend ? `${BACKENDS[m.meta.backend].label} API` : null,
        m.meta.model,
        m.meta.servedBy && m.meta.servedBy !== m.meta.modelId ? `fallback: ${m.meta.servedBy}` : null,
        m.meta.latencyMs != null ? `${(m.meta.latencyMs / 1000).toFixed(1)} s` : null,
        m.meta.costUsd != null ? `$${m.meta.costUsd.toFixed(4)}` : null,
        m.meta.requestId ? `req ${m.meta.requestId.slice(0, 8)}` : null,
      ].filter(Boolean)
    : [];

  return (
    <article className="fade-up space-y-5">
      <div className="flex justify-end">
        <p className="max-w-[85%] rounded-[20px] rounded-br-md bg-ink px-4 py-2.5 text-[15px] leading-relaxed text-surface">
          {m.question}
        </p>
      </div>

      <div className="flex gap-3 sm:gap-4">
        <MarkTile className="mt-0.5 size-8 shrink-0" />
        <div className="min-w-0 flex-1 space-y-4">
          {m.streaming && <Steps m={m} />}
          <SqlBlock m={m} />
          {m.columns && m.rows && (
            <ResultTable
              columns={m.columns}
              rows={m.rows}
              truncated={m.truncated}
              elapsedMs={m.elapsedMs}
              cached={m.cached}
            />
          )}

          {m.error ? (
            <div role="alert" className="flex gap-3 rounded-[20px] border border-control bg-raised px-5 py-4">
              <Alert className="mt-0.5 shrink-0 text-ink" />
              <div className="text-sm">
                <p className="font-medium">{ERROR_HINTS[m.error.code] ?? "This question couldn't be answered"}</p>
                <p className="mt-1 text-muted">{m.error.message}</p>
              </div>
            </div>
          ) : (
            (m.answer || (m.streaming && m.columns)) && (
              <p className={`text-base leading-[1.65] whitespace-pre-wrap ${m.streaming ? "caret" : ""}`}>{m.answer}</p>
            )
          )}

          {meta.length > 0 && !m.streaming && (
            <p className="font-mono text-[11px] tracking-[0.04em] text-muted">{meta.join("  ·  ")}</p>
          )}
        </div>
      </div>
    </article>
  );
}
