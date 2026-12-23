-- An owner can take a verified listing off sale and put it back without another
-- review, so long as nothing that was verified has changed in the meantime.
ALTER TABLE warehouses ADD COLUMN paused_by_owner BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE warehouses ADD CONSTRAINT ck_wh_paused CHECK (NOT paused_by_owner OR status = 'INACTIVE');
