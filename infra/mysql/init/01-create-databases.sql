-- The official MySQL image creates MYSQL_USER and grants MYSQL_DATABASE from
-- the Compose environment before running this idempotent initialization script.
CREATE DATABASE IF NOT EXISTS healbo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
