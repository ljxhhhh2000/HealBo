ALTER TABLE handoff_ticket
  ADD COLUMN resolved_by VARCHAR(100) NULL,
  ADD COLUMN resolution VARCHAR(40) NULL;
