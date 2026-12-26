# ADR 0002: Session-based authentication

- **Status:** accepted
- **Date:** 2026-12-24

## Context

Every service operation needs a trusted `userId`. FlowKoin is one backend with one database and handles financial
data, so revoking access quickly matters more than validating requests without a lookup.

## Decisions

### 1. Server-side sessions in PostgreSQL

Spring Session JDBC stores the session; the browser holds only a random ID in an `HttpOnly`, `Secure`,
`SameSite=Strict` cookie. Sessions expire after 30 idle minutes.

- Logout and password changes take effect at once, because the session row is deleted.
- Login always discards the previous session and creates a new one, which prevents session fixation.
- The session holds only the user ID, never the password hash.
- *Rejected:* JWT. A stolen token stays valid until it expires, and real revocation needs refresh tokens plus a
  denylist, which is a session again. *Deferred:* an external identity provider.

### 2. CSRF token

Cookies are sent automatically, so every state-changing request must also send the value of the `XSRF-TOKEN` cookie
in the `X-XSRF-TOKEN` header. Another site cannot read that cookie. Login requires it too, and it changes on login.

### 3. Passwords

- BCrypt with strength 12, about 400 ms per check when measured on the development computer. Hashes carry a `{bcrypt}`
  prefix, so the algorithm can change later.
- At least 12 characters and no composition rules. At most 72 bytes, because BCrypt ignores the rest.
- Hashing runs outside database transactions, so it does not hold a pooled connection.

### 4. Login attempts

- 5 failures per email **and** IP address, and 50 per IP address, within 15 minutes. Blocking an email everywhere would
  let anyone lock its owner out.
- Each attempt is recorded **before** the password is checked and removed on success. Counting only finished failures
  would let many parallel guesses through before the first one is recorded. An advisory lock per IP address
  serialises the count.
- Emails are stored as SHA-256 hashes, since people sometimes type a password in the email field.
- An unknown email costs the same hashing work and returns the same error as a wrong password.

### 5. Closed by default

Only registration, login, logout and the health check are public. Registration can be turned off with
`flowkoin.security.registration-enabled`. Controllers take the user ID only from the session.

## Consequences

- One session lookup per request.
- A login with the old password that is already in progress while the password changes can still create a session.
- An existing session is not closed if the user is marked inactive directly in the database.
- Session IDs are stored unhashed by Spring Session, so read access to `spring_session` grants access to live sessions.
- Behind a reverse proxy, `server.forward-headers-strategy` must be configured. Otherwise every client shares the
  proxy's IP address and its limit.
- Registration is not rate limited and request bodies have no size limit yet. Both need a limit before the API is
  exposed to the internet; until then, turn registration off once the needed users exist.
- There is no email provider, so there is no password recovery, and registration reveals whether an email exists.
