/**
 * The app's public origin, for CSRF origin checks and redirects.
 *
 * Behind Docker or a proxy, `req.nextUrl.origin` is the server's bind address (e.g.
 * http://0.0.0.0:3000), not what the browser sees, so it never matches the browser's
 * Origin header. APP_BASE_URL (set in compose and every deployment) is the source of
 * truth; the request's own origin is the fallback for `npm run dev`.
 */
type Req = { headers: Headers; nextUrl: { origin: string } };

export function appOrigin(req: Req, baseUrl: string | undefined = process.env.APP_BASE_URL): string {
  return baseUrl ? new URL(baseUrl).origin : req.nextUrl.origin;
}

/**
 * True when the request's Origin header is this app's origin. With `required`, a missing
 * Origin header fails; without it (form posts from older browsers), a missing header passes.
 */
export function isSameOrigin(req: Req, { required }: { required: boolean }, baseUrl?: string): boolean {
  const origin = req.headers.get("origin");
  if (!origin) return !required;
  return origin === appOrigin(req, baseUrl ?? process.env.APP_BASE_URL);
}
