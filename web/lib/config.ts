import "server-only";

export type AuthMode = "auth0" | "dev";

export const authMode: AuthMode = process.env.AUTH_MODE === "auth0" ? "auth0" : "dev";

import { type BackendId, BACKEND_COOKIE, isBackendId } from "./backends";

/** Base URL of each backend API. API_URL is kept as the Python default for older configs. */
export function apiUrlFor(backend: BackendId): string | null {
  const url = backend === "java" ? process.env.API_URL_JAVA : (process.env.API_URL_PYTHON ?? process.env.API_URL);
  return url ? url.replace(/\/$/, "") : null;
}

export function defaultBackend(): BackendId {
  const d = process.env.DEFAULT_BACKEND;
  if (isBackendId(d) && apiUrlFor(d)) return d;
  return apiUrlFor("python") ? "python" : "java";
}

/** The backend this request should use: the user's cookie choice if valid and configured, else the default. */
export async function currentBackend(): Promise<BackendId> {
  const { cookies } = await import("next/headers");
  const chosen = (await cookies()).get(BACKEND_COOKIE)?.value;
  return isBackendId(chosen) && apiUrlFor(chosen) ? chosen : defaultBackend();
}

export function devSecret(): Uint8Array {
  if (authMode !== "dev") throw new Error("dev auth is disabled");
  if (process.env.APP_ENV === "production") throw new Error("dev auth is not allowed in production");
  const secret = process.env.DEV_JWT_SECRET ?? "";
  if (secret.length < 32) throw new Error("DEV_JWT_SECRET must be at least 32 characters");
  return new TextEncoder().encode(secret);
}

export const ROLES_CLAIM = process.env.ROLES_CLAIM ?? "https://guarded-sql.jonoe.dev/roles";
export const DEV_COOKIE = "gs_dev_token";
export const DEV_TOKEN_TTL_SECONDS = 15 * 60;
