import "server-only";
import { cookies } from "next/headers";
import { jwtVerify } from "jose";

import { auth0 } from "./auth0";
import { authMode, DEV_COOKIE, devSecret, ROLES_CLAIM } from "./config";

export type Viewer = { name: string; role: string | null; mode: "auth0" | "dev" };

/** Short-lived bearer token for the API, or null when signed out. Never sent to the browser. */
export async function getApiToken(): Promise<string | null> {
  if (authMode === "auth0") {
    const session = await auth0().getSession();
    if (!session) return null;
    try {
      const { token } = await auth0().getAccessToken();
      return token ?? null;
    } catch {
      return null;
    }
  }
  const token = (await cookies()).get(DEV_COOKIE)?.value;
  if (!token) return null;
  try {
    await jwtVerify(token, devSecret(), { audience: "jonoe-query-api", issuer: "jonoe-query-dev" });
    return token;
  } catch {
    return null;
  }
}

export async function getViewer(): Promise<Viewer | null> {
  if (authMode === "auth0") {
    const session = await auth0().getSession();
    if (!session) return null;
    const roles = (session.user[ROLES_CLAIM] as string[] | undefined) ?? [];
    const role = ["admin", "analyst", "viewer"].find((r) => roles.includes(r)) ?? null;
    return { name: session.user.name ?? session.user.email ?? "user", role, mode: "auth0" };
  }
  const token = (await cookies()).get(DEV_COOKIE)?.value;
  if (!token) return null;
  try {
    const { payload } = await jwtVerify(token, devSecret(), { audience: "jonoe-query-api" });
    const roles = (payload[ROLES_CLAIM] as string[]) ?? [];
    return { name: String(payload.name ?? payload.sub), role: roles[0] ?? null, mode: "dev" };
  } catch {
    return null;
  }
}
