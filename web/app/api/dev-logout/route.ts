import { NextRequest, NextResponse } from "next/server";

import { DEV_COOKIE } from "@/lib/config";
import { appOrigin } from "@/lib/origin";

export async function POST(req: NextRequest) {
  const res = NextResponse.redirect(new URL("/login", appOrigin(req)), 303);
  res.cookies.delete(DEV_COOKIE);
  return res;
}
