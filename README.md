# Healbo 启动说明书

Healbo 是一个面向小型医院的本地研发与演示系统，包含智能问答、AI 分诊、预约挂号、患者自助和本地管理端。当前默认使用本地 mock 模型，不需要真实模型 API Key。

> 本系统仅用于本地开发与演示，不应直接处理真实患者数据或用于临床诊疗。

## 1. 环境要求

- Docker Desktop 4.x，启用 Linux 容器
- Docker Compose v2 或更高版本
- 建议至少 8 GB 内存、20 GB 可用磁盘
- Windows 用户建议使用 Git Bash 执行本文命令

使用 Docker 启动时，不需要在宿主机安装 Java、Node.js、MySQL、MongoDB 或 Milvus。

## 2. 一键启动

在包含 `infra/` 目录的项目根目录执行：

```bash
docker compose -f infra/docker-compose.yml up -d --build
```

首次启动会拉取镜像并构建应用，可能需要较长时间。等待所有服务健康后执行：

```bash
bash infra/smoke-test.sh
```

看到以下输出表示启动和核心流程正常：

```text
Foundation, AI, and booking full-stack smoke test -> PASS
```

## 3. 访问地址

| 服务 | 地址 |
|---|--- |
| 患者与管理端 Web | http://localhost:5173 |
| API 健康检查 | http://localhost:8080/actuator/health |
| API 文档 | http://localhost:8080/swagger-ui.html |

默认只绑定本机回环地址 `127.0.0.1`，不会直接暴露到局域网。

## 4. 默认测试账号

| 角色 | 用户名 | 密码 |
|---|---|---|
| 患者 | `patient01` | `Patient@123` |
| 管理员 | `admin01` | `Admin@123` |

这些账号仅用于本地演示。系统启动时会自动创建模拟科室、医生和测试数据。

## 5. 默认功能

- 患者登录与“我的预约”
- 带来源的医疗健康与就医流程问答
- AI 科室与紧急程度建议
- 急救规则与紧急预约阻断
- 科室、医生、排班和号源查询
- 预约预览、明确确认、取消预约
- 管理端账号、科室、医生、排班、知识和工单管理
- 审计日志与操作追踪

默认模型为本地 OpenAI 兼容 mock，只用于验证完整流程，不代表真实模型质量。

## 6. 配置真实模型

复制环境变量示例文件：

```bash
cp .env.example .env
```

编辑 `.env`，至少配置：

```dotenv
AI_BASE_URL=https://your-provider.example/v1
AI_API_KEY=your-api-key
AI_CHAT_MODEL=your-chat-model
AI_EMBEDDING_MODEL=your-embedding-model
AI_EMBEDDING_DIMENSION=1536
```

然后重新启动 API：

```bash
docker compose -f infra/docker-compose.yml up -d --build healbo-api
```

注意：

- `AI_EMBEDDING_DIMENSION` 必须与 Embedding 模型输出维度一致。
- 更换 Embedding 模型或维度后，需要重新创建 Milvus collection 并重新索引知识。
- 真实患者数据不得发送给未经合规评估的模型服务。

## 7. 常用命令

以下命令均在项目根目录执行。

### 查看服务状态

```bash
docker compose -f infra/docker-compose.yml ps
```

### 查看日志

```bash
docker compose -f infra/docker-compose.yml logs -f healbo-api healbo-web
```

### 查看全部日志

```bash
docker compose -f infra/docker-compose.yml logs -f
```

### 停止服务但保留数据

```bash
docker compose -f infra/docker-compose.yml stop
```

### 重新启动

```bash
docker compose -f infra/docker-compose.yml start
```

### 停止并删除容器，保留数据卷

```bash
docker compose -f infra/docker-compose.yml down
```

### 彻底重置本地演示数据

以下命令会删除 MySQL、MongoDB、Milvus、etcd 和 MinIO 数据卷，执行前必须确认：

```bash
docker compose -f infra/docker-compose.yml down -v
docker compose -f infra/docker-compose.yml up -d --build
```

## 8. 数据备份与恢复

### 备份

```bash
bash scripts/backup-local.sh
```

备份文件保存在 `backups/` 目录。备份过程中会短暂停止应用写入，属于本地维护窗口备份。

### 恢复

恢复会覆盖当前数据库和卷数据，执行前必须确认：

```bash
bash scripts/restore-local.sh
```

脚本要求输入 `RESTORE` 才会继续，并会校验备份文件校验和。恢复后只执行只读验证，不会自动运行完整的验收 smoke。

## 9. 运行测试

### 后端测试

需要 Java 21：

```bash
cd backend
./mvnw verify -Dapi.version=1.44 -Dryuk.disabled=true
```

`-Dryuk.disabled=true` 仅用于当前本地 Testcontainers 环境；正常 CI 应保留 Ryuk 容器回收。

### 前端测试与构建

```bash
cd frontend
npm ci
npm test
npm run build
```

### 浏览器 E2E

本机已安装 Chrome 时：

```bash
cd frontend
PLAYWRIGHT_CHANNEL=chrome npm run test:e2e
```

### Mock、部署与脚本测试

```bash
node --test infra/mock-model/model.test.mjs infra/smoke-test-cleanup.test.mjs infra/deployment-config.test.mjs
bash infra/validate-deployment.sh
```

## 10. 目录结构

```text
.
├─ backend/                 Spring Boot + LangChain4j 后端
├─ frontend/                Vue 3 + TypeScript Web 前端
├─ infra/
│  ├─ docker-compose.yml    一键启动编排
│  ├─ mock-model/           本地 OpenAI 兼容 mock 模型
│  ├─ mysql/                MySQL 初始化脚本
│  └─ smoke-test.sh         全栈验收 smoke
├─ scripts/
│  ├─ backup-local.sh       本地备份
│  ├─ restore-local.sh      本地恢复
│  └─ validate-deployment.sh 部署配置校验
└─ docs/superpowers/        设计规格与实施计划
```

## 11. 常见问题

### Docker 命令不存在

安装并启动 Docker Desktop，确认以下命令可用：

```bash
docker version
docker compose version
```

### 端口被占用

在 `.env` 中修改：

```dotenv
API_PORT=18080
WEB_PORT=15173
```

然后重新启动。访问地址也要相应改为新端口。

### 镜像拉取失败

首次启动需要访问镜像仓库。项目使用：

- Docker Hub：MySQL、MongoDB、Milvus、etcd、Node、Maven、Nginx
- DaoCloud 镜像：Bitnami MinIO
- Aliyun Maven 镜像：后端依赖

如果网络无法访问对应仓库，需要配置镜像加速或预先拉取/导入镜像。

### Milvus 一直不健康

检查资源与日志：

```bash
docker compose -f infra/docker-compose.yml logs healbo-etcd healbo-minio healbo-milvus
```

Milvus 建议至少预留 4 GB 内存。

### AI 回答明显是固定内容

这是默认 mock 模型的预期行为。配置 `.env` 中的 `AI_*` 变量并重启 API 后，才会使用真实模型。

### 登录或操作返回 401/403

- 确认使用正确的测试账号。
- 页面会自动处理 CSRF Token；不要绕过前端直接调用写接口。
- 患者账号不能访问 `/admin` 管理接口。
- 如果账号被禁用，需要管理员重新启用或重置演示数据。

### 急救患者无法预约

这是预期安全行为。系统检测到紧急症状或存在有效急救阻断记录时，会禁止自助预约。后续安全、非紧急分诊可按规定清除阻断；本地演示也可通过重置数据卷恢复。

## 12. 安全边界

- 默认仅监听 `127.0.0.1`。
- 默认账号、数据库密码和模型密钥均为本地演示值。
- 不得将真实患者姓名、手机号、身份证号或病情数据放入演示环境。
- 启用真实模型前必须完成服务商合规、数据脱敏、隐私和医疗安全评估。
- 生产部署前必须修改全部默认密钥，并增加 TLS、访问控制、审计保留和应急响应机制。
