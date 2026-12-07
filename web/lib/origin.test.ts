import { describe, expect, it } from "vitest";

import { appOrigin, isSameOrigin } from "./origin";

// What the standalone server reports inside Docker (HOSTNAME=0.0.0.0).
const req = (origin?: string) => ({
  headers: new Headers(origin ? { origin } : {}),
  nextUrl: { origin: "http://0.0.0.0:3000" },
});

describe("appOrigin", () => {
  it("prefers APP_BASE_URL over the bind address", () => {
    expect(appOrigin(req(), "http://localhost:3000/")).toBe("http://localhost:3000");
  });
  it("falls back to the request origin", () => {
    expect(appOrigin(req(), "")).toBe("http://0.0.0.0:3000");
  });
});

describe("isSameOrigin", () => {
  const base = "http://localhost:3000";
  it("accepts the browser's origin when it matches APP_BASE_URL", () => {
    expect(isSameOrigin(req("http://localhost:3000"), { required: true }, base)).toBe(true);
  });
  it("rejects other origins", () => {
    expect(isSameOrigin(req("https://evil.example"), { required: true }, base)).toBe(false);
    expect(isSameOrigin(req("http://localhost:3001"), { required: false }, base)).toBe(false);
  });
  it("treats a missing Origin header per the required flag", () => {
    expect(isSameOrigin(req(), { required: true }, base)).toBe(false);
    expect(isSameOrigin(req(), { required: false }, base)).toBe(true);
  });
});
