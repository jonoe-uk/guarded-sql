# Auth0 setup

The browser signs in with Auth0 (OIDC, authorization code flow) through the Next.js BFF. The BFF
keeps the session in an encrypted cookie and calls the API with a short-lived **access token**
whose audience is the API. The API verifies the token itself (RS256 signature against the tenant
JWKS, issuer, audience, expiry and a maximum age) and reads the user's role from a namespaced claim.
The browser never holds an access token.

## 1. API

Applications → APIs → Create API

- Identifier (audience): `https://api.guarded-sql.jonoe.dev`. Use the same value for `AUTH0_AUDIENCE` in both web and API.
- Signing algorithm: RS256
- **Token expiration: 600 seconds.** The API also rejects tokens issued more than
  `MAX_TOKEN_AGE_SECONDS` (default 900) ago, so this must stay under 15 minutes.
- Allow offline access: on (lets the BFF refresh tokens silently)

## 2. Application

Applications → Create → Regular Web Application

- Allowed Callback URLs: `http://localhost:3000/auth/callback, https://<your-vercel-domain>/auth/callback`
- Allowed Logout URLs: `http://localhost:3000, https://<your-vercel-domain>`
- Refresh Token Rotation: on, with an absolute lifetime of 8 hours
- Copy Domain, Client ID and Client Secret into the web app's environment (`AUTH0_DOMAIN`,
  `AUTH0_CLIENT_ID`, `AUTH0_CLIENT_SECRET`). Generate `AUTH0_SECRET` with `openssl rand -hex 32`.

## 3. Roles

User Management → Roles: create `viewer`, `analyst`, `admin`.

Then Actions → Library → Build Custom → *Post Login* named `add-roles-claim`:

```js
exports.onExecutePostLogin = async (event, api) => {
  const ns = "https://guarded-sql.jonoe.dev";
  const roles = event.authorization?.roles ?? [];
  api.accessToken.setCustomClaim(`${ns}/roles`, roles);
  api.idToken.setCustomClaim(`${ns}/roles`, roles);
  if (event.user.email) api.accessToken.setCustomClaim(`${ns}/email`, event.user.email);
};
```

Deploy it and add it to the Login flow. The claim name must match `ROLES_CLAIM` (default
`https://guarded-sql.jonoe.dev/roles`) in both apps. A user with none of the three roles gets HTTP 403 from the API.

## 4. Demo accounts (one per role)

Create three database-connection users, assign one role each, and publish their credentials in the
README for the live demo:

| Email | Role |
|---|---|
| `viewer@demo.guarded-sql.jonoe.dev` | viewer |
| `analyst@demo.guarded-sql.jonoe.dev` | analyst |
| `admin@demo.guarded-sql.jonoe.dev` | admin |

These are safe to publish because every role is read-only by construction: the API only runs guarded
SELECTs, and the warehouse identities hold `SELECT` only. To keep them from being taken over, turn off
"Change password" and "Forgot password" for that connection (or use a dedicated connection with sign-ups
disabled), and turn on Attack Protection (brute-force and suspicious-IP throttling).

## 5. Switch the apps to Auth0

```bash
# web (Vercel)
AUTH_MODE=auth0  AUTH0_DOMAIN=...  AUTH0_CLIENT_ID=...  AUTH0_CLIENT_SECRET=...
AUTH0_SECRET=...  AUTH0_AUDIENCE=https://api.guarded-sql.jonoe.dev  APP_BASE_URL=https://<domain>
# api (Container Apps)
AUTH_MODE=auth0  AUTH0_DOMAIN=<tenant>.eu.auth0.com  AUTH0_AUDIENCE=https://api.guarded-sql.jonoe.dev
```

`AUTH_MODE=dev` (the local role picker) is refused by both apps when `APP_ENV=production`.
