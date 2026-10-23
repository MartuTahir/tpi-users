# Spec — User mini profile with banner

## Status and scope

| Piece | Repository | Status |
|---|---|---|
| Banner storage, banner endpoints, mini profile endpoint | `tpi-users` | Implemented |
| `GenericPopover` primitive | `2026-PIV-TPI-UI-KIT` | In review (PR #80) |
| Author trigger and `authorSelected` event in `GenericChat` | `2026-PIV-TPI-UI-KIT` | Pending |
| `UserMiniProfilePopover`, banner editing, chat wiring | `2026-PIV-TPI-FE` | Pending |
| Chat contract (`authorId` in history and live messages) | `tpi-notifications` | Nothing to change |

- Goal: let a signed-in person open a visual summary of another user in an enriched popover (a hovercard, like the profile cards of Steam or Discord) without leaving the current page.
- No external team is needed to store or read the mini profile. The Chat and UI kit teams take part only to enable the opening point inside chat messages.
- The first integration is the chat of `tpi-notifications`; Profile comes with it. Other screens can adopt the component later without blocking the core.
- This document is the functional and technical source of truth for backend and frontend.

## 1. Functional goal

When a person selects the avatar or name of another user, the system shows a mini profile with:

- a banner image;
- the avatar overlapping the banner;
- first and last name;
- the GitHub username, if an account is linked;
- the existing short profile description, if filled in;
- the optional profile data the person filled in: location (country and city), time zone, workplace and social links;
- a **Ver perfil** action that navigates to the existing full profile.

The mini profile is an **enriched, interactive popover**. It must work on desktop and on touch devices and must not depend on mouse hover alone.

## 2. V1 decisions

### 2.1 Included content

| Element | Source | Behavior |
|---|---|---|
| Banner | New user field (`users.banner_ref`) | Without one, a theme gradient is shown |
| Avatar | Current profile | Without one, initials are shown |
| Full name | Current user | Always visible |
| Visible identifier | Linked GitHub account | Shown as `@username`; omitted if none |
| Description | `user_profile_details.description` | Current maximum of 250 characters; omitted if empty |
| Location | `user_profile_details.country`, `city` | Shown on one line (`Córdoba, Argentina`); omitted if both are empty |
| Time zone | `user_profile_details.time_zone` | Shown as the person's local time; omitted if empty |
| Workplace | `user_profile_details.workplace` | Free text, up to 100 characters; omitted if empty |
| Social links | `user_profile_details.social_links` | Up to four absolute http(s) URLs (LinkedIn, GitHub, Instagram, website), shown as icons; omitted if none |
| Ver perfil | Existing route | Navigates to `/profile/public/:id` |

### 2.2 Out of scope

V1 does not include:

- an AulaQuest-specific username;
- custom status, online presence or "shower thought" style text;
- friends, direct messages or recent activity;
- badges, inventory or statistics;
- animated or video banners;
- an image crop editor;
- unauthenticated access.

The identifier shown in the visual reference is represented by the existing GitHub username. An editable AulaQuest alias needs uniqueness, rename, moderation and reserved-name rules, so it is a separate feature.

## 3. User experience

### 3.1 Opening and closing

- The mini profile is a reusable `UserMiniProfilePopover` component built on the new `GenericPopover` primitive of the UI kit.
- `GenericPopover` is developed on its own branch of `2026-PIV-TPI-UI-KIT` and published as part of `@2026-p4-fe/ui`. It adds `@angular/cdk` as a required peer dependency, so the release that ships it is a minor one and consumers must install a compatible CDK.
- `GenericTooltip`, `GenericDropdown`, `GenericModal` and `GenericDrawer` are not adapted: they have different purposes and semantics.
- It opens with a click or tap on an enabled avatar or name, and with `Enter` or `Space` when the trigger has focus.
- On desktop it is a floating window anchored to the opener, without navigating or scrolling the page.
- The overlay positions itself, flips sides when there is no room and keeps a safe margin from the viewport edges.
- Recommended width is 320 to 360 px; its maximum height never exceeds the viewport, and the body scrolls if the content is taller.
- On small screens the same component may present itself as a modal or bottom sheet to avoid clipping. This is a responsive adaptation, not a different component.
- `Escape`, a second click on the trigger, a click outside and the mobile close button dismiss it.
- On close, focus returns to the opener.
- The trigger exposes `aria-expanded` and `aria-controls`. Because the content holds links or buttons, the floating content uses non-modal dialog semantics with predictable keyboard navigation.
- Essential content is never available only through hover. Hover-to-open on desktop may be evaluated later and is not part of V1.

### 3.2 Visual composition

1. Banner at the top, with a recommended visual ratio of 3:1.
2. Circular avatar overlapping the bottom edge of the banner.
3. Full name below the avatar.
4. GitHub username, when present.
5. Short description.
6. Compact details, only the ones that are set: location, local time and workplace, one short line each.
7. Social links as a row of icons.
8. **Ver perfil** action.

The banner is rendered with `object-fit: cover`. The source file is not required to have any particular aspect ratio.

### 3.3 States

- **Loading:** skeleton for banner, avatar and texts.
- **No banner:** gradient defined by theme tokens.
- **No avatar:** initials, as in the current profile.
- **No GitHub, description or profile details:** the block takes no space. A detail that was never filled in is left out, never shown as "not specified".
- **Not found or unavailable:** generic message and a way to close.
- **Transient error:** translated message and a retry action.

### 3.4 Editing your own banner

Editing is available from the person's own profile, never from someone else's mini profile.

- Accepted formats: JPEG, PNG and WebP.
- Maximum size: 5 MB.
- Recommended size: 1200 × 400 px.
- A preview is shown before the selection is confirmed.
- The person can replace or remove their banner.
- Having no banner is a valid state.

### 3.5 Opening from chat

The chat of `tpi-notifications` is the priority entry point:

- Selecting the avatar or name of the author of someone else's message opens the popover, anchored to that trigger, with their mini profile.
- On own messages the popover may open the person's own profile or do nothing; for V1, opening it consistently is recommended.
- Opening the mini profile must not select, edit, reply to or act on the message.
- The trigger must be an accessible button labeled with the user's name; the whole bubble must not be clickable.
- If the profile cannot be loaded, chat keeps working normally.

The current Chat contract already carries `authorId` in the history (`ChannelMessage`) and in live messages (`ChatLiveMessage`). `tpi-notifications` therefore does not query Users nor duplicate name, avatar or banner in its responses. The frontend uses that `authorId` to call `GET /api/users/profile/{id}/mini` only when the mini profile is opened.

Today `GenericChatMessage` keeps only `id`, `text` and `from`, and `GenericChat` does not represent each message's author. The integration needs an additive evolution of the UI kit supporting at least:

- `authorId`;
- optional display name and avatar to render the trigger;
- an `authorSelected` event that hands the `authorId` to the consuming frontend.

The generic component must not call Users directly. The application listens to `authorSelected`, keeps a reference to the trigger and opens the reusable mini profile popover there.

## 4. Privacy and permissions

- The mini profile requires an authenticated session.
- Any authenticated role may read the minimum data of an active user.
- A missing, deactivated or not-yet-active account returns a generic `404`, without revealing the state of the account.
- Service-to-service calls keep the existing `users.profile.read` scope.
- The mini profile never shows e-mail, legajo, account status, permissions or access dates.
- It does not repeat the `email_visible_to_course` flag either: that preference governs the e-mail, which the card never carries, and the card has no course context to apply it in.
- The profile details (location, time zone, workplace, social links) are visible to any authenticated person, whatever their role or course. Product confirmed that visibility for this card.
- The privileged fields an administrator sees on the full profile page are not part of the reusable mini profile component.

**Why a separate endpoint.** `GET /api/users/profile/{id}` is deliberately closed to every STUDENT (CA2 of US #224, Taiga #1848): a student gets `403` and uses `GET /api/users/me` for their own data. `ProfileIT` and `ProfileScopeIT` enforce it. Opening that endpoint would have reverted an accepted rule of another user story, so the mini profile is served by its own endpoint, `GET /api/users/profile/{id}/mini`, with its own minimal contract: there is no field a role could unlock, so no caller flag can leak anything. `GET /profile/{id}` and its `ProfileResponse` do not change.

## 5. API contract

### 5.1 Read a mini profile

```http
GET /api/users/profile/{id}/mini
```

Accepts a signed-in person of any role, or a service holding `users.profile.read`.

Response:

```json
{
  "id": "uuid",
  "first_names": "Santiago",
  "last_names": "Palacios",
  "github_username": "santitup",
  "avatar_url": "https://storage.example/...",
  "banner_url": "https://storage.example/...",
  "description": "Short description of the user",
  "country": "AR",
  "city": "Córdoba",
  "time_zone": "America/Argentina/Cordoba",
  "workplace": "Techforb",
  "social_links": ["https://www.linkedin.com/in/santitup", "https://github.com/santitup"]
}
```

- `github_username`, `avatar_url`, `banner_url`, `description`, `country`, `city`, `time_zone` and `workplace` may be `null`. `social_links` is an empty array when none are set, never `null`.
- `country` is an ISO-3166-1 alpha-2 code and `time_zone` an IANA id; the client turns them into a country name and a local time.
- `social_links` holds absolute http(s) URLs already validated and normalised when they were saved (`PATCH /me/profile-details`); the card does not re-validate them.
- Storage object keys are internal and are not exposed by the mini-profile endpoint.
- `description`, `country`, `city`, `time_zone`, `workplace` and `social_links` come from `user_profile_details`. Its other fields (`email_visible_to_course`, first and last access) are never exposed.
- `avatar_url` and `banner_url` are presigned URLs valid for one hour. The frontend must not persist or cache them beyond that.
- Only an `ACTIVE` account is returned. A missing, deactivated or not-yet-active (`PENDING_EMAIL`, `PENDING_COURSE`) account answers the same `404` `route-not-found`.
- Errors: `403 access-denied` (a service token without the scope), `404 route-not-found`.

`GET /api/users/me` adds `banner_ref` and `banner_url` additively.

### 5.2 Request an upload URL for a banner

```http
POST /api/users/me/banner/upload-url
Content-Type: application/json

{
  "content_type": "image/webp",
  "size": 248120
}
```

Response:

```json
{
  "url": "https://storage.example/...",
  "key": "pending/banner/{userId}/{uuid}.webp",
  "expires_at": "2026-10-11T21:00:00Z"
}
```

The browser uploads the file straight to the signed URL, exactly like the avatar flow, with the same `Content-Type` that was requested (it is part of the signature). The URL lives for one minute. The field names (`size`, `url`, `expires_at`) are the avatar's on purpose, so a client can reuse a single upload routine for both images.

### 5.3 Confirm the banner

```http
PUT /api/users/me/banner
Content-Type: application/json

{
  "key": "pending/banner/{userId}/{uuid}.webp"
}
```

Response: the caller's updated profile (`GET /me` shape), including `banner_ref` and `banner_url`.

### 5.4 Remove the banner

```http
DELETE /api/users/me/banner
```

Idempotent: removing a banner that does not exist succeeds with `204`.

## 6. Persistence and storage

### 6.1 Database

Flyway migration `V102__users_banner_ref.sql` adds a nullable `banner_ref VARCHAR(255)` column to `users` and to `users_audit`. The audit listener copies every mapped field, so both tables must carry the column.

### 6.2 Objects

- Same bucket and storage configuration as profile avatars.
- Temporary prefix: `pending/banner/{userId}/`.
- Final prefix: `banners/{userId}/`.
- Same presigned-URL mechanism and temporary-object cleanup. The bucket's lifecycle rule expires the `pending/` prefix, which also covers `pending/banner/`; infrastructure only has to confirm it.
- Every confirmation attempt promotes to a different final key. The pending object is removed only after the user update succeeds, so an optimistic-concurrency conflict neither deletes a concurrent winner's live banner nor prevents retrying the failed attempt.
- When a banner is replaced, the previous object is deleted after the new one is confirmed.

### 6.3 Validation

The backend validates:

- that the temporary key belongs to the authenticated user and is a banner key (an avatar key is never accepted as a banner, nor the other way around);
- a 5 MB maximum size;
- MIME type and extension: JPEG, PNG or WebP;
- the real file signature (magic bytes), read from the promoted copy;
- that the object exists before promoting it;
- optimistic concurrency when replacing or removing.

V1 does not validate minimum dimensions in the backend. The frontend warns about the recommended size and shows how the image will be cropped.

## 7. Backend design

- `ProfileImageStorage` holds the object-storage plumbing shared by every profile image: presigned upload and read URLs, the stored-object checks, the promotion out of `pending/` and the best-effort delete. What differs per image (key shapes, error wording) stays with its service.
- `AvatarService` and `BannerService` both delegate to it. `AvatarRules` keeps the allowed types, size ceiling and upload TTL shared by both; `BannerRules` adds the banner key shapes.
- `BannerController` exposes the three `/me/banner` endpoints; `MiniProfileController` and `MiniProfileService` serve `GET /profile/{id}/mini`.
- The mini profile has its own `MiniProfileResponse` record, so a field cannot be added to it by reusing a role-dependent DTO. A person who never filled the extended profile has no `user_profile_details` row; the service then maps an empty, unsaved one, so the card gets null texts and no links.
- The batch endpoint (`POST /profile/mini/by-ids`) keeps its smaller contract (name, GitHub username and avatar) and is not affected.
- `User` and `UserAudit` carry `bannerRef`.
- Every endpoint is documented in OpenAPI.

## 8. Errors

| HTTP | Type | Case |
|---|---|---|
| 400 | `invalid-banner` | Invalid format, size, extension or signature |
| 403 | `access-denied` | The temporary key does not belong to the user, or the caller is a service |
| 404 | `banner-not-uploaded` | The temporary object does not exist at confirm time |
| 404 | `route-not-found` | The profile does not exist or is not available |
| 409 | `banner-conflict` | Conflict while replacing or removing |
| 503 | `storage-unavailable` | The storage is not available |

Avatar errors are unchanged. Note that the avatar answers `400 avatar-not-uploaded` for a missing object while the banner answers `404 banner-not-uploaded`. Backend messages never include internal keys, signed URLs or storage provider details.

## 9. Frontend work

1. Extend the `MeResponse` and `PublicProfile` models with banner and description.
2. Add to the profile service the operations to request an upload, confirm and remove a banner.
3. Build a reusable presentational component for the card.
4. Build `UserMiniProfilePopover`: it receives a `userId` and the reference to its trigger, loads `GET /profile/{id}/mini` and handles loading, error and retry.
5. Reuse the visual component on the `/profile/public/:id` page for consistency.
6. Add banner editing to the person's own profile.
7. Add translations and error mappings.
8. Use only components and tokens of `@2026-p4-fe/ui`.
9. Meet WCAG 2.2 AA, keyboard navigation, visible focus and contrast.
10. In Chat, keep `authorId` when mapping `ChannelMessage` and `ChatLiveMessage` to `GenericChatMessage`.
11. Listen to the UI kit's author selection event and open the same reusable popover, without duplicating the loading logic.
12. Update `@2026-p4-fe/ui` to the version that publishes `GenericPopover` before integrating `UserMiniProfilePopover`.

The concrete places where avatar and name open the mini profile can be adopted incrementally. The component accepts only the user id and does not depend on the module that uses it.

## 10. Dependencies with other teams

- **API Gateway:** no change expected; the new endpoints live under `/api/users/**`. Verify this against the deployed configuration.
- **`tpi-notifications`:** already delivers `authorId` in history and live messages, so it needs no profile data and makes no calls to Users.
- **Chat frontend:** keeps that `authorId` while mapping to the UI kit; today it is lost when building `GenericChatMessage`.
- **`2026-PIV-TPI-UI-KIT`:** ships `GenericPopover` and the additive `GenericChat` evolution (author trigger and event), with no domain dependencies or HTTP calls inside `GenericChat`.
- **`2026-PIV-TPI-FE`:** a monolith shared by every group, so the work is a pull request into a repository other groups also change. It depends on a published version of `@2026-p4-fe/ui` with `GenericPopover`, or on the local UI kit development mechanism, and must install a compatible `@angular/cdk`. The work splits by owner:
  - Profile area (ours): `UserMiniProfilePopover`, the card component, the `/profile/public/:id` reuse and banner editing.
  - Chat area (the Chat group's): keeping `authorId` when mapping messages and listening to `authorSelected`. It is a small change, but it must be agreed with that group or done in a separate pull request they review.
- **Other domains:** need no backend change if their responses already include the `userId` behind the avatar or name shown. If a screen only gets name and avatar, the team owning that API must add the `userId` before the mini profile is enabled there.
- **Infrastructure:** only confirms that the cleanup of `pending/` also covers `pending/banner/`.

## 11. Acceptance criteria

- **CA1 — Read.** Given an authenticated user, when they select the avatar or name of another active user, then the mini profile opens with the public data available.
- **CA2 — Privacy.** Given a user without administrative permissions, when they open a mini profile, then they neither receive nor see e-mail, legajo, account status or other private data.
- **CA3 — Optional banner.** Given a user without a banner, when their mini profile is shown, then the default gradient appears and the rest keeps its layout.
- **CA4 — Banner upload.** Given a JPEG, PNG or WebP file up to 5 MB, when the user selects and confirms it, then it is uploaded straight to storage, registered as the current banner and visible on the next profile read.
- **CA5 — Validation.** Given a file whose size, extension, MIME type or real content is not valid, when confirmation is attempted, then the backend rejects it and the frontend shows an understandable message.
- **CA6 — Replace.** Given a user with a banner, when they confirm another valid one, then the new one replaces the old without leaving the profile in an invalid intermediate state.
- **CA7 — Remove.** Given a user with a banner, when they remove it, then the default gradient is shown again. Repeating the operation does not fail.
- **CA8 — Accessibility.** Given a keyboard user, when they open and close the mini profile, then they can reach its actions, close it with `Escape` and get focus back on the original element.
- **CA9 — Responsive.** Given a mobile or touch device, when the mini profile opens, then it takes a presentation suited to the viewport and all information and actions are reachable without hover or horizontal overflow.
- **CA10 — Unavailable profile.** Given an id that does not exist or belongs to a deactivated account, when the mini profile is requested, then the API answers generically and the UI does not reveal the state of that account.
- **CA11 — Open from chat.** Given a message with `authorId`, when a person selects its author's avatar or name, then the matching mini profile opens without altering the message or the chat state.
- **CA12 — Chat independence.** Given an error or unavailability of Users, when the mini profile cannot be loaded from chat, then the error is shown inside the popover and sending, receiving and history keep working.

## 12. Minimum tests

### Backend (implemented)

- `BannerServiceTest`: upload URL with valid and invalid types and sizes; foreign and malformed keys, including avatar-shaped keys; MIME, extension and magic-byte validation; confirm, promote, replace and remove; idempotent removal; optimistic-concurrency conflict.
- `BannerControllerIT`: the three endpoints over HTTP, status codes and error types, and the audit table carrying the new column.
- `MiniProfileServiceTest`: every public field mapped, including the profile details; no details row and a partially filled one.
- `MiniProfileIT`: a student reads another account's card, profile details included; the response carries only the display fields whoever asks (admin included), with the e-mail flag switched on so a leak would show; nullable fields and an empty `social_links`; the same `404` for missing, deactivated and not-yet-active accounts; service scope allowed and denied; `GET /profile/{id}` still closed to a student.
- `AvatarServiceTest`, `AvatarControllerIT`, `AvatarStorageIT`, `ProfileIT`, `ProfileScopeIT` and `OpenApiIT` keep passing unchanged, which covers the extraction of the shared storage code.

### Frontend (pending)

- `snake_case` to client-model mapping;
- card with and without banner, avatar, GitHub and description;
- loading, error, retry and unavailable profile;
- opening, positioning, closing and focus restoration of the popover;
- repositioning near the viewport edges and adaptation on small screens;
- full keyboard navigation;
- direct upload, confirmation, replacement and removal;
- local format and size validation;
- responsive behavior;
- reload of the profile when a signed URL has expired;
- `authorId` preserved from history and live messages up to `GenericChatMessage`;
- `authorSelected` emitted with the right identifier;
- opening from own and others' messages with keyboard and pointer;
- the mini profile error isolated from chat state and operations.

## 13. Open product decisions

The implementation can start with the recommended values of this spec, but product must validate:

1. whether the first delivery enables the mini profile only in Profile and Chat or also on other screens;
2. whether **Ver perfil** stays as a visible action or the popover replaces navigation to the full profile;
3. whether a future version should add an AulaQuest alias and/or custom status.

These decisions do not block the contract design nor the implementation of the banner and the reusable card.
