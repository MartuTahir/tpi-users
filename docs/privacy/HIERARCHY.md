# Who resolves a data request, and what each action needs

Implemented by `ResolverPolicy`, `DataRequestAccessGuard`, `PrivacyStrongConfirmation`, `PrivacySupportDenial` and
`DataRequestStateMachine`. Tested by `DataRequestHierarchyIT`, `DataRequestLifecycleIT`,
`PrivacyStrongConfirmationIT` and `RequesterTypeIT`.

## The tier is fixed at creation and never escalates

| Who files | Tier | Who resolves (never the requester) |
|---|---|---|
| Student, professor, staff | `ORGANIZATION` | The resolvers of their organization |
| Organization admin | `PLATFORM` (`REQUESTER_IS_ORG_ADMIN`) | Super admins with `platform.data-requests.resolve` |
| Platform account that is not a super admin | `PLATFORM` (`REQUESTER_NOT_SUPER_ADMIN`) | Super admins |
| Super admin | `PLATFORM_PEER` (`REQUESTER_IS_SUPER_ADMIN`) | Any other active super admin; one approval is enough |

An **organization resolver** is a qualified holder of the organization admin pack
(`LastOrgAdminRule.AdminState.qualifies()`), with role `ADMIN`, that effectively holds
`users.data-requests.resolve`. Eligibility is evaluated again on **every** action: a custom pack that gives the
permission to a professor does not make them a resolver.

Being overdue sets a flag and nothing else: the request stays in the inbox of its tier. An organization with
no resolver left keeps the request; platform receives only the task `RESOLVER_UNAVAILABLE`, with ids and no
identity. A super admin with no peer leaves the request waiting, with an audit entry, and never resolves it.

## Visibility

- Another person's request answers **404** (anti-enumeration), also across organizations.
- The requester acting on their own request as an admin answers **403** (`USERS_DATA_REQUEST_OWN`).
- Requests of organization admins are in the platform chain and the platform inbox, never in the organization
  inbox, so colleagues do not learn that someone asked (exception to N-31).
- Platform endpoints never use `X-Organization-Id`: the organization comes from the request row.
- The privacy admin surface reads **effective permissions**, never the role headers
  (`PrivacyPermissionInterceptor`): an organization admin never reaches a platform endpoint, a forged
  organization header does not widen the scope, and a platform support session is denied everywhere.

## What each action needs

| Action | Who | Confirmation |
|---|---|---|
| File, desist | The person | Password + fresh second factor |
| Log a written request (intake) | Staff with `users.data-requests.intake` | Password + fresh second factor |
| Verify identity, review, decide, ask for information | Resolver (not the requester) | Password + fresh second factor, **TOTP enabled** (`USERS_PRIVACY_TOTP_REQUIRED`) |
| Edit or publish the template, calendar, profile, floors | Admin with the matching permission | Password + fresh second factor |
| Read the identity of a request | Reader with an active **privacy elevation** (10 minutes, tied to the session) | Elevation = password + fresh second factor |

The second factor is always verified (single use); a trusted device never replaces it. Failed attempts are
audited and count against the existing lock. Irreversible actions (execution, batches, restores, reveals; next
PR) will also ask to type the scope; `PrivacyStrongConfirmation.require` already supports it.

## States

`RECEIVED -> IDENTITY_VERIFIED -> IN_REVIEW -> APPROVED`, with `REJECTED` and `CANCELLED` as exits. A request filed
by the person with the strong confirmation starts `IDENTITY_VERIFIED` (method `REAUTH`); one logged by staff
starts `RECEIVED` and an admin verifies it (`ADMIN_VERIFIED`) or rejects it as "identity not proven". Only the
person desists; an admin rejects, with the legal basis (norm) and the reason. A partial approval leaves the request
`APPROVED` with a reduced scope. Execution (`IN_EXECUTION` and after) arrives with the orchestrator.

## Limits

Five requests per person per 24 hours, one open request per type, `HEIR` (universal successor) only for `ACCESS`.
