-- Fresh V1 installations have no approved legacy knowledge rows.
-- Existing local databases with approved V2 rows must archive those rows and
-- re-upload/re-approve them with department metadata before department-filtered RAG.
ALTER TABLE knowledge_document
  ADD COLUMN department_id BIGINT NULL,
  ADD CONSTRAINT fk_knowledge_department
    FOREIGN KEY (department_id) REFERENCES department(id);

CREATE INDEX idx_knowledge_department ON knowledge_document(department_id);
