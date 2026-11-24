/** Which BFF paths may be forwarded to the API, and with which methods. Anything else is a 404. */
const RULES: { pattern: RegExp; methods: string[] }[] = [
  { pattern: /^me$/, methods: ["GET"] },
  { pattern: /^models$/, methods: ["GET"] },
  { pattern: /^chat$/, methods: ["POST"] },
  { pattern: /^conversations$/, methods: ["GET"] },
  { pattern: /^conversations\/[0-9a-f-]{36}$/, methods: ["GET", "DELETE"] },
  { pattern: /^admin\/audit$/, methods: ["GET"] },
  { pattern: /^admin\/regression$/, methods: ["GET"] },
];

export function isAllowed(path: string, method: string): boolean {
  return RULES.some((r) => r.pattern.test(path) && r.methods.includes(method));
}

const ALLOWED_QUERY = new Set(["limit", "offset"]);

export function safeQuery(search: URLSearchParams): string {
  const out = new URLSearchParams();
  for (const [k, v] of search) if (ALLOWED_QUERY.has(k) && /^\d{1,6}$/.test(v)) out.set(k, v);
  const s = out.toString();
  return s ? `?${s}` : "";
}
