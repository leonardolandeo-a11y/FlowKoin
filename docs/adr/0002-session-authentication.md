# ADR 0002: Session-based authentication

- **Status:** accepted
- **Date:** 2026-12-24

## Context

Every service operation needs a trusted `userId`. FlowKoin is one backend with one database and handles financial
data, so revoking access quickly matters more than validating requests without a lookup.

## Decisions

### 1. Server-side sessions in PostgreSQL

Spring Session JDBC stores the session; the browser holds only a random ID in an `HttpOnly`, `Secure`,
`SameSite=Strict` cookie. Sessions expire after 30 idle minutes, and 12 hours after login even if in use.

- Logout and password changes take effect at once, because the session row is deleted.
- Login always discards the previous session and creates a new one, which prevents session fixation.
- The session holds only the user ID and credential version, never the password hash.
- *Rejected:* JWT. A stolen token stays valid until it expires, and real revocation needs refresh tokens plus a
  denylist, which is a session again. *Deferred:* an external identity provider.

Every authenticated request compares the session with `users`: it is destroyed if the user is inactive or if
`credential_version` has changed. A password change raises that version, and a login stores the version read in the
same row as the hash it verified, so a login overlapping the change produces a session that is already unusable.

- *Rejected:* reusing the optimistic `@Version`, since any profile edit would log the user out.
- *Rejected:* locking the user row during login. It holds a connection through BCrypt, and the session is written
  after that transaction ends.
- *Rejected:* caching the check, which delays revocation. Its cost is one primary key lookup per request.

A login re-reads the user after checking the password and fails if the version or `active` changed, so it does not
answer 200 once a change has committed. This read also supplies the response, so it costs no extra query.

Deactivating a user raises `credential_version` through a database trigger, because deactivation is done with SQL and
reactivation must not revive old sessions. The trigger also raises the row version, so a password change that loaded
the user earlier fails with 409 instead of writing `active = true` back.

### 2. CSRF token

Cookies are sent automatically, so every state-changing request must also send the value of the `XSRF-TOKEN` cookie
in the `X-XSRF-TOKEN` header. Another site cannot read that cookie. Login requires it too, and it changes on login.

### 3. Passwords

- BCrypt with strength 12, about 400 ms per check when measured on the development computer. Hashes carry a `{bcrypt}`
  prefix, so the algorithm can change later.
- At least 12 characters and no composition rules. At most 72 bytes, because BCrypt ignores the rest.
- *Rejected for now:* Argon2id. It resists GPU cracking better and has no 72-byte limit, but needs Bouncy Castle
  and about 16 MiB per check. The prefix allows a later move by rehashing at login.
- At most 4 hashes run at once per instance. A request waits up to 2 seconds for a turn, then gets 503. Without the
  cap, a burst of logins would slow every other endpoint. The attempt stays counted, since refunding it would let an
  attacker who saturates hashing reset a counter.
- Hashing runs outside database transactions, so it does not hold a pooled connection.

### 4. Login attempts

- 5 failures per email **and** IP address, and 50 per IP address, within 15 minutes. Blocking an email everywhere would
  let anyone lock its owner out.
- Each attempt is recorded **before** the password is checked and removed on success. Counting only finished failures
  would let many parallel guesses through before the first one is recorded. An advisory lock per IP address
  serialises the count.
- Emails are stored as SHA-256 hashes, since people sometimes type a password in the email field.
- An unknown email costs the same hashing work and returns the same error as a wrong password.

Registration is limited to 5 attempts per IP address per hour. Successful and duplicate attempts count, since each
costs a hash and can reveal whether an email exists. It has its own table so it does not use up the login quota.

Expired attempts are deleted in small batches as new ones arrive, and purged every hour so that IP addresses do not
stay when there is no traffic.

Registering an email that exists answers 409, which reveals that it has an account. *Accepted:* a uniform answer only
helps with email confirmation, and there is no email provider; without one, an attacker can still find out by logging
in with the password just submitted. The limit slows probing, and `registration-enabled=false` removes it.

All limits are under `flowkoin.security` and are validated at startup.

### 5. Request bodies and errors

Bodies over 16 KiB get 413, checked before sessions and security, including chunked requests. Authentication, CSRF,
size and rate errors are RFC 9457 problem details; 429 carries `Retry-After`.

### 6. Closed by default

Only registration, login, logout and the health check are public. Registration can be turned off with
`flowkoin.security.registration-enabled`. Controllers take the user ID only from the session.

## Consequences

- One session lookup and one user lookup per authenticated request.
- A login or request that passed its last check just before a change committed completes; its session is rejected on
  the next request.
- Session IDs are stored unhashed by Spring Session, so read access to `spring_session` grants access to live sessions.
- Behind a reverse proxy, `server.forward-headers-strategy` must be configured. Otherwise every client shares the
  proxy's IP address and its limit.
- IP limits can be evaded by rotating addresses, and nothing caps guesses per account across addresses.
- There is no email provider, so there is no password recovery, and registration reveals whether an email exists.
