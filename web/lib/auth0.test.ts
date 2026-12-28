import { exportJWK, generateKeyPair, SignJWT } from "jose";
import { NextRequest } from "next/server";
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from "vitest";

// Signs in through the real Auth0 SDK, so its ID token claim filter runs. Only Auth0's HTTP endpoints
// and Next's cookie store are faked.
const ISSUER = "https://tenant.example.auth0.com/";
const APP = "http://localhost:3000";
const ROLES_CLAIM = "https://guarded-sql.jonoe.dev/roles";

const jar = vi.hoisted(() => new Map<string, string>());
vi.mock("server-only", () => ({}));
vi.mock("next/headers", () => ({
  headers: async () => new Headers(),
  cookies: async () => ({
    get: (name: string) => (jar.has(name) ? { name, value: jar.get(name) } : undefined),
    getAll: () => [...jar].map(([name, value]) => ({ name, value })),
    has: (name: string) => jar.has(name),
    set: (name: string, value: string) => void jar.set(name, value),
    delete: (name: string) => void jar.delete(name),
  }),
}));

/** ID token claims Auth0 returns, besides the standard protocol ones. */
let claims: Record<string, unknown> = {};
let nonce = "";
let expiresIn = 3600;

beforeAll(async () => {
  vi.stubEnv("AUTH_MODE", "auth0");
  vi.stubEnv("ROLES_CLAIM", undefined);
  vi.stubEnv("AUTH0_DOMAIN", "tenant.example.auth0.com");
  vi.stubEnv("AUTH0_CLIENT_ID", "client");
  vi.stubEnv("AUTH0_CLIENT_SECRET", "test-client-secret");
  vi.stubEnv("AUTH0_SECRET", "0".repeat(64));
  vi.stubEnv("AUTH0_AUDIENCE", "https://api.example.com");
  vi.stubEnv("APP_BASE_URL", APP);

  const { publicKey, privateKey } = await generateKeyPair("RS256");
  const jwk = { ...(await exportJWK(publicKey)), kid: "k1", alg: "RS256", use: "sig" };
  vi.stubGlobal("fetch", async (input: RequestInfo | URL) => {
    const { pathname } = new URL(input instanceof Request ? input.url : input);
    if (pathname === "/.well-known/openid-configuration") {
      return Response.json({
        issuer: ISSUER,
        authorization_endpoint: `${ISSUER}authorize`,
        token_endpoint: `${ISSUER}oauth/token`,
        jwks_uri: `${ISSUER}.well-known/jwks.json`,
        id_token_signing_alg_values_supported: ["RS256"],
        code_challenge_methods_supported: ["S256"],
      });
    }
    if (pathname === "/.well-known/jwks.json") return Response.json({ keys: [jwk] });
    if (pathname === "/oauth/token") {
      const idToken = await new SignJWT({ ...claims, nonce })
        .setProtectedHeader({ alg: "RS256", kid: "k1" })
        .setIssuer(ISSUER)
        .setAudience("client")
        .setIssuedAt()
        .setExpirationTime("1h")
        .sign(privateKey);
      return Response.json({
        access_token: "at",
        refresh_token: "rt",
        id_token: idToken,
        token_type: "Bearer",
        expires_in: expiresIn,
        scope: "openid profile email offline_access",
      });
    }
    throw new Error(`unexpected request to ${pathname}`);
  });
});

afterEach(() => vi.useRealTimers());
afterAll(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
});

async function visit(path: string) {
  const { auth0 } = await import("./auth0");
  const cookie = [...jar].map(([name, value]) => `${name}=${value}`).join("; ");
  const res = await auth0().middleware(new NextRequest(`${APP}${path}`, { headers: { cookie } }));
  for (const { name, value } of res.cookies.getAll()) {
    if (value) jar.set(name, value);
    else jar.delete(name);
  }
  return res;
}

async function signIn() {
  jar.clear();
  const authorize = new URL((await visit("/auth/login")).headers.get("location")!);
  nonce = authorize.searchParams.get("nonce")!;
  const res = await visit(`/auth/callback?code=c&state=${authorize.searchParams.get("state")}`);
  expect(res.headers.get("location")).toBe(`${APP}/`);
}

describe("Auth0 session", () => {
  it("keeps the roles claim after sign-in, and still drops other custom claims", async () => {
    claims = { sub: "auth0|1", name: "Ada", [ROLES_CLAIM]: ["analyst"], "https://other.example/x": "y" };
    expiresIn = 3600;
    await signIn();

    const { getViewer } = await import("./session");
    expect(await getViewer()).toEqual({ name: "Ada", role: "analyst", mode: "auth0" });
    const { auth0 } = await import("./auth0");
    expect((await auth0().getSession())?.user).toEqual({ sub: "auth0|1", name: "Ada", [ROLES_CLAIM]: ["analyst"] });
  });

  it("updates the roles when the access token is refreshed", async () => {
    claims = { sub: "auth0|1", name: "Ada", [ROLES_CLAIM]: ["viewer"] };
    expiresIn = 60;
    await signIn();
    claims = { ...claims, [ROLES_CLAIM]: ["admin"] };
    vi.useFakeTimers({ toFake: ["Date"], now: Date.now() + 5 * 60_000 }); // the access token has expired

    const { getApiToken, getViewer } = await import("./session");
    expect(await getApiToken()).toBe("at");
    expect((await getViewer())?.role).toBe("admin");
  });

  it("gives no role to a user without the claim", async () => {
    claims = { sub: "auth0|2", name: "Bob" };
    expiresIn = 3600;
    await signIn();

    const { getViewer } = await import("./session");
    expect(await getViewer()).toEqual({ name: "Bob", role: null, mode: "auth0" });
  });
});
