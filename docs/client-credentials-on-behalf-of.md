# Client credentials with an acting account

`POST /api/users/public/auth/token` accepts the optional `on_behalf_of` field for
`client_credentials` requests:

```json
{
  "client_id": "backoffice-service",
  "client_secret": "...",
  "grant_type": "client_credentials",
  "scope": "users.profile.read",
  "audience": "users-service",
  "on_behalf_of": "7d854d30-a27d-4a88-8ba4-403565a403ca"
}
```

Users issues a service token containing the signed `on_behalf_of` UUID only when
the client has the internal `users.authz.on-behalf-of` grant in its allowed
scopes and the referenced account exists, is not deleted, and has `ACTIVE`
status. The grant is configured per client and is not enabled by default. It is
an opt-in control; do not include it in the requested token `scope`.

Requests without `on_behalf_of` continue to issue ordinary service tokens with
the existing claims. A malformed actor, a client without the grant, or a
missing, deleted, suspended, or otherwise inactive account is rejected with a
400 validation problem.
