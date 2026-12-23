-- Climate control belongs to a zone, not to a building: a cold store usually has
-- ambient halls beside its chambers, and goods are booked into one zone.
--
-- Existing zones start as not controlled. That can hide a cooled zone until its
-- owner marks it, which is the safe way to be wrong; assuming the reverse would
-- offer uncooled floor to goods that spoil.
ALTER TABLE warehouse_zones
    ADD COLUMN temperature_controlled BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN humidity_controlled    BOOLEAN NOT NULL DEFAULT FALSE;
