# Retention: categories, floors, templates and calendar

Values are **defaults** that each organization edits through a versioned template.

| Cat. | Action | Default | Floor |
|---|---|---|---|
| A | Delete physically at once | 0 | Only shortened, never extended |
| B | Dissociate now (random id, no equivalence table), delete at expiry | 183 days | Never 0; platform minimum (30 days, to validate) |
| C | Block (identifiable but sealed, access with a recorded cause); delete or anonymize at expiry | 1826 days | 730 days. Below the recommended value needs a justification and a **second org admin** |
| D | Anonymize irreversibly and keep | No term, editable | Never 0 |
| Suspended retention | Stops everything, including dissociation of B | Until released | n/a |

`login_history` has its **own fixed term**: 30 days from each record (the T&C promise exactly that number).
A template may only shorten it, and the C floors do not apply to it.

## Where it lives

- `retention_floors`: minimum and recommended days per category (platform).
- `privacy_data_catalog`: one row per `data_key` with category, trigger, action, default term, purpose, source,
  recipients, legal basis and es/en/pt descriptions. `fixed_term` marks login history.
- `retention_templates` and `retention_template_terms`: versioned (`DRAFT`, `PENDING_APPROVAL`, `PUBLISHED`,
  `ARCHIVED`), per `scope_key`. `organizations.retention_template_id` and `retention_template_version` point
  at the one an organization applies (NULL follows the catalog defaults).
- `privacy_business_calendar`: non-business dates per scope, on top of weekends.

`RetentionFloorPolicy` validates a term: it returns whether it is allowed, whether a justification is needed and
whether a second admin must approve, with a stable reason code. An organization with a single admin cannot
publish a term that needs a second one; a super admin never replaces that approval.

## Editable per data key

The term (within floors), the trigger (only among those the data admits) and the action (only among those of
its category). The immediate deletion of category A is never editable.

## Open points

Publishing a template that changes an already published term must notify affected members (PP-12). Until it
is resolved, `users.privacy.templates.publish-enabled` stays `false` in production. The category B floor (30
days) has no legal source and must be validated.

## Retired student numbers (legajos)

A student number is unique **per organization** (V160). When an account is erased only the HMAC of its number is
kept, in `retired_legajos` with primary key `(scope_key, legajo_hmac)`, where `scope_key` is the organization id (or
`PLATFORM`): the number is retired **in that organization only**, so retiring 12345 in one institution never
blocks 12345 in another. The HMAC itself does not include the organization (`LegajoHasher` is unchanged); the
organization is part of the key. The row has no term, which is pending legal validation (it may be personal data).
The registration check against this table and the reveal of a sealed identity arrive in PR 3.
