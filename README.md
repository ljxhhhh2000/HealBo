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

先按第 4 节设置首个管理员的邮箱与密码，然后在包含 `infra/` 目录的项目根目录执行：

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

## 4. 测试账号

首次启动前，部署者设置环境变量 `HEALBO_BOOTSTRAP_ADMIN_EMAIL` 和 `HEALBO_BOOTSTRAP_ADMIN_PASSWORD`。新密码为 8–13 个字符，须包含英文字母、数字和英文 `!` 或 `.`。系统仅在没有管理员时初始化首个账号。已有管理员可在「测试账号」中开通后续账号。

可选登录验证还需要通过 `HEALBO_DEMO_PATIENT_USERNAME` 和 `HEALBO_DEMO_PATIENT_PASSWORD` 指定备份中已有的测试患者。

患者在登录页选择「患者注册」，使用邮箱或 +86 手机号注册。邮箱区分大小写。升级已有模拟数据时，普通旧用户名迁移至 `原用户名@legacy.invalid`，遇到无效地址或重名时使用用户 ID 作为邮箱前缀。原密码、账号状态及业务记录保留。

## 5. 默认功能

- 登录后进入智能咨询，也可以从「预约挂号」直接查号，无需先发起 AI 咨询
- 新对话在首次发送时创建。对话可搜索、重命名、移除，在当前页面可撤销最近一次移除
- 「我的预约」显示预约确认时的医生和科室，停诊时单独提醒
- 带来源的医疗健康与就医流程问答
- AI 科室与紧急程度建议
- 急救规则与紧急预约阻断
- 科室、医生、排班和号源查询
- 预约预览、明确确认、取消预约
- 管理端账号、科室、医生、排班、知识和工单管理
- 审计日志与操作追踪

### 数据与升级说明

- 对话移除只隐藏本人对话，保留服务器记录，不会取消已确认预约或解除紧急阻断。未发送草稿仅在当前咨询页面内存中保留。会话和消息默认每页 50 条。
- 应用启动时由 Flyway 执行 V7–V9。V7 使用迁移时的医生、科室信息回填旧预约。V8 让通用资料与各科室的同名文件分别编号，保留已有版本号。V9 增加工单处理人和结构化处理结果，已有记录允许为空。升级已有环境前请先备份。
- 患者页面可用 `frontend` 目录下的 `npx playwright test --config playwright.patient.config.ts` 核验。测试使用合成接口和本地 Edge，默认占用 127.0.0.1:5319。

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

### 使用本地 Qwen3 向量模型

将 `QWEN_EMBEDDING_MODEL_DIR` 设为包含 `model.safetensors` 的模型目录绝对路径。Windows 路径可写为 `E:/models/Qwen3-Embedding-0.6B`。保留 `.env` 中的对话模型配置，从项目根目录执行以下命令。

```bash
docker compose --env-file .env -f infra/docker-compose.yml -f infra/docker-compose.embedding-local.yml up -d --build
```

本地配置会启动 CPU 版 TEI，通过 Docker 内部网络提供向量接口。文档切片和检索问题都由本地 Qwen3 生成 1024 维向量。为控制内存占用，TEI 将单条输入截断至 2048 token。问答生成仍走配置的对话 API，并使用检索到的文档片段作为上下文。

本地模型使用独立的 `healbo_knowledge_qwen3_0_6b` 集合。旧索引保存在原集合中，需要继续检索的旧资料请重新上传并点击「审核并索引」，由本地模型生成新的向量。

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

脚本要求输入 `RESTORE` 才会继续，并会校验备份文件校验和。恢复后默认只检查 API、代理和网页是否可访问。需要测试账号的登录与业务读取验证时设置 `HEALBO_VERIFY_LOGIN=1`，这会改变登录失败计数。不会自动运行完整的验收 smoke。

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
- 数据库密码和模型密钥的默认值仅供本地演示。
- 不得将真实患者姓名、手机号、身份证号或病情数据放入演示环境。
- 启用真实模型前必须完成服务商合规、数据脱敏、隐私和医疗安全评估。
- 生产部署前必须修改全部默认密钥，并增加 TLS、访问控制、审计保留和应急响应机制。
