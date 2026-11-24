import type { Cell } from "./types";

const fmt = new Intl.NumberFormat("en-GB", { maximumFractionDigits: 2 });

function render(v: Cell): string {
  if (v === null) return "—";
  if (typeof v === "number") return fmt.format(v);
  if (typeof v === "boolean") return v ? "Yes" : "No";
  return v;
}

const label = (c: string) => c.replace(/_/g, " ");

export function ResultTable({
  columns,
  rows,
  truncated,
  elapsedMs,
  cached,
}: {
  columns: string[];
  rows: Cell[][];
  truncated?: boolean;
  elapsedMs?: number;
  cached?: boolean;
}) {
  const numeric = columns.map((_, j) => rows.length > 0 && rows.every((r) => r[j] === null || typeof r[j] === "number"));

  return (
    <div className="overflow-hidden rounded-[20px] border border-hairline bg-raised">
      {rows.length === 0 ? (
        <p className="px-5 py-6 text-sm text-muted">No matching records.</p>
      ) : (
        <div className="scroll-quiet max-h-[22rem] overflow-auto">
          <table className="w-full border-collapse text-left text-sm">
            <thead className="sticky top-0 z-10 bg-raised">
              <tr>
                {columns.map((c, j) => (
                  <th
                    key={c}
                    scope="col"
                    className={`border-b border-hairline px-5 py-3 font-mono text-[11px] font-medium tracking-[0.08em] whitespace-nowrap text-muted uppercase ${
                      numeric[j] ? "text-right" : ""
                    }`}
                  >
                    {label(c)}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.map((r, i) => (
                <tr key={i} className="transition-colors hover:bg-ink/[0.03]">
                  {r.map((v, j) => (
                    <td
                      key={j}
                      className={`border-b border-hairline/70 px-5 py-2.5 whitespace-nowrap ${
                        numeric[j] ? "text-right font-mono text-[13px] tabular-nums" : ""
                      } ${v === null ? "text-muted" : ""}`}
                    >
                      {render(v)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 px-5 py-2.5 font-mono text-[11px] tracking-[0.08em] text-muted uppercase">
        <span>
          {rows.length} row{rows.length === 1 ? "" : "s"}
        </span>
        {elapsedMs != null && <span>{cached ? "cached" : `${elapsedMs} ms`}</span>}
        {truncated && <span>capped at row limit</span>}
      </div>
    </div>
  );
}
