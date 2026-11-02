-- DEC-56: each organization may set its own maximum of trusted devices per user.
-- NULL means the organization has no value of its own and follows PAR-27. 0 turns the feature off.
ALTER TABLE organizations
    ADD COLUMN trusted_devices_max INT NULL,
    ADD CONSTRAINT chk_organizations_trusted_devices_max
        CHECK (trusted_devices_max IS NULL OR trusted_devices_max BETWEEN 0 AND 10);
