CREATE TABLE emergency_hold (
  patient_id VARCHAR(100) PRIMARY KEY,
  state VARCHAR(20) NOT NULL,
  reason VARCHAR(40) NOT NULL,
  held_at TIMESTAMP(6) NOT NULL,
  cleared_at TIMESTAMP(6) NULL,
  clearance_reason VARCHAR(40) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT chk_emergency_hold_state CHECK (state IN ('ACTIVE', 'CLEARED')),
  CONSTRAINT chk_emergency_hold_reason CHECK (reason IN ('DETERMINISTIC_RULE', 'MODEL_FLAG')),
  CONSTRAINT chk_emergency_hold_clearance CHECK (
    (state = 'ACTIVE' AND cleared_at IS NULL AND clearance_reason IS NULL)
    OR (state = 'CLEARED' AND cleared_at IS NOT NULL AND clearance_reason = 'SAFE_TRIAGE_CONFIRMED')
  )
);

CREATE INDEX idx_emergency_hold_state ON emergency_hold(state, held_at);
