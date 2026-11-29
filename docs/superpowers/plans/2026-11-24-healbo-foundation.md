# Healbo Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a locally runnable Healbo foundation with Docker Compose, Spring Boot, Vue 3, MySQL, MongoDB, Milvus, test-account authentication, and department/doctor administration.

**Architecture:** A single Spring Boot modular-monolith container serves same-origin REST APIs. Vue 3 is built and served by Nginx, which proxies `/api` to Spring Boot. MySQL stores relational hospital data, MongoDB stores users, and Milvus is started but remains unused until the AI plan.

**Tech Stack:** Java 21, Spring Boot 3.5.0, Spring Security, Spring Data JPA, Spring Data MongoDB, Flyway, MySQL Connector/J, Actuator, Vue 3.5.13, TypeScript 5.7.2, Vite 6.0.7, Pinia 2.3.0, Vue Router 4.5.0, Element Plus 2.8.8, Docker Compose.

**Spec:** `docs/superpowers/specs/2026-11-24-healbo-design.md`

## Global Constraints

- V1 is desktop-only; do not add mobile layouts.
- The backend is one Spring Boot modular-monolith deployable.
- Use MySQL for relational hospital data and MongoDB for users; do not introduce PostgreSQL.
- Use test accounts only; no self-registration, SMS login, or real-name verification.
- Do not connect to an external HIS.
- Do not use real patient data.
- `.superpowers/` must not be committed.
- Git initialization and commits require explicit user approval before execution.
- Every task ends with tests and a commit only after Task 0 is approved and completed.

## Plan Boundaries

This plan produces the shared foundation used by the AI and booking plans:

- `backend/` Maven project and domain packages.
- `frontend/` Vue project and desktop shell.
- `infra/` Docker and database initialization.
- `docs/superpowers/plans/` implementation plans.

The AI plan adds knowledge, LangChain4j, Milvus usage, conversations, triage, and the patient workspace. The booking plan adds schedules, appointment transactions, idempotency, cancellation, and appointment UI.

## File Structure

```text
healbo/
├─ backend/
│  ├─ pom.xml
│  ├─ Dockerfile
│  └─ src/
│     ├─ main/java/com/healbo/
│     │  ├─ HealboApplication.java
│     │  ├─ common/
│     │  │  ├─ ApiError.java
│     │  │  └─ GlobalExceptionHandler.java
│     │  ├─ config/
│     │  │  └─ SecurityConfig.java
│     │  ├─ identity/
│     │  │  ├─ UserDocument.java
│     │  │  ├─ UserRepository.java
│     │  │  ├─ PatientProfileDocument.java
│     │  │  ├─ PatientProfileRepository.java
│     │  │  ├─ CustomUserDetailsService.java
│     │  │  ├─ CurrentUser.java
│     │  │  ├─ AdminUserController.java
│     │  │  └─ AuthController.java
│     │  ├─ hospital/
│     │  │  ├─ Department.java
│     │  │  ├─ DepartmentRepository.java
│     │  │  ├─ Doctor.java
│     │  │  ├─ DoctorRepository.java
│     │  │  ├─ DepartmentController.java
│     │  │  ├─ DoctorController.java
│     │  │  └─ AdminHospitalController.java
│     │  └─ bootstrap/
│     │     └─ DevDataSeeder.java
│     ├─ main/resources/
│     │  ├─ application.yml
│     │  ├─ application-docker.yml
│     │  └─ db/migration/V1__core_hospital.sql
│     └─ test/java/com/healbo/
│        ├─ architecture/
│        │  └─ ModuleDependencyTest.java
│        ├─ identity/
│        │  ├─ AuthControllerTest.java
│        │  └─ UserRepositoryTest.java
│        └─ hospital/
│           ├─ DepartmentControllerTest.java
│           └─ DoctorControllerTest.java
├─ frontend/
│  ├─ package.json
│  ├─ vite.config.ts
│  ├─ tsconfig.json
│  ├─ index.html
│  ├─ Dockerfile
│  ├─ nginx.conf
│  └─ src/
│     ├─ main.ts
│     ├─ App.vue
│     ├─ router/index.ts
│     ├─ api/http.ts
│     ├─ stores/auth.ts
│     ├─ layouts/DesktopShell.vue
│     ├─ views/LoginView.vue
│     ├─ views/DashboardView.vue
│     ├─ views/admin/DepartmentsView.vue
│     ├─ views/admin/DoctorsView.vue
│     └─ views/admin/UsersView.vue
├─ infra/
│  ├─ docker-compose.yml
│  └─ mysql/init/01-create-databases.sql
├─ .gitignore
└─ .dockerignore
```

---

### Task 0: Approve and initialize version control

**Files:**
- Create: `.gitignore`
- Create: `.dockerignore`

**Interfaces:**
- Consumes: explicit user approval to initialize Git.
- Produces: a repository in which later commit steps can run.

- [ ] **Step 1: Ask for explicit approval**

Tell the user that the workspace is not a Git repository and ask whether to run `git init`. Do not initialize Git without a direct yes.

- [ ] **Step 2: Create `.gitignore` after approval**

```gitignore
.superpowers/
.idea/
*.iml
.vscode/
target/
node_modules/
dist/
.env
*.log
```

- [ ] **Step 3: Create `.dockerignore`**

```dockerignore
.git
.superpowers
.idea
.vscode
**/target
**/node_modules
**/dist
*.log
.env
```

- [ ] **Step 4: Initialize and verify**

```bash
git init
git status --short
```

Expected: Git reports an empty repository and ignores `.superpowers/`.

- [ ] **Step 5: Commit repository conventions**

```bash
git add .gitignore .dockerignore
git commit -m "chore: initialize Healbo repository conventions"
```

---

### Task 1: Create the Spring Boot backend skeleton

**Files:**
- Create: `backend/pom.xml`
- Create: `backend/src/main/java/com/healbo/HealboApplication.java`
- Create: `backend/src/main/java/com/healbo/common/ApiError.java`
- Create: `backend/src/main/java/com/healbo/common/GlobalExceptionHandler.java`
- Create: `backend/src/main/resources/application.yml`
- Test: `backend/src/test/java/com/healbo/common/GlobalExceptionHandlerTest.java`

**Interfaces:**
- Consumes: Java 21 and Maven.
- Produces: `HealboApplication`, `ApiError`, and a consistent JSON error contract.

- [ ] **Step 1: Create `pom.xml`**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.0</version>
    <relativePath/>
  </parent>
  <groupId>com.healbo</groupId>
  <artifactId>healbo-backend</artifactId>
  <version>0.1.0</version>
  <properties>
    <java.version>21</java.version>
    <springdoc.version>2.7.0</springdoc.version>
    <archunit.version>1.3.0</archunit.version>
  </properties>
  <dependencies>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-security</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-data-jpa</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-data-mongodb</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-actuator</artifactId></dependency>
    <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-core</artifactId></dependency>
    <dependency><groupId>org.flywaydb</groupId><artifactId>flyway-mysql</artifactId></dependency>
    <dependency><groupId>com.mysql</groupId><artifactId>mysql-connector-j</artifactId><scope>runtime</scope></dependency>
    <dependency><groupId>org.springdoc</groupId><artifactId>springdoc-openapi-starter-webmvc-ui</artifactId><version>${springdoc.version}</version></dependency>
    <dependency><groupId>com.tngtech.archunit</groupId><artifactId>archunit-junit5</artifactId><version>${archunit.version}</version><scope>test</scope></dependency>
    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.springframework.security</groupId><artifactId>spring-security-test</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.testcontainers</groupId><artifactId>junit-jupiter</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.testcontainers</groupId><artifactId>mysql</artifactId><scope>test</scope></dependency>
    <dependency><groupId>org.testcontainers</groupId><artifactId>mongodb</artifactId><scope>test</scope></dependency>
  </dependencies>
  <build>
    <plugins>
      <plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin>
    </plugins>
  </build>
</project>
```

- [ ] **Step 2: Create the application class**

```java
package com.healbo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class HealboApplication {
    public static void main(String[] args) {
        SpringApplication.run(HealboApplication.class, args);
    }
}
```

- [ ] **Step 3: Create the error contract**

```java
package com.healbo.common;

import java.time.Instant;

public record ApiError(
        String code,
        String message,
        String traceId,
        Instant timestamp
) {
}
```

- [ ] **Step 4: Write the failing error-handler test**

```java
package com.healbo.common;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void returnsStableNotFoundContract() {
        ResponseEntity<ApiError> response = handler.handleNotFound(new NoSuchElementException("missing"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("NOT_FOUND");
        assertThat(response.getBody().message()).isEqualTo("missing");
        assertThat(response.getBody().traceId()).isNotBlank();
    }
}
```

- [ ] **Step 5: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=GlobalExceptionHandlerTest
```

Expected: compilation fails because `GlobalExceptionHandler` does not exist.

- [ ] **Step 6: Implement the handler**

```java
package com.healbo.common;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ApiError> handleNotFound(
            NoSuchElementException exception,
            HttpServletRequest request
    ) {
        String traceId = request.getHeader("X-Trace-Id");
        if (traceId == null || traceId.isBlank()) {
            traceId = java.util.UUID.randomUUID().toString();
        }
        ApiError body = new ApiError(
                "NOT_FOUND",
                exception.getMessage(),
                traceId,
                Instant.now()
        );
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }
}
```

- [ ] **Step 7: Add base configuration**

```yaml
spring:
  application:
    name: healbo
  datasource:
    url: jdbc:mysql://localhost:3306/healbo?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC
    username: healbo
    password: healbo_local_only
  jpa:
    hibernate:
      ddl-auto: validate
    open-in-view: false
  flyway:
    enabled: true
  data:
    mongodb:
      uri: mongodb://localhost:27017/healbo
server:
  port: 8080
management:
  endpoints:
    web:
      exposure:
        include: health,info
```

- [ ] **Step 8: Run tests and health smoke test**

```bash
cd backend && ./mvnw test
./mvnw spring-boot:run
curl http://localhost:8080/actuator/health
```

Expected: tests pass and health returns `{"status":"UP"}` after infrastructure is available.

- [ ] **Step 9: Commit**

```bash
git add backend
git commit -m "feat: add Spring Boot backend skeleton"
```

---

### Task 2: Create the Vue desktop shell

**Files:**
- Create: `frontend/package.json`
- Create: `frontend/vite.config.ts`
- Create: `frontend/tsconfig.json`
- Create: `frontend/index.html`
- Create: `frontend/src/main.ts`
- Create: `frontend/src/App.vue`
- Create: `frontend/src/router/index.ts`
- Create: `frontend/src/api/http.ts`
- Create: `frontend/src/stores/auth.ts`
- Create: `frontend/src/layouts/DesktopShell.vue`
- Create: `frontend/src/views/LoginView.vue`
- Create: `frontend/src/views/DashboardView.vue`
- Test: `frontend/src/stores/auth.test.ts`

**Interfaces:**
- Consumes: same-origin `/api` proxy.
- Produces: routes `/login`, `/`, `/admin/departments`, `/admin/doctors`, and an authenticated desktop shell.

- [ ] **Step 1: Create `package.json`**

```json
{
  "name": "healbo-frontend",
  "private": true,
  "version": "0.1.0",
  "type": "module",
  "scripts": {
    "dev": "vite",
    "build": "vue-tsc -b && vite build",
    "test": "vitest run",
    "test:e2e": "playwright test"
  },
  "dependencies": {
    "element-plus": "2.8.8",
    "pinia": "2.3.0",
    "vue": "3.5.13",
    "vue-router": "4.5.0"
  },
  "devDependencies": {
    "@playwright/test": "1.49.1",
    "@vitejs/plugin-vue": "5.2.1",
    "typescript": "5.7.2",
    "vite": "6.0.7",
    "vitest": "2.1.8",
    "vue-tsc": "2.2.0"
  }
}
```

- [ ] **Step 2: Create Vite proxy and TypeScript configuration**

```ts
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      '/api': 'http://localhost:8080'
    }
  }
})
```

```json
{
  "compilerOptions": {
    "target": "ES2022",
    "module": "ESNext",
    "moduleResolution": "Bundler",
    "strict": true,
    "jsx": "preserve",
    "lib": ["ES2022", "DOM", "DOM.Iterable"],
    "types": ["vite/client"],
    "skipLibCheck": true
  },
  "include": ["src/**/*.ts", "src/**/*.vue"]
}
```

- [ ] **Step 3: Write the failing auth-store test**

```ts
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'
import { useAuthStore } from './auth'

describe('auth store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.restoreAllMocks()
  })

  it('marks unauthenticated by default', () => {
    const auth = useAuthStore()
    expect(auth.authenticated).toBe(false)
  })

  it('stores the current user after login', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify({ id: 'u1', username: 'patient01', roles: ['PATIENT'] }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      })
    )
    const auth = useAuthStore()
    await auth.login('patient01', 'Patient@123')
    expect(auth.authenticated).toBe(true)
    expect(auth.user?.username).toBe('patient01')
  })
})
```

- [ ] **Step 4: Run the test and verify failure**

```bash
cd frontend && npm test -- --run src/stores/auth.test.ts
```

Expected: the store module is missing.

- [ ] **Step 5: Implement the HTTP client and auth store**

```ts
export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const xsrf = document.cookie
    .split('; ')
    .find((item) => item.startsWith('XSRF-TOKEN='))
    ?.split('=')[1]

  const response = await fetch(`/api${path}`, {
    credentials: 'same-origin',
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(xsrf ? { 'X-XSRF-TOKEN': decodeURIComponent(xsrf) } : {}),
      ...init?.headers
    }
  })

  if (!response.ok) {
    throw new Error(`Request failed: ${response.status}`)
  }
  return response.json() as Promise<T>
}
```

```ts
import { defineStore } from 'pinia'
import { api } from '../api/http'

type Role = 'PATIENT' | 'ADMIN'
export interface CurrentUser {
  id: string
  username: string
  roles: Role[]
}

export const useAuthStore = defineStore('auth', {
  state: () => ({
    user: null as CurrentUser | null,
    authenticated: false
  }),
  actions: {
    async login(username: string, password: string) {
      await api('/auth/login', {
        method: 'POST',
        body: JSON.stringify({ username, password })
      })
      this.user = await api<CurrentUser>('/me')
      this.authenticated = true
    },
    async logout() {
      await api('/auth/logout', { method: 'POST' })
      this.user = null
      this.authenticated = false
    }
  }
})
```

- [ ] **Step 6: Create router, shell, login, and dashboard**

Use Vue Router with `createWebHistory`, Element Plus components, and a `beforeEach` guard that calls `GET /api/me` when `authenticated` is false. The shell must use the approved desktop layout: top navigation, left conversation/navigation area, main content, and right panel area reserved for later AI/booking work.

- [ ] **Step 7: Run unit tests and production build**

```bash
cd frontend && npm test
npm run build
```

Expected: tests pass and `dist/` is produced.

- [ ] **Step 8: Commit**

```bash
git add frontend
git commit -m "feat: add Vue desktop shell and auth store"
```

---

### Task 3: Add Docker Compose infrastructure

**Files:**
- Create: `infra/docker-compose.yml`
- Create: `infra/mysql/init/01-create-databases.sql`
- Create: `backend/Dockerfile`
- Create: `backend/src/main/resources/application-docker.yml`
- Create: `frontend/Dockerfile`
- Create: `frontend/nginx.conf`
- Test: `infra/smoke-test.sh`

**Interfaces:**
- Consumes: backend and frontend build outputs.
- Produces: `healbo-web`, `healbo-api`, `healbo-mysql`, `healbo-mongo`, `healbo-milvus`, `healbo-etcd`, and `healbo-minio`.

- [ ] **Step 1: Create MySQL initialization**

```sql
CREATE DATABASE IF NOT EXISTS healbo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'healbo'@'%' IDENTIFIED BY 'healbo_local_only';
GRANT ALL PRIVILEGES ON healbo.* TO 'healbo'@'%';
FLUSH PRIVILEGES;
```

- [ ] **Step 2: Create Docker profiles**

Backend Dockerfile:

```dockerfile
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY backend/pom.xml .
RUN mvn -B dependency:go-offline
COPY backend/src ./src
RUN mvn -B package -DskipTests

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /workspace/target/healbo-backend-0.1.0.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
```

Frontend Dockerfile:

```dockerfile
FROM node:22-alpine AS build
WORKDIR /workspace
COPY frontend/package*.json ./
RUN npm ci
COPY frontend ./
RUN npm run build

FROM nginx:1.27-alpine
COPY frontend/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /workspace/dist /usr/share/nginx/html
EXPOSE 80
```

Nginx configuration:

```nginx
server {
  listen 80;
  server_name _;
  root /usr/share/nginx/html;
  index index.html;

  location /api/ {
    proxy_pass http://healbo-api:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
  }

  location / {
    try_files $uri $uri/ /index.html;
  }
}
```

- [ ] **Step 3: Create Compose file**

```yaml
name: healbo

services:
  healbo-mysql:
    image: mysql:8.4
    environment:
      MYSQL_ROOT_PASSWORD: root_local_only
      MYSQL_DATABASE: healbo
      MYSQL_USER: healbo
      MYSQL_PASSWORD: healbo_local_only
    volumes:
      - ./infra/mysql/init:/docker-entrypoint-initdb.d
      - healbo-mysql-data:/var/lib/mysql
    healthcheck:
      test: ["CMD", "mysqladmin", "ping", "-h", "localhost", "-proot_local_only"]
      interval: 10s
      timeout: 5s
      retries: 20

  healbo-mongo:
    image: mongo:7.0
    volumes:
      - healbo-mongo-data:/data/db
    healthcheck:
      test: ["CMD", "mongosh", "--eval", "db.adminCommand('ping')"]
      interval: 10s
      timeout: 5s
      retries: 20

  healbo-etcd:
    image: quay.io/coreos/etcd:v3.5.5
    environment:
      ETCD_AUTO_COMPACTION_MODE: revision
      ETCD_AUTO_COMPACTION_RETENTION: "1000"
      ETCD_QUOTA_BACKEND_BYTES: "4294967296"
      ETCD_SNAPSHOT_COUNT: "50000"
    command: etcd -advertise-client-urls=http://etcd:2379 -listen-client-urls http://0.0.0.0:2379 --data-dir /etcd
    volumes:
      - healbo-etcd-data:/etcd

  healbo-minio:
    image: minio/minio:RELEASE.2023-03-20T20-16-18Z
    environment:
      MINIO_ACCESS_KEY: minioadmin
      MINIO_SECRET_KEY: minioadmin
    command: minio server /minio_data --console-address ":9001"
    volumes:
      - healbo-minio-data:/minio_data

  healbo-milvus:
    image: milvusdb/milvus:v2.5.0
    command: ["milvus", "run", "standalone"]
    environment:
      ETCD_ENDPOINTS: healbo-etcd:2379
      MINIO_ADDRESS: healbo-minio:9000
    depends_on:
      - healbo-etcd
      - healbo-minio
    ports:
      - "19530:19530"
      - "9091:9091"
    volumes:
      - healbo-milvus-data:/var/lib/milvus
    healthcheck:
      test: ["CMD-SHELL", "bash -c 'echo > /dev/tcp/127.0.0.1/9091'"]
      interval: 15s
      timeout: 5s
      retries: 30

  healbo-api:
    build:
      context: .
      dockerfile: backend/Dockerfile
    environment:
      SPRING_PROFILES_ACTIVE: docker
      MYSQL_HOST: healbo-mysql
      MONGO_URI: mongodb://healbo-mongo:27017/healbo
      MILVUS_HOST: healbo-milvus
    depends_on:
      healbo-mysql:
        condition: service_healthy
      healbo-mongo:
        condition: service_healthy
      healbo-milvus:
        condition: service_healthy
    ports:
      - "8080:8080"

  healbo-web:
    build:
      context: .
      dockerfile: frontend/Dockerfile
    depends_on:
      - healbo-api
    ports:
      - "5173:80"

volumes:
  healbo-mysql-data:
  healbo-mongo-data:
  healbo-etcd-data:
  healbo-minio-data:
  healbo-milvus-data:
```

- [ ] **Step 4: Add Docker profile configuration**

```yaml
spring:
  datasource:
    url: jdbc:mysql://${MYSQL_HOST}:3306/healbo?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC
  data:
    mongodb:
      uri: ${MONGO_URI}
healbo:
  milvus:
    host: ${MILVUS_HOST}
    port: 19530
```

- [ ] **Step 5: Write and run the smoke script**

```bash
#!/usr/bin/env bash
set -euo pipefail

curl --fail http://localhost:8080/actuator/health
curl --fail http://localhost:5173/
curl --fail http://localhost:5173/api/actuator/health
```

Run:

```bash
docker compose -f infra/docker-compose.yml up -d --build
bash infra/smoke-test.sh
```

Expected: all three HTTP checks pass.

- [ ] **Step 6: Commit**

```bash
git add infra backend/Dockerfile backend/src/main/resources/application-docker.yml frontend/Dockerfile frontend/nginx.conf
git commit -m "feat: add one-command Docker Compose stack"
```

---

### Task 4: Create MySQL hospital schema and repositories

**Files:**
- Create: `backend/src/main/resources/db/migration/V1__core_hospital.sql`
- Create: `backend/src/main/java/com/healbo/hospital/Department.java`
- Create: `backend/src/main/java/com/healbo/hospital/DepartmentRepository.java`
- Create: `backend/src/main/java/com/healbo/hospital/Doctor.java`
- Create: `backend/src/main/java/com/healbo/hospital/DoctorRepository.java`
- Test: `backend/src/test/java/com/healbo/hospital/HospitalSchemaTest.java`

**Interfaces:**
- Consumes: Flyway and MySQL.
- Produces: `DepartmentRepository.findAllActiveOrderByName()` and `DoctorRepository.findByDepartmentIdAndActiveTrue(Long departmentId)`.

- [ ] **Step 1: Write the failing schema test**

```java
package com.healbo.hospital;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest
@Testcontainers
class HospitalSchemaTest {
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired
    EntityManager entityManager;

    @Test
    void schemaContainsDepartmentAndDoctorTables() {
        Number count = (Number) entityManager.createNativeQuery(
            "SELECT COUNT(*) FROM information_schema.tables " +
            "WHERE table_schema = DATABASE() AND table_name IN ('department', 'doctor')"
        ).getSingleResult();
        assertThat(count.intValue()).isEqualTo(2);
    }
}
```

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=HospitalSchemaTest
```

Expected: tables are missing.

- [ ] **Step 3: Add Flyway migration**

```sql
CREATE TABLE department (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  description VARCHAR(500),
  active BOOLEAN NOT NULL DEFAULT TRUE,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_department_name UNIQUE (name)
);

CREATE TABLE doctor (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  department_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  title VARCHAR(100),
  specialty VARCHAR(255),
  active BOOLEAN NOT NULL DEFAULT TRUE,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_doctor_department FOREIGN KEY (department_id) REFERENCES department(id),
  CONSTRAINT uk_doctor_department_name UNIQUE (department_id, name)
);

CREATE INDEX idx_doctor_department ON doctor(department_id);
```

- [ ] **Step 4: Add JPA entities and repositories**

```java
package com.healbo.hospital;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "department")
public class Department {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String name;
    private String description;
    private boolean active;
    private Instant createdAt;
    private Instant updatedAt;

    protected Department() {}

    public Department(String name, String description) {
        this.name = name;
        this.description = description;
        this.active = true;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public boolean isActive() { return active; }
}
```

```java
package com.healbo.hospital;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DepartmentRepository extends JpaRepository<Department, Long> {
    List<Department> findAllByActiveTrueOrderByNameAsc();
}
```

Create `Doctor` with fields `id`, `departmentId`, `name`, `title`, `specialty`, `active`, `createdAt`, and `updatedAt`, mapped to the `doctor` table. Create `DoctorRepository` with `findByDepartmentIdAndActiveTrue(Long departmentId)`.

- [ ] **Step 5: Run the schema test**

```bash
./mvnw test -Dtest=HospitalSchemaTest
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/resources/db/migration/V1__core_hospital.sql backend/src/main/java/com/healbo/hospital
git commit -m "feat: add hospital schema and repositories"
```

---

### Task 5: Add MongoDB users and development seed data

**Files:**
- Create: `backend/src/main/java/com/healbo/identity/UserDocument.java`
- Create: `backend/src/main/java/com/healbo/identity/UserRepository.java`
- Create: `backend/src/main/java/com/healbo/identity/PatientProfileDocument.java`
- Create: `backend/src/main/java/com/healbo/identity/PatientProfileRepository.java`
- Create: `backend/src/main/java/com/healbo/bootstrap/DevDataSeeder.java`
- Test: `backend/src/test/java/com/healbo/identity/UserRepositoryTest.java`

**Interfaces:**
- Consumes: MongoDB and BCrypt.
- Produces: `UserRepository.findByUsername(String)`, `existsByUsername(String)`, and seeded users `patient01` / `admin01`.

- [ ] **Step 1: Write the failing repository test**

```java
package com.healbo.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.mongo.DataMongoTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataMongoTest
@Testcontainers
class UserRepositoryTest {
    @Container
    static MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void mongo(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () ->
            "mongodb://" + mongo.getHost() + ":" + mongo.getMappedPort() + "/test"
        );
    }

    @Autowired
    UserRepository repository;

    @Test
    void findsUserByUsername() {
        repository.save(new UserDocument("patient01", "hash", java.util.Set.of("PATIENT")));
        assertThat(repository.findByUsername("patient01")).isPresent();
    }
}
```

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=UserRepositoryTest
```

Expected: `UserDocument` and `UserRepository` are missing.

- [ ] **Step 3: Implement the user document and repository**

```java
package com.healbo.identity;

import java.util.Set;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("users")
public class UserDocument {
    @Id
    private String id;
    @Indexed(unique = true)
    private String username;
    private String passwordHash;
    private Set<String> roles;
    private boolean enabled;

    protected UserDocument() {}

    public UserDocument(String username, String passwordHash, Set<String> roles) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.roles = roles;
        this.enabled = true;
    }

    public String getId() { return id; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public Set<String> getRoles() { return roles; }
    public boolean isEnabled() { return enabled; }
    public void disable() { this.enabled = false; }
}
```

```java
package com.healbo.identity;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface UserRepository extends MongoRepository<UserDocument, String> {
    Optional<UserDocument> findByUsername(String username);
    boolean existsByUsername(String username);
}
```

```java
@Document("patient_profiles")
public class PatientProfileDocument {
    @Id
    private String id;
    @Indexed(unique = true)
    private String userId;
    private String displayName;
    private String phoneMasked;
    private String birthDate;

    protected PatientProfileDocument() {}

    public PatientProfileDocument(String userId, String displayName) {
        this.userId = userId;
        this.displayName = displayName;
    }

    public String getUserId() { return userId; }
    public String getDisplayName() { return displayName; }
    public String getPhoneMasked() { return phoneMasked; }
    public String getBirthDate() { return birthDate; }
}
```

```java
public interface PatientProfileRepository extends MongoRepository<PatientProfileDocument, String> {
    Optional<PatientProfileDocument> findByUserId(String userId);
}
```

- [ ] **Step 4: Add seed data**

Create `DevDataSeeder` with `@Profile("!test")` and `@Bean CommandLineRunner`. It must:

- Insert `patient01` with BCrypt hash of `Patient@123` and role `PATIENT` when absent.
- Insert `admin01` with BCrypt hash of `Admin@123` and role `ADMIN` when absent.
- Insert one `patient_profiles` document for `patient01` with `userId`, display name `测试患者`, and no real phone or ID.
- Insert active departments `内科`, `外科`, `儿科`, `风湿免疫科` when absent.
- Insert one active doctor for each department when absent.
- Never overwrite existing records.

- [ ] **Step 5: Run repository tests**

```bash
./mvnw test -Dtest=UserRepositoryTest
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/healbo/identity backend/src/main/java/com/healbo/bootstrap
git commit -m "feat: add Mongo users and development seed data"
```

---

### Task 6: Implement session authentication and CSRF

**Files:**
- Create: `backend/src/main/java/com/healbo/config/SecurityConfig.java`
- Create: `backend/src/main/java/com/healbo/identity/AuthController.java`
- Create: `backend/src/main/java/com/healbo/identity/CurrentUser.java`
- Create: `backend/src/main/java/com/healbo/identity/CustomUserDetailsService.java`
- Test: `backend/src/test/java/com/healbo/identity/AuthControllerTest.java`

**Interfaces:**
- Consumes: `UserRepository`, BCrypt, Spring Security.
- Produces: `POST /api/auth/login`, `POST /api/auth/logout`, `GET /api/auth/csrf`, `GET /api/me`, and `CurrentUser` principal.

- [ ] **Step 1: Write failing authentication tests**

```java
package com.healbo.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
class AuthControllerTest {
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");
    @Container
    static MongoDBContainer mongo = new MongoDBContainer<>("mongo:7.0");

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.data.mongodb.uri", () ->
            "mongodb://" + mongo.getHost() + ":" + mongo.getMappedPort() + "/test"
        );
    }
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;

    @Test
    void anonymousMeIsUnauthorized() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void patientCanLoginAndReadMe() throws Exception {
        users.save(new UserDocument("patient01", new BCryptPasswordEncoder().encode("Patient@123"), java.util.Set.of("PATIENT")));
        mvc.perform(post("/api/auth/login").with(csrf())
                .contentType("application/json")
                .content("{\"username\":\"patient01\",\"password\":\"Patient@123\"}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/me")).andExpect(status().isOk())
            .andExpect(jsonPath("$.username").value("patient01"))
            .andExpect(jsonPath("$.roles[0]").value("PATIENT"));
    }

    @Test
    void wrongPasswordIsUnauthorized() throws Exception {
        users.save(new UserDocument("patient01", new BCryptPasswordEncoder().encode("Patient@123"), java.util.Set.of("PATIENT")));
        mvc.perform(post("/api/auth/login").with(csrf())
                .contentType("application/json")
                .content("{\"username\":\"patient01\",\"password\":\"wrong\"}"))
            .andExpect(status().isUnauthorized());
        assertThat(users.findByUsername("patient01")).isPresent();
    }
}
```

- [ ] **Step 2: Run tests and verify failure**

```bash
cd backend && ./mvnw test -Dtest=AuthControllerTest
```

Expected: endpoints are missing or return 403/404.

- [ ] **Step 3: Implement user details and controller**

`CustomUserDetailsService` loads `UserDocument` and returns the following principal, mapping roles to `ROLE_PATIENT` or `ROLE_ADMIN`:

```java
public final class CurrentUser implements UserDetails {
    private final String id;
    private final String username;
    private final String password;
    private final Set<String> roles;

    public CurrentUser(String id, String username, String password, Set<String> roles) {
        this.id = id;
        this.username = username;
        this.password = password;
        this.roles = Set.copyOf(roles);
    }

    public String id() { return id; }
    public Set<String> roles() { return roles; }
    public String getUsername() { return username; }
    public String getPassword() { return password; }
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
    }
    public boolean isAccountNonExpired() { return true; }
    public boolean isAccountNonLocked() { return true; }
    public boolean isCredentialsNonExpired() { return true; }
    public boolean isEnabled() { return true; }
}
```

`AuthController` exposes:

```java
public record LoginRequest(String username, String password) {}
public record CurrentUserView(String id, String username, Set<String> roles) {}
```

- `POST /api/auth/login`: authenticate with `AuthenticationManager`, create `UsernamePasswordAuthenticationToken`, save `SecurityContext` into `HttpSession`, return 200.
- `POST /api/auth/logout`: invalidate the session and clear the security context, return 204.
- `GET /api/auth/csrf`: return the current CSRF token and ensure `CookieCsrfTokenRepository` writes `XSRF-TOKEN`.
- `GET /api/me`: return the authenticated `CurrentUserView`.

- [ ] **Step 4: Configure security**

```java
@Configuration
@EnableWebSecurity
public class SecurityConfig {
    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/auth/login", "/api/auth/csrf", "/actuator/health").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
```

The JSON login endpoint and session cookie are the only browser authentication mechanisms.

- [ ] **Step 5: Run authentication tests**

```bash
./mvnw test -Dtest=AuthControllerTest
```

Expected: PASS.

- [ ] **Step 6: Connect the Vue login page**

Login submits JSON to `/api/auth/login`, then calls `/api/me`. Logout calls `/api/auth/logout` and redirects to `/login`. The router guard denies patient access to `/admin/**`.

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/healbo/config backend/src/main/java/com/healbo/identity frontend/src
git commit -m "feat: add session authentication and CSRF"
```

---

### Task 7: Add department and doctor administration

**Files:**
- Create: `backend/src/main/java/com/healbo/hospital/DepartmentController.java`
- Create: `backend/src/main/java/com/healbo/hospital/DoctorController.java`
- Create: `backend/src/main/java/com/healbo/hospital/AdminHospitalController.java`
- Create: `frontend/src/views/admin/DepartmentsView.vue`
- Create: `frontend/src/views/admin/DoctorsView.vue`
- Test: `backend/src/test/java/com/healbo/hospital/DepartmentControllerTest.java`
- Test: `backend/src/test/java/com/healbo/hospital/DoctorControllerTest.java`

**Interfaces:**
- Consumes: `DepartmentRepository`, `DoctorRepository`, `ROLE_ADMIN`.
- Produces: department/doctor list and create APIs used by AI triage and booking.

- [ ] **Step 1: Write failing controller tests**

Test that:

- `GET /api/departments` requires authentication and returns active departments.
- `POST /api/admin/departments` with `ROLE_ADMIN` creates a department.
- `POST /api/admin/departments` with `ROLE_PATIENT` returns 403.
- `POST /api/admin/doctors` rejects a missing department with 404.
- Duplicate department names return 409 through a stable `ApiError`.

Use `@WebMvcTest`, mocked repositories, and `@WithMockUser(roles = "ADMIN")` / `@WithMockUser(roles = "PATIENT")`.

- [ ] **Step 2: Run tests and verify failure**

```bash
cd backend && ./mvnw test -Dtest=DepartmentControllerTest,DoctorControllerTest
```

Expected: controllers do not exist.

- [ ] **Step 3: Implement request records and controllers**

```java
public record CreateDepartmentRequest(
    @NotBlank String name,
    @Size(max = 500) String description
) {}

public record CreateDoctorRequest(
    @NotNull Long departmentId,
    @NotBlank String name,
    @Size(max = 100) String title,
    @Size(max = 255) String specialty
) {}
```

Controllers must:

- Return `DepartmentView` and `DoctorView` DTOs, not JPA entities.
- Catch duplicate keys and return 409 with code `DUPLICATE_RESOURCE`.
- Return 404 with code `NOT_FOUND` for missing departments.
- Require `ROLE_ADMIN` on all `/api/admin/**` routes through security configuration.

- [ ] **Step 4: Build the admin pages**

`DepartmentsView` and `DoctorsView` use Element Plus tables and forms. They must:

- Load lists from the API.
- Validate required fields before submit.
- Display backend error messages.
- Refresh the table after successful creation.
- Be reachable only from the admin navigation.

- [ ] **Step 5: Run backend and frontend tests**

```bash
cd backend && ./mvnw test
cd ../frontend && npm test && npm run build
```

Expected: all checks pass.

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/healbo/hospital backend/src/test/java/com/healbo/hospital frontend/src/views/admin
git commit -m "feat: add department and doctor administration"
```

---

### Task 8: Add test-account administration

**Files:**
- Create: `backend/src/main/java/com/healbo/identity/AdminUserController.java`
- Create: `backend/src/main/java/com/healbo/identity/AdminUserView.java`
- Create: `frontend/src/views/admin/UsersView.vue`
- Test: `backend/src/test/java/com/healbo/identity/AdminUserControllerTest.java`

**Interfaces:**
- Consumes: `UserRepository`, `PasswordEncoder`, `ROLE_ADMIN`.
- Produces: `GET /api/admin/accounts`, `POST /api/admin/accounts`, and `POST /api/admin/accounts/{id}/disable`.

- [ ] **Step 1: Write the failing controller test**

Use `@WebMvcTest(AdminUserController.class)` with mocked `UserRepository` and `PasswordEncoder`. Assert:

- `GET /api/admin/accounts` returns 403 for `ROLE_PATIENT`.
- `POST /api/admin/accounts` returns 201 for `ROLE_ADMIN`.
- Duplicate username returns 409 with code `DUPLICATE_RESOURCE`.
- Disabled users cannot authenticate.

- [ ] **Step 2: Run the test and verify failure**

```bash
cd backend && ./mvnw test -Dtest=AdminUserControllerTest
```

Expected: controller is missing.

- [ ] **Step 3: Implement the admin API**

`POST /api/admin/accounts` accepts `username`, `password`, and `role`. Validate:

- username length is 3–50 characters.
- password length is at least 8 characters.
- role is `PATIENT` or `ADMIN`.
- username is unique.
- password is stored only as BCrypt hash.

`GET /api/admin/accounts` returns `AdminUserView` without password hashes. Disable sets `enabled=false`; `CustomUserDetailsService` rejects disabled users.

- [ ] **Step 4: Build the admin users page**

`UsersView.vue` lists test accounts, creates accounts, and disables accounts after a confirmation dialog. It must never display password hashes.

- [ ] **Step 5: Run tests and build**

```bash
./mvnw test -Dtest=AdminUserControllerTest
cd ../frontend && npm test && npm run build
```

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/healbo/identity backend/src/test/java/com/healbo/identity/AdminUserControllerTest.java frontend/src/views/admin/UsersView.vue
git commit -m "feat: add test-account administration"
```

---

### Task 9: Enforce module boundaries and verify the foundation

**Files:**
- Create: `backend/src/test/java/com/healbo/architecture/ModuleDependencyTest.java`
- Create: `scripts/backup-local.sh`
- Create: `scripts/restore-local.sh`
- Modify: `infra/smoke-test.sh`
- Test: `backend/src/test/java/com/healbo/architecture/ModuleDependencyTest.java`

**Interfaces:**
- Consumes: all foundation modules.
- Produces: executable architecture rules and a repeatable foundation smoke test.

- [ ] **Step 1: Write the failing architecture test**

```java
package com.healbo.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.core.importer.ImportOption.Predefined.DO_NOT_INCLUDE_TESTS;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.Test;

class ModuleDependencyTest {
    private final JavaClasses classes = new ClassFileImporter()
        .withImportOption(DO_NOT_INCLUDE_TESTS)
        .importPackages("com.healbo");

    @Test
    void identityDoesNotDependOnHospitalOrCommonWebModules() {
        noClasses()
            .that().resideInAPackage("com.healbo.identity..")
            .should().dependOnClassesThat().resideInAPackage("com.healbo.hospital..")
            .check(classes);
    }

    @Test
    void commonDoesNotDependOnDomainModules() {
        noClasses()
            .that().resideInAPackage("com.healbo.common..")
            .should().dependOnClassesThat().resideInAnyPackage(
                "com.healbo.identity..",
                "com.healbo.hospital..",
                "com.healbo.bootstrap.."
            )
            .check(classes);
    }
}
```

- [ ] **Step 2: Run the architecture test**

```bash
cd backend && ./mvnw test -Dtest=ModuleDependencyTest
```

Expected: PASS after imports are correct.

- [ ] **Step 3: Extend the smoke test**

Add checks for:

```bash
curl --fail -X POST http://localhost:5173/api/auth/login \
  -H 'Content-Type: application/json' \
  -c /tmp/healbo-cookies \
  -d '{"username":"patient01","password":"Patient@123"}'

curl --fail -b /tmp/healbo-cookies http://localhost:5173/api/me
curl --fail -b /tmp/healbo-cookies http://localhost:5173/api/departments
```

Expected: login returns 200, `/me` returns `patient01`, and departments returns seeded data.

- [ ] **Step 4: Add local backup and restore scripts**

`scripts/backup-local.sh` must create `backups/` and write:

```bash
mkdir -p backups
docker compose -f infra/docker-compose.yml exec -T healbo-mysql \
  mysqldump -uhealbo -phealbo_local_only healbo > backups/mysql.sql
docker compose -f infra/docker-compose.yml exec -T healbo-mongo \
  mongodump --uri=mongodb://localhost:27017/healbo --archive > backups/mongo.archive
docker run --rm \
  -v healbo_healbo-milvus-data:/data \
  -v "$PWD/backups:/backup" \
  alpine tar czf /backup/milvus-volume.tar.gz -C /data .
docker run --rm \
  -v healbo_healbo-etcd-data:/data \
  -v "$PWD/backups:/backup" \
  alpine tar czf /backup/etcd-volume.tar.gz -C /data .
docker run --rm \
  -v healbo_healbo-minio-data:/data \
  -v "$PWD/backups:/backup" \
  alpine tar czf /backup/minio-volume.tar.gz -C /data .
```

`scripts/restore-local.sh` must require the user to type `RESTORE` before stopping containers. It then:

1. Starts MySQL and MongoDB and waits for health.
2. Restores `mysql.sql` with `mysql -uhealbo -phealbo_local_only healbo`.
3. Restores `mongo.archive` with `mongorestore --uri=mongodb://localhost:27017/healbo --archive`.
4. Stops Milvus, etcd, and MinIO.
5. Extracts `milvus-volume.tar.gz`, `etcd-volume.tar.gz`, and `minio-volume.tar.gz` into their matching Compose volumes.
6. Starts the full Compose stack and runs the smoke test.

- [ ] **Step 5: Run full verification**

```bash
cd backend && ./mvnw clean verify
cd ../frontend && npm test && npm run build
docker compose -f infra/docker-compose.yml up -d --build
bash infra/smoke-test.sh
```

Expected: backend tests, architecture tests, frontend tests, production build, container startup, and smoke checks all pass.

- [ ] **Step 6: Commit**

```bash
git add backend/src/test/java/com/healbo/architecture infra/smoke-test.sh scripts/backup-local.sh scripts/restore-local.sh
git commit -m "test: enforce module boundaries and verify foundation"
```

---

## Foundation Completion Criteria

- Docker Compose starts all six infrastructure/application services.
- `patient01` and `admin01` can authenticate.
- Admins can create, list, and disable test accounts.
- Patients cannot access admin APIs.
- Departments and doctors can be listed and administered.
- MySQL and MongoDB persistence works across container restarts.
- Local backup and restore scripts cover MySQL, MongoDB, and the Milvus volume.
- Milvus is healthy and ready for the AI plan.
- Backend tests, architecture tests, frontend tests, build, and smoke script pass.
- No real patient data, mobile layout, external HIS, or human-support promise exists.
