"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";

import { SseParser } from "@/lib/sse";

import { Brand } from "./Brand";
import { MessageView } from "./MessageView";
import type { Cell, ConversationSummary, Me, Message, Model } from "./types";

const SUGGESTIONS: Record<Me["role"], string[]> = {
  viewer: [
    "How many active vendors are there in each region?",
    "Which projects have the largest budgets?",
    "List high-risk vendors in the UK",
  ],
  analyst: [
    "Which five vendors have the highest total purchase order value?",
    "What percentage of deliveries arrived on time?",
    "How many invoices are overdue, by vendor category?",
  ],
  admin: [
    "What is the total gross value of overdue invoices?",
    "Show monthly invoiced VAT for 2025",
    "Which vendors have six or more overdue invoices?",
  ],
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
  const bottom = useRef<HTMLDivElement>(null);
  const router = useRouter();

  const refreshConversations = useCallback(async () => {
    try {
      setConversations(await api<ConversationSummary[]>("conversations"));
    } catch {
      /* non-fatal */
    }
  }, []);

  useEffect(() => {
    (async () => {
      try {
        const [meRes, modelRes] = await Promise.all([api<Me>("me"), api<Model[]>("models")]);
        setMe(meRes);
        setModels(modelRes);
        setModel(modelRes.find((m) => m.default)?.id ?? modelRes[0]?.id ?? "");
        await refreshConversations();
      } catch (e) {
        const status = (e as { status?: number }).status;
        if (status === 401) router.push("/login");
        else setBanner(status === 403 ? "Your account has no role assigned." : "The API is unavailable.");
      }
    })();
  }, [refreshConversations, router]);

  useEffect(() => {
    bottom.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [messages]);

  const patch = (id: string, fn: (m: Message) => Message) =>
    setMessages((prev) => prev.map((m) => (m.id === id ? fn(m) : m)));

  async function send(question: string) {
    const q = question.trim();
    if (!q || busy) return;
    setInput("");
    setBusy(true);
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
            ? `Rate limit reached. Try again in ${retry ?? "a few"} seconds.`
            : res.status === 404
              ? "This conversation has expired. Start a new one."
              : `Request failed (${res.status}).`;
        patch(id, (m) => ({ ...m, streaming: false, error: { code: res.status === 429 ? "rate_limited" : "http", message } }));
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
              patch(id, (m) => ({ ...m, meta: { model: d.model_label as string, modelId: d.model as string, requestId: d.request_id as string } }));
              break;
            case "sql":
              patch(id, (m) => ({
                ...m,
                sql: d.sql as string,
                explanation: d.explanation as string,
                attempts: d.attempts as number,
              }));
              break;
            case "rows":
              patch(id, (m) => ({
                ...m,
                columns: d.columns as string[],
                rows: d.rows as Cell[][],
                truncated: d.truncated as boolean,
                cached: d.cached as boolean,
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
    try {
      const conv = await api<ConversationSummary & { history: Record<string, unknown>[] }>(`conversations/${id}`);
      setConversationId(conv.id);
      setModel(conv.model);
      setMessages(
        conv.history.map((t, i) => ({
          id: `${conv.id}-${i}`,
          question: t.question as string,
          answer: t.error ? "" : (t.answer as string),
          sql: (t.sql as string) ?? undefined,
          columns: (t.columns as string[]).length ? (t.columns as string[]) : undefined,
          rows: (t.columns as string[]).length ? (t.rows as Cell[][]) : undefined,
          truncated: t.truncated as boolean,
          error: t.error ? { code: "history", message: t.error as string } : undefined,
          streaming: false,
        })),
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
  }

  const role = me?.role ?? (viewer.role as Me["role"] | null) ?? "viewer";

  return (
    <div className="flex h-screen">
      <aside className="hidden w-72 shrink-0 flex-col border-r border-line bg-panel md:flex">
        <div className="flex items-center justify-between px-4 py-4">
          <Brand className="text-lg" />
        </div>
        <div className="px-3">
          <button
            onClick={newChat}
            className="w-full rounded-lg border border-line px-3 py-2 text-left text-sm hover:bg-white/5"
          >
            + New conversation
          </button>
        </div>
        <nav className="mt-3 flex-1 space-y-0.5 overflow-y-auto px-2" aria-label="Conversations">
          {conversations.map((c) => (
            <div
              key={c.id}
              className={`group flex items-center rounded-lg px-2 py-1.5 text-sm ${
                c.id === conversationId ? "bg-white/10" : "hover:bg-white/5"
              }`}
            >
              <button onClick={() => openConversation(c.id)} className="min-w-0 flex-1 text-left">
                <span className="block truncate">{c.title}</span>
                <span className="text-[11px] text-muted">
                  {c.turns} turn{c.turns === 1 ? "" : "s"} · expires in {expiresIn(c.expires_at)}
                </span>
              </button>
              <button
                onClick={() => removeConversation(c.id)}
                className="ml-1 hidden px-1 text-muted group-hover:block hover:text-rose-300"
                aria-label="Delete conversation"
              >
                ×
              </button>
            </div>
          ))}
          {!conversations.length && <p className="px-2 text-xs text-muted">No conversations yet.</p>}
        </nav>
        <div className="space-y-2 border-t border-line p-4 text-sm">
          <div className="flex items-center justify-between">
            <span className="truncate">{viewer.name}</span>
            <span className="rounded-full bg-accent/15 px-2 py-0.5 text-xs text-accent">{role}</span>
          </div>
          <div className="flex gap-3 text-xs text-muted">
            {me?.can_view_admin && (
              <a href="/admin" className="hover:text-white">
                Audit &amp; regression
              </a>
            )}
            {viewer.mode === "auth0" ? (
              <a href="/auth/logout" className="hover:text-white">
                Sign out
              </a>
            ) : (
              <form action="/api/dev-logout" method="post">
                <button className="hover:text-white">Sign out</button>
              </form>
            )}
          </div>
        </div>
      </aside>

      <main className="flex min-w-0 flex-1 flex-col">
        <header className="flex items-center justify-between gap-3 border-b border-line px-4 py-3">
          <div className="md:hidden">
            <Brand />
          </div>
          <p className="hidden text-sm text-muted md:block">
            Ask about vendors, projects{role !== "viewer" ? ", purchase orders, invoices and deliveries" : ""}.
          </p>
          <label className="flex items-center gap-2 text-sm">
            <span className="text-muted">Model</span>
            <select
              value={model}
              onChange={(e) => setModel(e.target.value)}
              disabled={busy}
              className="rounded-lg border border-line bg-panel px-2 py-1.5"
              title={models.find((m) => m.id === model)?.description}
            >
              {models.map((m) => (
                <option key={m.id} value={m.id}>
                  {m.label}
                </option>
              ))}
            </select>
          </label>
        </header>

        {banner && (
          <div className="border-b border-amber-500/30 bg-amber-500/10 px-4 py-2 text-sm text-amber-200">{banner}</div>
        )}

        <div className="flex-1 overflow-y-auto">
          <div className="mx-auto max-w-3xl space-y-6 px-4 py-6">
            {!messages.length && (
              <div className="pt-16 text-center">
                <h1 className="text-2xl font-semibold">Ask your vendor data a question</h1>
                <p className="mt-2 text-sm text-muted">
                  Questions become read-only T-SQL, checked against your role before they run. All data is synthetic.
                </p>
                <div className="mt-8 grid gap-2 sm:grid-cols-3">
                  {SUGGESTIONS[role].map((s) => (
                    <button
                      key={s}
                      onClick={() => send(s)}
                      className="rounded-xl border border-line bg-panel p-3 text-left text-sm hover:border-accent/50"
                    >
                      {s}
                    </button>
                  ))}
                </div>
              </div>
            )}
            {messages.map((m) => (
              <MessageView key={m.id} m={m} />
            ))}
            <div ref={bottom} />
          </div>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            send(input);
          }}
          className="border-t border-line p-4"
        >
          <div className="mx-auto flex max-w-3xl gap-2">
            <input
              value={input}
              onChange={(e) => setInput(e.target.value)}
              maxLength={1000}
              placeholder="e.g. Which vendors have the most late deliveries?"
              className="flex-1 rounded-xl border border-line bg-panel px-4 py-3 text-[15px] outline-none focus:border-accent/60"
              aria-label="Question"
            />
            <button
              disabled={busy || !input.trim()}
              className="rounded-xl bg-accent-strong px-5 font-medium text-white disabled:opacity-40"
            >
              {busy ? "…" : "Ask"}
            </button>
          </div>
        </form>
      </main>
    </div>
  );
}
