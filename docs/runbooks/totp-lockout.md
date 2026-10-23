# A user is locked out by TOTP

There is no admin screen to reset someone's TOTP: it is out of scope of the
first delivery (SPEC-totp-second-factor.md). This is the manual procedure.
Nothing is deleted: the rows are marked as disabled, like every other deletion
in this service.

## When it applies

The user lost the phone **and** has no recovery code left. If they still have a
recovery code, they do not need you: they enter it where the app code is asked,
and then turn TOTP off themselves from their profile.

## Before touching the database

Confirm who is asking by a channel other than the account itself. The user
cannot prove their identity with the second factor, which is the very thing
that is missing, so treat the request like a password reset for a stranger.
Write down who asked, who approved and when.

## Procedure

Run it against `users-service`'s MySQL, in one transaction.

```sql
START TRANSACTION;

-- 1. Find the account and check TOTP really is what blocks it.
SELECT id, email FROM users WHERE email = '<email>' AND deleted_at IS NULL;
SELECT id, status, confirmed_at FROM user_totp
 WHERE user_id = '<user id>' AND disabled_at IS NULL;

-- 2. Disable the enrolment and retire its recovery codes.
UPDATE user_totp
   SET disabled_at = NOW(6), updated_at = NOW(6)
 WHERE user_id = '<user id>' AND disabled_at IS NULL;

UPDATE user_recovery_code
   SET used_at = NOW(6), updated_at = NOW(6)
 WHERE user_id = '<user id>' AND used_at IS NULL;

COMMIT;
```

From the next login the account uses the e-mail code again. Tell the user to
set TOTP up again from their profile, which issues a **new** secret: the old
entry in their authenticator app no longer works and should be deleted.

Sessions that are already open are not closed. If the account may be
compromised, close them too (deactivation closes every session; a password
change closes the session of the person who changed it).

## If the encryption key is lost or changed

`TOTP_ENCRYPTION_KEY` encrypts every stored secret and keys the recovery-code
hashes. If it is lost or replaced, **no** stored secret can be decrypted and no
recovery code matches: every user with TOTP active is locked out at once.

- The service does not start without a valid key, so this shows up
  immediately.
- Restoring the previous key fixes it. Keep the key in the secret store, apart
  from the database backup.
- If the key is truly gone, apply the procedure above to every enrolment:
  remove the `AND user_id = ...` filters, and tell the users to set TOTP up
  again.
