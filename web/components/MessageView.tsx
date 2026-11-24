import { ResultTable } from "./ResultTable";
import type { Message } from "./types";

const ERROR_HINTS: Record<string, string> = {
  table_not_permitted: "Your role can't read that table.",
  column_not_permitted: "Your role can't read some of the columns this needs.",
  forbidden_statement: "Only read-only SELECT queries are allowed.",
  rate_limited: "You're sending questions too quickly.",
  query_timeout: "The query took too long and was stopped.",
};

export function MessageView({ m }: { m: Message }) {
  const metaParts = m.meta
    ? [
        m.meta.model,
        m.meta.servedBy && m.meta.servedBy !== m.meta.modelId ? `served by ${m.meta.servedBy}` : null,
        m.meta.latencyMs != null ? `${(m.meta.latencyMs / 1000).toFixed(1)}s` : null,
        m.meta.costUsd != null ? `$${m.meta.costUsd.toFixed(4)}` : null,
        m.meta.requestId ? `req ${m.meta.requestId.slice(0, 8)}` : null,
      ].filter(Boolean)
    : [];

  return (
    <div className="space-y-3">
      <div className="flex justify-end">
        <div className="max-w-[85%] rounded-2xl rounded-br-sm bg-accent-strong/20 px-4 py-2 text-[15px]">
          {m.question}
        </div>
      </div>

      <div className="space-y-3 rounded-2xl rounded-tl-sm border border-line bg-panel/60 p-4">
        {m.sql && (
          <details className="group rounded-lg border border-line bg-ink/60">
            <summary className="cursor-pointer px-3 py-2 text-xs text-muted select-none marker:content-none">
              <span className="mr-1 inline-block transition-transform group-open:rotate-90">›</span>
              Generated SQL
              {m.attempts && m.attempts > 1 ? " · repaired after an error" : ""}
              {m.cached ? " · cached result" : ""}
            </summary>
            <pre className="overflow-x-auto border-t border-line px-3 py-2 font-mono text-xs leading-relaxed whitespace-pre-wrap text-sky-200">
              {m.sql}
            </pre>
            {m.explanation && <p className="border-t border-line px-3 py-2 text-xs text-muted">{m.explanation}</p>}
          </details>
        )}

        {m.columns && m.rows && <ResultTable columns={m.columns} rows={m.rows} truncated={m.truncated} />}

        {m.error ? (
          <div className="rounded-lg border border-rose-500/30 bg-rose-500/10 px-3 py-2 text-sm text-rose-200">
            <p className="font-medium">{ERROR_HINTS[m.error.code] ?? "The question couldn't be answered."}</p>
            <p className="mt-0.5 text-rose-200/80">{m.error.message}</p>
          </div>
        ) : (
          <p className={`text-[15px] leading-relaxed whitespace-pre-wrap ${m.streaming ? "caret" : ""}`}>
            {m.answer || (m.streaming && !m.sql ? "Writing SQL…" : "")}
          </p>
        )}

        {metaParts.length > 0 && !m.streaming && <p className="text-[11px] text-muted">{metaParts.join(" · ")}</p>}
      </div>
    </div>
  );
}
