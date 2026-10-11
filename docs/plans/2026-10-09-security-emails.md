# Task 4190: Security Email Events

**Goal:** Map `PASSWORD-CHANGED` and remote session closure to security email notifications via the `outbox_events` table (handled by `NotificationEventPublisher`), ensuring zero credential leakage and preserving transaction resilience.

## Overview
This task ensures users are proactively notified of critical security events on their account.
- `PASSWORD-CHANGED`: Sent whenever the user voluntarily changes their password or completes a password reset.
- `REMOTE-LOGOUT`: Sent whenever a session is forcefully closed from another device.

These events only transmit the `firstNames` variable to personalize the notification. No session tokens, IPs, or hashed/plain passwords will be included, upholding the project's security constraints.

## Task 1: Extend Email Contracts
- **Modify:** `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/notifications/EmailType.java`
- **Action:** Add two new enum values:
  - `SECURITY_PASSWORD_CHANGED("EMAIL_PASSWORD_CHANGED")`
  - `SECURITY_SESSION_CLOSED("EMAIL_REMOTE_LOGOUT")`

## Task 2: Trigger Password Changed Email
- **Modify:** `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/auth/services/PasswordService.java`
- **Action:** 
  - Update `publishPasswordChanged` to retrieve the user's contact information using `credentials.backupMailbox(userId)`.
  - Issue the mail event: `mails.send(EmailType.SECURITY_PASSWORD_CHANGED, userId, backup.accountEmail(), Map.of("firstNames", backup.firstNames()))`.

## Task 3: Trigger Remote Session Closure Email
- **Modify:** `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/auth/services/SessionManagementService.java`
- **Action:** 
  - Inject `NotificationEventPublisher mails` and `CredentialService credentials`.
  - Update `deleteSession(UUID userId, String targetSid)` and `deleteSessions(...)`.
  - After successfully revoking the target sessions, retrieve contact info via `credentials.backupMailbox(userId)`.
  - If a session was actually revoked, issue the mail event: `mails.send(EmailType.SECURITY_SESSION_CLOSED, userId, backup.accountEmail(), Map.of("firstNames", backup.firstNames()))`.

## Task 4: Testing & Verification
- **Modify:** `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/auth/SessionManagementServiceTest.java`
  - Assert that `mails.send` is called exactly once with `EmailType.SECURITY_SESSION_CLOSED` when a session is deleted.
- **Modify:** `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/auth/PasswordResetIT.java`
  - Add assertions to ensure `EMAIL_PASSWORD_CHANGED` appears in `outbox_events`.
- **Modify:** `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/auth/SessionManagementIT.java`
  - Add assertions to ensure `EMAIL_REMOTE_LOGOUT` appears in `outbox_events` after remote session termination.
