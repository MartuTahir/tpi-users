# users-service

Owner of platform identity: registration, credentials, sessions, roles and
token issuance. It is **not reachable from outside**: every request comes in
through the API gateway, which validates the JWT and passes the identity down
as `X-*` headers.

## Modules

| Module | Responsibility |
|---|---|
| `auth/` | Credentials, second factor (e-mail OTP and TOTP), tokens, sessions, password reset. Issues and validates. |
| `users/` | People, account states, roles, whitelist, invitations, terms, organizations. Owns the data. |
| `shared/` | Errors, security, account gates, events and outbox, audit, mail, Google identity. |

`auth/` and `users/` belong to the same service and call each other directly,
through `CredentialService`, `EphemeralTokenService` and
`InvitationRedemptionService` only.

## Diagrams

- [Class diagram](/diagrams/class_diagram.md): the domain model.
- [Components diagram](/diagrams/components_diagram.md): the service and what it talks to.
- [Sequence diagrams](/diagrams/sequences_diagram.md): login with a second factor, the outbox, and async student enrollment.

## Other references

| Need | Where |
|---|---|
| Live API reference (Swagger UI) | `/api/users/public/docs` with the stack up |
| Every configuration variable | `docs/ENVIRONMENT.md` |
| Which document to read for what | `docs/README.md` |
| Kafka topics and payloads | `docs/KAFKA-EVENT-CONTRACTS.md` |
| Error `type` and `code` values | `docs/ERROR-CODES.md` |
| House rules for contributors and agents | `AGENTS.md` |
