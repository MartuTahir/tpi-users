-- Packs a platform operator picked when inviting a platform account. They are applied, with the
-- inviter as the actor, when the invitee finishes registering, so nothing is granted before that.
CREATE TABLE staff_invitation_packs (
    invitation_id CHAR(36) NOT NULL,
    pack_id       CHAR(36) NOT NULL,
    PRIMARY KEY (invitation_id, pack_id),
    KEY idx_staff_invitation_packs_pack (pack_id),
    CONSTRAINT fk_staff_invitation_packs_invitation FOREIGN KEY (invitation_id) REFERENCES staff_invitations (id),
    CONSTRAINT fk_staff_invitation_packs_pack FOREIGN KEY (pack_id) REFERENCES permission_packs (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
