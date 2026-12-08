# ADR 0012: Security: RS256 JWTs issued by the dashboard, verified by every service; roles agent and admin

- Status: Accepted
- Date: 2026-12-08

## Context

Until Phase 6 every API was open, and the orchestrator took the approver's name from the request
body (`decidedBy`), so anyone could approve as anyone. The spec asks for Spring Security with JWT
for the dashboard and the APIs, and two roles: agent and admin. The demo must still start with one
`docker compose up` and no identity provider to set up.

## Decisions

**1. One shared library, `trippulse-security`, and stateless bearer tokens everywhere.** Each service
gets the same filter chain from an auto-configuration and states only its own rules:

| Service | Open | Agent | Admin |
|---|---|---|---|
| all | `/actuator/health`, `info`, `prometheus`; `/error` | | other actuator endpoints |
| ingestion-service | `/api/v1/feeds/**` (supplier webhooks) | simulator reads | simulator writes (seed, play) |
| impact-engine | | `/api/v1/**` | |
| rebooking-orchestrator | | `/api/v1/**` | retry of a `FAILED` saga (checked in the service) |
| supplier-adapters | `/api/v1/suppliers/**` (called by the orchestrator) | chaos reads | chaos writes |
| ai-communication-service | | `/api/v1/**` | |
| ops-dashboard | UI files, sign-in, JWKS, WebSocket handshake | `/api/v1/ops/**`, live feed | |

No sessions, no cookies: CSRF protection is off because there is nothing ambient for a forged
request to carry. Anything a service did not mention needs a valid token. Admin implies agent.

The service-to-service and webhook endpoints stay open on the private network for now; in a
deployment they would take client-credentials tokens or mTLS (Phase 7 hardening).

**2. The dashboard issues the tokens; services verify them with its public key.** Sign-in is
`POST /api/v1/auth/login` on the dashboard. Tokens are RS256, 60 minutes, with `iss`
(`trippulse-ops-dashboard`), `aud` (`trippulse-api`), `sub`, `name`, `roles`, `iat`, `nbf`, `exp`
and `jti`. The public key is served as a JWK set at `/.well-known/jwks.json`; services fetch it
on first use and again when a token carries an unknown key id (the id is the key's RFC 7638
thumbprint). Every service applies the same validator: signature, RS256 only (an HS256 token
signed with the public key as an HMAC secret is rejected, see `TripPulseJwtDecodersTest`),
expiry with 30 s skew, issuer, audience, and a non-blank subject.

Asymmetric keys mean no service holds anything that can mint a token. An external identity
provider (Keycloak, Entra ID, Auth0) would replace only the issuing half: services already speak
JWKS, so they would change two properties.

**3. Demo accounts from configuration, handled carefully.** `agent` and `admin` get their passwords
from the environment (`DASHBOARD_AGENT_PASSWORD`, `DASHBOARD_ADMIN_PASSWORD`). Passwords are
BCrypt-hashed at start-up and only the hashes are kept; an account with no password is not created;
shorter than 8 characters is a start-up error. Sign-in answers "unknown user or wrong password"
for both cases and spends the same BCrypt work on an unknown user, so neither the message nor the
timing reveals which accounts exist. Five failures for one username from one address within five
minutes return 429 with `Retry-After`; keying on the pair means an attacker elsewhere cannot lock
a real agent out. Every attempt is logged without the password.

**4. The signing key.** By default a 2048-bit key is generated at start-up and logged as such:
tokens end when the dashboard restarts, which is acceptable for a demo and needs no secret in the
repository. `DASHBOARD_SIGNING_KEY_LOCATION` points at a PEM PKCS#8 key for a stable key or for
several dashboard instances (keys under 2048 bits are refused). Rotation is publishing a second key
in the JWK set before signing with it.

**5. The WebSocket is authenticated at the STOMP level.** Browsers cannot set headers on a
WebSocket handshake, so `/ws` is open and the token travels in the STOMP CONNECT frame. A channel
interceptor checks it (valid, AGENT role) before anything flows, allows SUBSCRIBE only to
`/topic/ops`, and refuses SEND: the feed is one-way and actions go through the audited HTTP API.
The token's expiry is kept with the session; a sweeper closes sockets whose token has expired
(close code 4401), and the browser asks the person to sign in again. Allowed origins are the
same origin plus the Vite dev server.

**6. The browser keeps the token in `sessionStorage`, behind a strict CSP.** It survives a reload,
not a closed tab, and is never sent automatically. The risk of script-readable storage is XSS,
so the dashboard serves `Content-Security-Policy: default-src 'self'; script-src 'self';
style-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'` (no inline script
or style anywhere in the UI), plus `X-Frame-Options: DENY` and `Referrer-Policy: no-referrer`.
An httpOnly cookie would hide the token from scripts but bring back CSRF, and it does not fit
the plain `Authorization` header that every other service expects.

## Consequences

- Every API call, curl included, now needs a token: `TOKEN=$(curl ... /api/v1/auth/login | sed ...)` (see the README).
  The http/ samples sign in first.
- Who approved, rejected or retried a saga is the token's subject, recorded by the orchestrator.
  `decidedBy` in request bodies is gone.
- No refresh tokens: after 60 minutes the person signs in again. Short-lived tokens keep a stolen
  token's value low, and there is no revocation list to run.
- Changing the signing key is not instant everywhere. The dashboard rejects old tokens at once,
  but the other services cache the JWKS and accept tokens signed with the old key until their
  cache refreshes (about 5 minutes, seen in the demo). For a planned rotation, publish the new
  key first and sign with it later; for a leaked key, also restart the services.
- Tests mint tokens with a per-JVM test key (`TestJwts` in the security test-jar), so no test
  depends on the dashboard running.
