/**
 * BFF proxy: the browser only ever talks to this same-origin route. It attaches the user's
 * short-lived API token server-side (the token never reaches client JS), stamps a request ID
 * that the API logs and returns, and streams SSE responses straight through.
 */
import { NextRequest, NextResponse } from "next/server";

import { apiUrl } from "@/lib/config";
import { isAllowed, safeQuery } from "@/lib/proxy-rules";
import { getApiToken } from "@/lib/session";

export const dynamic = "force-dynamic";

const MAX_BODY_BYTES = 8 * 1024;

async function forward(req: NextRequest, ctx: { params: Promise<{ path: string[] }> }) {
  const { path } = await ctx.params;
  const joined = path.join("/");
  if (!isAllowed(joined, req.method)) return NextResponse.json({ detail: "not found" }, { status: 404 });

  // CSRF: state-changing calls must come from our own origin.
  if (req.method !== "GET") {
    const origin = req.headers.get("origin");
    if (!origin || origin !== req.nextUrl.origin) {
      return NextResponse.json({ detail: "bad origin" }, { status: 403 });
    }
  }

  const token = await getApiToken();
  if (!token) return NextResponse.json({ detail: "signed out" }, { status: 401 });

  let body: string | undefined;
  if (req.method === "POST") {
    body = await req.text();
    if (body.length > MAX_BODY_BYTES) return NextResponse.json({ detail: "body too large" }, { status: 413 });
  }

  const requestId = crypto.randomUUID().replaceAll("-", "");
  const upstream = await fetch(`${apiUrl()}/v1/${joined}${safeQuery(req.nextUrl.searchParams)}`, {
    method: req.method,
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
      Accept: req.headers.get("accept") ?? "application/json",
      "X-Request-ID": requestId,
    },
    body,
    cache: "no-store",
    signal: req.signal,
  }).catch(() => null);

  if (!upstream) return NextResponse.json({ detail: "API unavailable", request_id: requestId }, { status: 502 });

  const headers = new Headers({
    "Content-Type": upstream.headers.get("content-type") ?? "application/json",
    "Cache-Control": "no-store",
    "X-Request-ID": upstream.headers.get("x-request-id") ?? requestId,
  });
  const retryAfter = upstream.headers.get("retry-after");
  if (retryAfter) headers.set("Retry-After", retryAfter);
  if (headers.get("Content-Type")?.startsWith("text/event-stream")) headers.set("X-Accel-Buffering", "no");
  return new Response(upstream.body, { status: upstream.status, headers });
}

export { forward as GET, forward as POST, forward as DELETE };
