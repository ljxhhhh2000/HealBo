CREATE TABLE knowledge_document (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  title VARCHAR(200) NOT NULL,
  source_name VARCHAR(255) NOT NULL,
  content LONGTEXT NOT NULL,
  version INT NOT NULL,
  status VARCHAR(20) NOT NULL,
  uploaded_by VARCHAR(100) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  approved_at TIMESTAMP NULL,
  CONSTRAINT uk_knowledge_source_version UNIQUE (source_name, version)
);

CREATE TABLE knowledge_chunk (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  document_id BIGINT NOT NULL,
  chunk_index INT NOT NULL,
  content TEXT NOT NULL,
  milvus_id VARCHAR(100),
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_chunk_document FOREIGN KEY (document_id) REFERENCES knowledge_document(id),
  CONSTRAINT uk_chunk_document_index UNIQUE (document_id, chunk_index)
);

CREATE INDEX idx_knowledge_status ON knowledge_document(status);

CREATE TABLE handoff_ticket (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  patient_id VARCHAR(100) NOT NULL,
  conversation_id VARCHAR(100),
  reason VARCHAR(100) NOT NULL,
  status VARCHAR(20) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  resolved_at TIMESTAMP NULL
);

CREATE INDEX idx_handoff_status ON handoff_ticket(status, created_at);
