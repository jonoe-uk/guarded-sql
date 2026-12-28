import "server-only";
import { Auth0Client, filterDefaultIdTokenClaims } from "@auth0/nextjs-auth0/server";

import { ROLES_CLAIM } from "./config";

let client: Auth0Client | null = null;

/** Created lazily so dev mode runs without any Auth0 configuration. */
export function auth0(): Auth0Client {
  if (!client) {
    client = new Auth0Client({
      authorizationParameters: {
        audience: process.env.AUTH0_AUDIENCE,
        scope: "openid profile email offline_access", // refresh tokens keep short-lived access tokens renewable
      },
      session: {
        rolling: true,
        absoluteDuration: 60 * 60 * 8, // 8h hard cap on a browser session
        inactivityDuration: 60 * 30, // 30 min idle timeout
      },
      // By default the SDK drops every custom claim from session.user, so the roles have to be kept here.
      beforeSessionSaved: async (session) => ({
        ...session,
        user: {
          ...filterDefaultIdTokenClaims(session.user),
          sub: session.user.sub,
          [ROLES_CLAIM]: session.user[ROLES_CLAIM],
        },
      }),
    });
  }
  return client;
}
