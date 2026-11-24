import { NextResponse } from "next/server";

import { auth0 } from "./lib/auth0";

export async function proxy(request: Request) {
  if (process.env.AUTH_MODE === "auth0") {
    // Mounts /auth/login, /auth/logout, /auth/callback and keeps rolling sessions fresh.
    return await auth0().middleware(request);
  }
  return NextResponse.next();
}

export const config = {
  matcher: ["/((?!_next/static|_next/image|favicon.ico|sitemap.xml|robots.txt).*)"],
};
