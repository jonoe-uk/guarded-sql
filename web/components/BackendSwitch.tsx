"use client";

import { useEffect, useState } from "react";

import { type BackendId, type BackendOption } from "@/lib/backends";

/**
 * Segmented control for choosing which API answers: the Python (FastAPI) or Java (Spring Boot) backend.
 * Both expose the same contract; the choice is stored server-side in a cookie the BFF proxy reads.
 */
export function BackendSwitch({
  onSwitched,
  disabled,
  className = "",
}: {
  onSwitched?: (backend: BackendId) => void;
  disabled?: boolean;
  className?: string;
}) {
  const [options, setOptions] = useState<BackendOption[]>([]);
  const [current, setCurrent] = useState<BackendId | null>(null);
  const [pending, setPending] = useState<BackendId | null>(null);

  useEffect(() => {
    fetch("/api/backend", { cache: "no-store" })
      .then((r) => (r.ok ? r.json() : null))
      .then((d: { current: BackendId; options: BackendOption[] } | null) => {
        if (!d) return;
        setOptions(d.options);
        setCurrent(d.current);
      })
      .catch(() => {});
  }, []);

  async function choose(id: BackendId) {
    if (id === current || pending) return;
    setPending(id);
    try {
      const r = await fetch("/api/backend", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ backend: id }),
      });
      if (r.ok) {
        setCurrent(id);
        onSwitched?.(id);
      }
    } finally {
      setPending(null);
    }
  }

  if (options.length === 0) return null;

  return (
    <div
      role="radiogroup"
      aria-label="Backend"
      className={`inline-flex items-center rounded-full border border-control bg-raised p-1 ${className}`}
    >
      {options.map((o) => {
        const selected = o.id === current;
        const unavailable = !o.configured;
        return (
          <button
            key={o.id}
            type="button"
            role="radio"
            aria-checked={selected}
            disabled={disabled || unavailable || pending !== null}
            onClick={() => choose(o.id)}
            title={
              unavailable
                ? `${o.label} backend is not configured`
                : o.healthy
                  ? `${o.label} · ${o.stack}`
                  : `${o.label} backend is not responding`
            }
            className={`flex min-h-8 items-center gap-2 rounded-full px-3 text-sm font-medium transition disabled:cursor-not-allowed ${
              selected ? "bg-ink text-surface" : "text-muted hover:text-ink disabled:opacity-40"
            }`}
          >
            <span
              aria-hidden="true"
              className={`size-1.5 rounded-full ${
                o.healthy ? (selected ? "bg-surface" : "bg-ink") : "border border-current bg-transparent"
              }`}
            />
            {o.label}
            <span className={`hidden font-mono text-[10px] tracking-[0.06em] uppercase sm:inline ${selected ? "opacity-70" : ""}`}>
              {o.stack}
            </span>
          </button>
        );
      })}
    </div>
  );
}
