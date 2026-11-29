CREATE TABLE appointment (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  appointment_no VARCHAR(40) NOT NULL,
  patient_id VARCHAR(100) NOT NULL,
  schedule_id BIGINT NOT NULL,
  status VARCHAR(20) NOT NULL,
  active_booking_key VARCHAR(200),
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  cancelled_at TIMESTAMP NULL,
  version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT uk_appointment_no UNIQUE (appointment_no),
  CONSTRAINT uk_active_booking UNIQUE (active_booking_key),
  CONSTRAINT fk_appointment_schedule FOREIGN KEY (schedule_id) REFERENCES doctor_schedule(id),
  CONSTRAINT chk_appointment_status CHECK (status IN ('CONFIRMED', 'CANCELLED')),
  CONSTRAINT chk_appointment_active_key CHECK (
    (status = 'CONFIRMED' AND active_booking_key IS NOT NULL AND cancelled_at IS NULL)
    OR (status = 'CANCELLED' AND active_booking_key IS NULL AND cancelled_at IS NOT NULL)
  )
);

CREATE INDEX idx_appointment_patient ON appointment(patient_id, created_at);

CREATE TABLE idempotency_record (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id VARCHAR(100) NOT NULL,
  idempotency_key VARCHAR(100) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  status VARCHAR(20) NOT NULL,
  appointment_id BIGINT NULL,
  response_json JSON NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_idempotency_user_key UNIQUE (user_id, idempotency_key),
  CONSTRAINT fk_idempotency_appointment FOREIGN KEY (appointment_id) REFERENCES appointment(id),
  CONSTRAINT chk_idempotency_status CHECK (status IN ('PROCESSING', 'COMPLETED'))
);

CREATE TABLE audit_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  trace_id VARCHAR(100) NOT NULL,
  actor_id VARCHAR(100) NOT NULL,
  action VARCHAR(100) NOT NULL,
  target_type VARCHAR(50) NOT NULL,
  target_id VARCHAR(100) NOT NULL,
  result VARCHAR(20) NOT NULL,
  detail_json JSON NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_created_at ON audit_log(created_at);
