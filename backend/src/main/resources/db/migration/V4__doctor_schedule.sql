CREATE TABLE doctor_schedule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  doctor_id BIGINT NOT NULL,
  work_date DATE NOT NULL,
  start_time TIME NOT NULL,
  end_time TIME NOT NULL,
  capacity INT NOT NULL,
  booked_count INT NOT NULL DEFAULT 0,
  status VARCHAR(20) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_schedule_doctor FOREIGN KEY (doctor_id) REFERENCES doctor(id),
  CONSTRAINT uk_schedule_doctor_start UNIQUE (doctor_id, work_date, start_time),
  CONSTRAINT chk_schedule_capacity CHECK (capacity > 0),
  CONSTRAINT chk_schedule_booked_count CHECK (booked_count >= 0 AND booked_count <= capacity),
  CONSTRAINT chk_schedule_time CHECK (end_time > start_time)
);

CREATE INDEX idx_schedule_date_status ON doctor_schedule(work_date, status);
