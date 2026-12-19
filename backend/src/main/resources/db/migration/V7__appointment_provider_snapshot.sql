ALTER TABLE appointment
  ADD COLUMN doctor_name VARCHAR(100),
  ADD COLUMN doctor_title VARCHAR(100),
  ADD COLUMN department_name VARCHAR(100);

UPDATE appointment a
JOIN doctor_schedule s ON s.id = a.schedule_id
JOIN doctor d ON d.id = s.doctor_id
JOIN department dep ON dep.id = d.department_id
SET a.doctor_name = d.name, a.doctor_title = d.title, a.department_name = dep.name;
