-- Why an account is suspended (its owner reads this at sign-in), and since when.
ALTER TABLE users ADD COLUMN status_note VARCHAR(900);
ALTER TABLE users ADD COLUMN status_changed_at TIMESTAMPTZ;

-- Taken down only because the owner's account was suspended, so it can go back
-- to the review queue when the account is reactivated.
ALTER TABLE warehouses ADD COLUMN suspended_with_owner BOOLEAN NOT NULL DEFAULT FALSE;
