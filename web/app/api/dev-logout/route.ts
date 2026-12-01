import { NextRequest, NextResponse } from "next/server";

import { DEV_COOKIE } from "@/lib/config";

export async function POST(req: NextRequest) {
  const res = NextResponse.redirect(new URL("/login", req.url), 303);
  res.cookies.delete(DEV_COOKIE);
  return res;
}
