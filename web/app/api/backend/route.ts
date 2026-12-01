/**
 * Backend selection. GET lists the backends with whether each is configured and healthy;
 * POST {"backend": "python" | "java"} stores the user's choice in a cookie that the API proxy reads.
 */
import { NextRequest, NextResponse } from "next/server";

import { BACKEND_COOKIE, BACKENDS, type BackendId, type BackendOption, isBackendId } from "@/lib/backends";
import { apiUrlFor, currentBackend } from "@/lib/config";

export const dynamic = "force-dynamic";

async function healthy(base: string | null): Promise<boolean> {
  if (!base) return false;
  try {
    const r = await fetch(`${base}/health`, { cache: "no-store", signal: AbortSignal.timeout(1500) });
    return r.ok;
  } catch {
    return false;
  }
}

export async function GET() {
  const ids = Object.keys(BACKENDS) as BackendId[];
  const options: BackendOption[] = await Promise.all(
    ids.map(async (id) => {
      const base = apiUrlFor(id);
      return { ...BACKENDS[id], configured: base !== null, healthy: await healthy(base) };
    }),
  );
  return NextResponse.json({ current: await currentBackend(), options }, { headers: { "Cache-Control": "no-store" } });
}

export async function POST(req: NextRequest) {
  const origin = req.headers.get("origin");
  if (!origin || origin !== req.nextUrl.origin) return NextResponse.json({ detail: "bad origin" }, { status: 403 });

  const body = (await req.json().catch(() => null)) as { backend?: unknown } | null;
  const backend = body?.backend;
  if (!isBackendId(backend)) return NextResponse.json({ detail: "unknown backend" }, { status: 400 });
  if (!apiUrlFor(backend)) return NextResponse.json({ detail: "backend not configured" }, { status: 409 });

  const res = NextResponse.json({ current: backend });
  res.cookies.set(BACKEND_COOKIE, backend, {
    httpOnly: true,
    sameSite: "strict",
    secure: req.nextUrl.protocol === "https:",
    path: "/",
    maxAge: 60 * 60 * 24 * 365,
  });
  return res;
}
