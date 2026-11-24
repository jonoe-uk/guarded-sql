import type { Cell } from "./types";

const fmt = new Intl.NumberFormat("en-GB", { maximumFractionDigits: 2 });

function render(v: Cell): string {
  if (v === null) return "—";
  if (typeof v === "number") return fmt.format(v);
  if (typeof v === "boolean") return v ? "Yes" : "No";
  return v;
}

export function ResultTable({
  columns,
  rows,
  truncated,
}: {
  columns: string[];
  rows: Cell[][];
  truncated?: boolean;
}) {
  if (!rows.length) return <p className="text-sm text-muted">No rows returned.</p>;
  return (
    <div className="overflow-hidden rounded-lg border border-line">
      <div className="max-h-80 overflow-auto">
        <table className="w-full border-collapse text-left text-sm">
          <thead className="sticky top-0 bg-panel">
            <tr>
              {columns.map((c) => (
                <th key={c} className="border-b border-line px-3 py-2 font-medium whitespace-nowrap text-muted">
                  {c}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((r, i) => (
              <tr key={i} className="odd:bg-white/[0.02]">
                {r.map((v, j) => (
                  <td
                    key={j}
                    className={`border-b border-line/60 px-3 py-1.5 whitespace-nowrap ${
                      typeof v === "number" ? "text-right tabular-nums" : ""
                    }`}
                  >
                    {render(v)}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="flex justify-between border-t border-line bg-panel px-3 py-1.5 text-xs text-muted">
        <span>
          {rows.length} row{rows.length === 1 ? "" : "s"}
        </span>
        {truncated && <span>Result capped by the row limit</span>}
      </div>
    </div>
  );
}
