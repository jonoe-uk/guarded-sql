"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";

import { SseParser } from "@/lib/sse";

import { BACKENDS, type BackendId, isBackendId } from "@/lib/backends";

import { BackendSwitch } from "./BackendSwitch";
import { DivisionLockup, Wordmark } from "./brand/Logo";
import { ArrowUp, Close, Gauge, Logout, Menu, Plus, Shield, Trash } from "./icons";
import { MessageView } from "./MessageView";
import { ThemeToggle } from "./ThemeToggle";
import type { Cell, ConversationSummary, Me, Message, Model } from "./types";

const SUGGESTIONS: Record<Me["role"], { title: string; q: string }[]> = {
  viewer: [
    { title: "Supplier footprint", q: "How many active vendors are there in each region?" },
    { title: "Biggest budgets", q: "Which five projects have the largest budgets?" },
    { title: "Risk check", q: "List the high-risk vendors in the UK region" },
  ],
  analyst: [
    { title: "Top suppliers", q: "Which five vendors have the highest total purchase order value?" },
    { title: "Delivery performance", q: "What percentage of completed deliveries arrived on time?" },
    { title: "Overdue invoices", q: "How many invoices are overdue for each vendor category?" },
  ],
  admin: [
    { title: "Exposure", q: "What is the total gross value of overdue invoices?" },
    { title: "VAT by month", q: "Show the VAT invoiced in each month of 2025" },
    { title: "Repeat offenders", q: "Which vendors have six or more overdue invoices?" },
  ],
};

const SCOPE: Record<Me["role"], string> = {
  viewer: "Vendors and projects",
  analyst: "All tables · invoice amounts hidden",
  admin: "All tables and columns",
};

type Viewer = { name: string; role: string | null; mode: "auth0" | "dev" };

async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const r = await fetch(`/api/v1/${path}`, { ...init, headers: { "Content-Type": "application/json" } });
  if (!r.ok) throw Object.assign(new Error(`${r.status}`), { status: r.status });
  return (await r.json()) as T;
}

function expiresIn(ts: number): string {
  const mins = Math.max(0, Math.round((ts * 1000 - Date.now()) / 60000));
  return mins >= 60 ? `${Math.round(mins / 60)}h` : `${mins}m`;
}

export function ChatApp({ viewer }: { viewer: Viewer }) {
  const [me, setMe] = useState<Me | null>(null);
  const [models, setModels] = useState<Model[]>([]);
  const [model, setModel] = useState<string>("");
  const [conversations, setConversations] = useState<ConversationSummary[]>([]);
  const [conversationId, setConversationId] = useState<string | null>(null);
  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState("");
  const [busy, setBusy] = useState(false);
  const [banner, setBanner] = useState<string | null>(null);
  const [drawer, setDrawer] = useState(false);
  const bottom = useRef<HTMLDivElement>(null);
  const textarea = useRef<HTMLTextAreaElement>(null);
  const router = useRouter();

  const refreshConversations = useCallback(async () => {
    try {
      setConversations(await api<ConversationSummary[]>("conversations"));
    } catch {
      /* non-fatal */
    }
  }, []);

  const loadSession = useCallback(async () => {
    try {
      const [meRes, modelRes] = await Promise.all([api<Me>("me"), api<Model[]>("models")]);
      setMe(meRes);
      setModels(modelRes);
      setModel(modelRes.find((m) => m.default)?.id ?? modelRes[0]?.id ?? "");
      await refreshConversations();
      return true;
    } catch (e) {
      const status = (e as { status?: number }).status;
      if (status === 401) router.push("/login");
      else setBanner(status === 403 ? "Your account has no role assigned." : "This backend is unavailable right now.");
      return false;
    }
  }, [refreshConversations, router]);

  useEffect(() => {
    // Fetch-on-mount: state is set after the requests resolve, not synchronously in the effect.
    // eslint-disable-next-line react-hooks/set-state-in-effect
    void loadSession();
  }, [loadSession]);

  async function switchBackend(id: BackendId) {
    // Conversations live in each backend's own store, so a switch starts a fresh chat.
    setConversationId(null);
    setMessages([]);
    setConversations([]);
    setBanner(null);
    if (await loadSession()) setBanner(`Now answering with the ${BACKENDS[id].label} backend (${BACKENDS[id].stack}).`);
  }

  useEffect(() => {
    if (messages.length) bottom.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [messages]);

  useEffect(() => {
    const el = textarea.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 180)}px`;
  }, [input]);

  const patch = (id: string, fn: (m: Message) => Message) =>
    setMessages((prev) => prev.map((m) => (m.id === id ? fn(m) : m)));

  async function send(question: string) {
    const q = question.trim();
    if (!q || busy) return;
    setInput("");
    setBusy(true);
    setBanner(null);
    const id = crypto.randomUUID();
    setMessages((prev) => [...prev, { id, question: q, answer: "", streaming: true }]);

    try {
      const res = await fetch("/api/v1/chat", {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "text/event-stream" },
        body: JSON.stringify({ question: q, model: model || undefined, conversation_id: conversationId ?? undefined }),
      });
      if (res.status === 401) {
        router.push("/login");
        return;
      }
      if (!res.ok || !res.body) {
        const retry = res.headers.get("retry-after");
        const message =
          res.status === 429
            ? `Try again in ${retry ?? "a few"} seconds.`
            : res.status === 404
              ? "This conversation has expired. Start a new one."
              : `Request failed (${res.status}).`;
        patch(id, (m) => ({
          ...m,
          streaming: false,
          error: { code: res.status === 429 ? "rate_limited" : "http", message },
        }));
        return;
      }

      const parser = new SseParser();
      const reader = res.body.pipeThrough(new TextDecoderStream()).getReader();
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        for (const ev of parser.push(value)) {
          const d = ev.data as Record<string, unknown>;
          switch (ev.event) {
            case "meta":
              setConversationId(d.conversation_id as string);
              patch(id, (m) => ({
                ...m,
                meta: {
                  model: d.model_label as string,
                  modelId: d.model as string,
                  requestId: d.request_id as string,
                  backend: isBackendId(d.backend) ? d.backend : undefined,
                },
              }));
              break;
            case "sql":
              patch(id, (m) => ({ ...m, sql: d.sql as string, explanation: d.explanation as string, attempts: d.attempts as number }));
              break;
            case "rows":
              patch(id, (m) => ({
                ...m,
                columns: d.columns as string[],
                rows: d.rows as Cell[][],
                truncated: d.truncated as boolean,
                cached: d.cached as boolean,
                elapsedMs: d.elapsed_ms as number,
              }));
              break;
            case "token":
              patch(id, (m) => ({ ...m, answer: m.answer + (d.text as string) }));
              break;
            case "error":
              patch(id, (m) => ({ ...m, error: { code: d.code as string, message: d.message as string } }));
              break;
            case "done":
              patch(id, (m) => ({
                ...m,
                streaming: false,
                meta: {
                  ...m.meta,
                  latencyMs: d.latency_ms as number,
                  costUsd: d.cost_usd as number,
                  servedBy: (d.served_by as string) || undefined,
                },
              }));
              break;
          }
        }
      }
    } catch {
      patch(id, (m) => ({ ...m, error: { code: "network", message: "Connection lost." } }));
    } finally {
      patch(id, (m) => ({ ...m, streaming: false }));
      setBusy(false);
      refreshConversations();
    }
  }

  async function openConversation(id: string) {
    setDrawer(false);
    try {
      const conv = await api<ConversationSummary & { history: Record<string, unknown>[] }>(`conversations/${id}`);
      setConversationId(conv.id);
      setModel(conv.model);
      setMessages(
        conv.history.map((t, i) => {
          const cols = t.columns as string[];
          return {
            id: `${conv.id}-${i}`,
            question: t.question as string,
            answer: t.error ? "" : (t.answer as string),
            sql: (t.sql as string) ?? undefined,
            columns: cols.length ? cols : undefined,
            rows: cols.length ? (t.rows as Cell[][]) : undefined,
            truncated: t.truncated as boolean,
            error: t.error ? { code: "history", message: t.error as string } : undefined,
            streaming: false,
          };
        }),
      );
    } catch {
      setBanner("That conversation has expired.");
      refreshConversations();
    }
  }

  async function removeConversation(id: string) {
    await fetch(`/api/v1/conversations/${id}`, { method: "DELETE" });
    if (id === conversationId) newChat();
    refreshConversations();
  }

  function newChat() {
    setConversationId(null);
    setMessages([]);
    setBanner(null);
    setDrawer(false);
    textarea.current?.focus();
  }

  const role = me?.role ?? (viewer.role as Me["role"] | null) ?? "viewer";
  const currentModel = models.find((m) => m.id === model);
  const spentUsd = messages.reduce((sum, m) => sum + (m.meta?.costUsd ?? 0), 0);

  const sidebar = (
    <div className="flex h-full flex-col">
      <div className="flex items-center justify-between px-5 pt-5 pb-4">
        <Link href="/" aria-label="jonoe̸ open source: Guarded SQL home" className="flex flex-col gap-2">
          <DivisionLockup height={18} />
          <span className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">Guarded SQL</span>
        </Link>
        <button
          type="button"
          onClick={() => setDrawer(false)}
          className="grid size-9 place-items-center rounded-full text-muted hover:bg-ink/5 md:hidden"
          aria-label="Close menu"
        >
          <Close />
        </button>
      </div>

      <div className="px-3">
        <button
          type="button"
          onClick={newChat}
          className="flex min-h-11 w-full items-center gap-2.5 rounded-xl border border-control px-3.5 text-sm font-medium transition hover:bg-ink/5"
        >
          <Plus width={16} height={16} /> New conversation
        </button>
      </div>

      <p className="px-5 pt-6 pb-2 font-mono text-[11px] tracking-[0.08em] text-muted uppercase">Recent</p>
      <nav className="scroll-quiet flex-1 space-y-0.5 overflow-y-auto px-3 pb-3" aria-label="Conversations">
        {conversations.map((c) => (
          <div
            key={c.id}
            className={`group flex items-center rounded-xl transition ${c.id === conversationId ? "bg-ink/[0.07]" : "hover:bg-ink/[0.04]"}`}
          >
            <button type="button" onClick={() => openConversation(c.id)} className="min-w-0 flex-1 px-3 py-2 text-left">
              <span className="block truncate text-sm">{c.title}</span>
              <span className="font-mono text-[11px] text-muted">
                {c.turns} turn{c.turns === 1 ? "" : "s"} · expires {expiresIn(c.expires_at)}
              </span>
            </button>
            <button
              type="button"
              onClick={() => removeConversation(c.id)}
              className="mr-1 grid size-8 place-items-center rounded-lg text-muted opacity-0 group-hover:opacity-100 hover:text-ink focus-visible:opacity-100"
              aria-label={`Delete conversation: ${c.title}`}
            >
              <Trash width={15} height={15} />
            </button>
          </div>
        ))}
        {!conversations.length && <p className="px-3 text-sm text-muted">Your questions will appear here.</p>}
      </nav>

      <div className="space-y-3 border-t border-hairline p-4">
        <div className="flex items-center gap-3">
          <div className="grid size-9 shrink-0 place-items-center rounded-full bg-ink font-display text-sm font-semibold text-surface uppercase">
            {viewer.name.replace(/^demo\s+/i, "").slice(0, 1)}
          </div>
          <div className="min-w-0 flex-1">
            <p className="truncate text-sm font-medium">{viewer.name}</p>
            <p className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">{role}</p>
          </div>
          <ThemeToggle />
        </div>
        <div className="flex gap-1">
          {me?.can_view_admin && (
            <Link
              href="/admin"
              className="flex min-h-9 flex-1 items-center justify-center gap-2 rounded-lg text-sm text-muted hover:bg-ink/5 hover:text-ink"
            >
              <Gauge width={16} height={16} /> Admin
            </Link>
          )}
          {viewer.mode === "auth0" ? (
             
            <a
              href="/auth/logout"
              className="flex min-h-9 flex-1 items-center justify-center gap-2 rounded-lg text-sm text-muted hover:bg-ink/5 hover:text-ink"
            >
              <Logout width={16} height={16} /> Sign out
            </a>
          ) : (
            <form action="/api/dev-logout" method="post" className="flex-1">
              <button className="flex min-h-9 w-full items-center justify-center gap-2 rounded-lg text-sm text-muted hover:bg-ink/5 hover:text-ink">
                <Logout width={16} height={16} /> Sign out
              </button>
            </form>
          )}
        </div>
      </div>
    </div>
  );

  return (
    <div className="flex h-dvh">
      <aside className="hidden w-[280px] shrink-0 border-r border-hairline bg-raised md:block">{sidebar}</aside>

      {drawer && (
        <div className="fixed inset-0 z-40 md:hidden">
          <button type="button" className="absolute inset-0 bg-[var(--scrim)]" aria-label="Close menu" onClick={() => setDrawer(false)} />
          <aside className="absolute inset-y-0 left-0 w-[86%] max-w-[300px] bg-raised shadow-2xl">{sidebar}</aside>
        </div>
      )}

      <main className="relative flex min-w-0 flex-1 flex-col">
        <header className="flex items-center gap-3 px-4 py-3 sm:px-6">
          <button
            type="button"
            onClick={() => setDrawer(true)}
            className="grid size-10 place-items-center rounded-full hover:bg-ink/5 md:hidden"
            aria-label="Open menu"
          >
            <Menu />
          </button>
          <div className="md:hidden">
            <Wordmark className="h-[18px] w-auto" />
          </div>
          <div className="ml-auto flex flex-wrap items-center justify-end gap-2">
            <BackendSwitch onSwitched={switchBackend} disabled={busy} />
            <span className="hidden items-center gap-1.5 rounded-full border border-hairline px-3 py-1.5 font-mono text-[11px] tracking-[0.06em] text-muted uppercase lg:flex">
              <Shield width={13} height={13} /> {SCOPE[role]}
            </span>
          </div>
        </header>

        {banner && (
          <div role="status" className="mx-4 mb-2 rounded-xl border border-control bg-raised px-4 py-2.5 text-sm sm:mx-6">
            {banner}
          </div>
        )}

        <div className="scroll-quiet flex-1 overflow-y-auto">
          <div className="mx-auto w-full max-w-3xl px-4 pt-4 pb-40 sm:px-6">
            {!messages.length ? (
              <section className="fade-up pt-[12vh]">
                <p className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">Guarded SQL · synthetic vendor data</p>
                <h1 className="mt-4 font-display text-[clamp(2.25rem,5vw,3.25rem)] leading-[1.05] font-semibold tracking-[-0.02em]">
                  What would you like
                  <br />
                  to know?
                </h1>
                <p className="mt-4 max-w-xl text-[17px] leading-relaxed text-muted">
                  Each question becomes read-only T-SQL, checked against your role before it runs on Microsoft Fabric.
                  You see the query, the rows and a short answer.
                </p>
                <div className="mt-10 grid gap-3 sm:grid-cols-3">
                  {SUGGESTIONS[role].map((s) => (
                    <button
                      key={s.q}
                      type="button"
                      onClick={() => send(s.q)}
                      className="group flex min-h-32 flex-col justify-between rounded-[20px] border border-hairline bg-raised p-5 text-left transition hover:-translate-y-0.5 hover:border-control hover:shadow-[0_8px_30px_-12px_rgb(11_11_18/0.18)]"
                    >
                      <span className="font-mono text-[11px] tracking-[0.08em] text-muted uppercase">{s.title}</span>
                      <span className="mt-3 text-[15px] leading-snug">{s.q}</span>
                    </button>
                  ))}
                </div>
              </section>
            ) : (
              <div className="space-y-12">
                {messages.map((m) => (
                  <MessageView key={m.id} m={m} />
                ))}
              </div>
            )}
            <div ref={bottom} className="scroll-mb-44" />
          </div>
        </div>

        <div className="pointer-events-none absolute inset-x-0 bottom-0 bg-gradient-to-t from-surface via-surface to-transparent pt-10">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              send(input);
            }}
            className="pointer-events-auto mx-auto w-full max-w-3xl px-4 pb-4 sm:px-6 sm:pb-6"
          >
            <div className="flex items-end gap-2 rounded-[24px] border border-control bg-raised p-2 pl-5 shadow-[0_10px_40px_-20px_rgb(11_11_18/0.35)] focus-within:border-ink">
              <label htmlFor="question" className="sr-only">
                Question
              </label>
              <textarea
                id="question"
                ref={textarea}
                rows={1}
                value={input}
                onChange={(e) => setInput(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter" && !e.shiftKey) {
                    e.preventDefault();
                    send(input);
                  }
                }}
                maxLength={1000}
                placeholder="Which vendors have the most late deliveries?"
                className="max-h-[180px] min-w-0 flex-1 resize-none bg-transparent py-2.5 text-base outline-none placeholder:text-muted focus-visible:outline-none"
              />
              <button
                type="submit"
                disabled={busy || !input.trim()}
                className="grid size-11 shrink-0 place-items-center rounded-full bg-ink text-surface transition hover:opacity-90 disabled:opacity-30"
                aria-label="Ask"
              >
                <ArrowUp />
              </button>
            </div>
            <div className="mt-1.5 flex items-center gap-3 pr-2 pl-1 text-[13px] text-muted">
              <label className="relative flex items-center">
                <span className="sr-only">Model</span>
                <select
                  value={model}
                  onChange={(e) => setModel(e.target.value)}
                  disabled={busy}
                  title={currentModel?.description}
                  className="min-h-8 cursor-pointer appearance-none rounded-md bg-transparent py-1 pr-6 pl-2 font-medium text-ink/80 transition hover:bg-ink/5 hover:text-ink disabled:opacity-50"
                >
                  {models.map((m) => (
                    <option key={m.id} value={m.id}>
                      {m.label}
                    </option>
                  ))}
                </select>
                <svg className="pointer-events-none absolute right-1.5 size-3 text-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
                  <path d="M6 9l6 6 6-6" />
                </svg>
              </label>
              {currentModel?.effort && (
                <span className="capitalize" title="Reasoning effort for writing the SQL">
                  {currentModel.effort}
                </span>
              )}
              <span className="ml-auto hidden font-mono text-[11px] tracking-[0.04em] sm:inline">answers can be wrong; check the SQL</span>
              {spentUsd > 0 && (
                <span className="ml-auto font-mono text-[11px] tracking-[0.04em] tabular-nums sm:ml-0" title="Model cost of this conversation">
                  ${spentUsd.toFixed(4)}
                </span>
              )}
            </div>
          </form>
        </div>
      </main>
    </div>
  );
}
