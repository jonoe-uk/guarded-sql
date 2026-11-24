import "server-only";

export type AuthMode = "auth0" | "dev";

export const authMode: AuthMode = process.env.AUTH_MODE === "auth0" ? "auth0" : "dev";

export function apiUrl(): string {
  const url = process.env.API_URL;
  if (!url) throw new Error("API_URL is not set");
  return url.replace(/\/$/, "");
}

export function devSecret(): Uint8Array {
  if (authMode !== "dev") throw new Error("dev auth is disabled");
  if (process.env.APP_ENV === "production") throw new Error("dev auth is not allowed in production");
  const secret = process.env.DEV_JWT_SECRET ?? "";
  if (secret.length < 32) throw new Error("DEV_JWT_SECRET must be at least 32 characters");
  return new TextEncoder().encode(secret);
}

export const ROLES_CLAIM = process.env.ROLES_CLAIM ?? "https://query.jonoe.dev/roles";
export const DEV_COOKIE = "jq_dev_token";
export const DEV_TOKEN_TTL_SECONDS = 15 * 60;
