/** Local role picker. Mints a 15-minute HS256 token the API accepts only in AUTH_MODE=dev. */
import { NextRequest, NextResponse } from "next/server";
import { SignJWT } from "jose";

import { authMode, DEV_COOKIE, DEV_TOKEN_TTL_SECONDS, devSecret, ROLES_CLAIM } from "@/lib/config";
import { appOrigin, isSameOrigin } from "@/lib/origin";

const ROLES = new Set(["viewer", "analyst", "admin"]);

export async function POST(req: NextRequest) {
  if (authMode !== "dev") return NextResponse.json({ detail: "not found" }, { status: 404 });
  if (!isSameOrigin(req, { required: false })) return NextResponse.json({ detail: "bad origin" }, { status: 403 });

  const form = await req.formData();
  const role = String(form.get("role") ?? "");
  if (!ROLES.has(role)) return NextResponse.json({ detail: "unknown role" }, { status: 400 });

  const token = await new SignJWT({ [ROLES_CLAIM]: [role], name: `Demo ${role}` })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(`dev|demo-${role}`)
    .setIssuer("guarded-sql-dev")
    .setAudience("guarded-sql-api")
    .setIssuedAt()
    .setExpirationTime(`${DEV_TOKEN_TTL_SECONDS}s`)
    .sign(devSecret());

  const res = NextResponse.redirect(new URL("/", appOrigin(req)), 303);
  res.cookies.set(DEV_COOKIE, token, {
    httpOnly: true,
    sameSite: "strict",
    secure: req.nextUrl.protocol === "https:",
    path: "/",
    maxAge: DEV_TOKEN_TTL_SECONDS,
  });
  return res;
}
