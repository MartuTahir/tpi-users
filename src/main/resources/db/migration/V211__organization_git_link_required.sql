ALTER TABLE organizations
    ADD COLUMN git_link_required BOOLEAN NOT NULL DEFAULT TRUE;

UPDATE organizations organization
JOIN platform_settings setting
  ON setting.id = '00000000-0000-0000-0000-000000000001'
SET organization.git_link_required = setting.git_link_required;
