# 本地启动 / 验收脚本

`scripts/dev.sh` 把本项目本地验收需要的步骤收成一个命令：

- 检查 Docker Desktop 是否运行；
- 首次自动从 `server/.env.example` 生成 `server/.env`，补齐 JWT / 邮箱 / 内部令牌随机密钥；
- 用 `docker-compose.yml` + `scripts/compose.demo.yml` 启动
  PostgreSQL / Redis / MinIO / AI / app / eval-worker；
- 等待后端 `/actuator/health`；
- 启动 Vite；
- 打印访问地址和 demo 账号。

## 常用命令

```bash
# 首次启动（或源码改动后重建镜像）
./scripts/dev.sh up --build

# 日常启动（镜像已存在；前端使用 Vite 开发服务器）
./scripts/dev.sh up

# 打包模式：构建 Vue 到 Nginx 镜像（静态资源 + /api /ws 网关），访问 http://localhost:8081
./scripts/dev.sh up --nginx
./scripts/dev.sh up --nginx --build    # 前端或 Nginx 配置改动后重新打包

# 只看状态
./scripts/dev.sh status

# 跟踪日志
./scripts/dev.sh logs app
./scripts/dev.sh logs eval-worker
./scripts/dev.sh logs frontend

# 停止并删除容器（postgres / minio 数据卷保留）
./scripts/dev.sh down

# 只停止容器，保留容器与数据卷
./scripts/dev.sh stop

# 重建 demo 数据库（会清空 demo 数据）
./scripts/dev.sh reset-demo --yes

# 数据库备份与 WAL 日志恢复（见 infra/backup/README.md）
bash scripts/dev.sh backup              # 创建 pg_basebackup 基础备份
bash scripts/dev.sh restore-time --time '2026-12-15 07:15:58.365609+00' --db shijiangtai_demo
bash scripts/dev.sh verify-recovery     # 校验 --keep 保留的临时恢复实例
bash scripts/dev.sh demo-recovery       # 演示：误删 → WAL 重放到事故前

# 只启动前端（后端已在运行）
./scripts/dev.sh frontend

# M10 搜索 demo 数据档位（推荐）
./scripts/search-demo.sh status   # 查看当前合成课程 / ES 文档量
./scripts/search-demo.sh tiny     # 1,000 条，ES 512 MB
./scripts/search-demo.sh small    # 10,000 条，ES 512 MB（默认 demo 级）
./scripts/search-demo.sh medium   # 100,000 条，ES 1 GB
./scripts/search-demo.sh large    # 1,000,000 条，ES 1.5 GB
./scripts/search-demo.sh 10m      # 10,000,000 条，ES 2 GB（显式选择）
./scripts/search-demo.sh clean    # 删除全部 DEMO-DEEP-*，回到标准 demo 数据

# 只生成指定条数（不清理旧数据）
./scripts/seed-deep-search.sh          # 默认 10,000 条
./scripts/seed-deep-search.sh 100000   # 自定义条数
```

## 启动 M10 搜索（三种模式）

`dev.sh up` 支持通过选项叠加 M10 搜索服务；模式会保存到 `.run/search-mode`，后续 `status` /
`logs` / `stop` / `down` 自动沿用；切换模式时会先停止旧模式容器。

```bash
# search-lite（单机推荐）：仅 ES，app 内定时全量重建索引（不启动 Connect / indexer；Kafka 为 M4 核心服务）
bash scripts/dev.sh up --search-lite

# search（完整 CDC）：ES + Kafka + Kafka Connect + Debezium + search-indexer
bash scripts/dev.sh up --search

# search-embedded：ES + 内嵌 Debezium indexer（无 Kafka / Connect）
bash scripts/dev.sh up --search-embedded

# 关闭搜索服务，回到核心栈
bash scripts/dev.sh up --no-search

# 查看当前模式 / 搜索容器
bash scripts/dev.sh status
bash scripts/dev.sh logs elasticsearch
```

- 单机内存紧张时可压低 ES 堆：
  `M10_ES_JAVA_OPTS="-Xms512m -Xmx512m" bash scripts/dev.sh up --search-lite`
- 三种模式互斥，不要同时启动 `search` 与 `search-embedded` / `search-lite`。Kafka 现为 M4 评测队列的默认核心服务，随栈启动；搜索三模式共享同一 Kafka。
- 切换模式后首次启动可能需要重建 / 更新 `app`、`search-indexer` 等容器；ES 首次构建带 IK / 拼音插件镜像耗时较长。
- 详细说明见 `infra/search/README.md`。

## 前端打包到 Nginx（生产 / 验收）与 Vite 开发

- 开发（默认）：`bash scripts/dev.sh up` 启动 Vite，访问 `http://localhost:5173`。
- 打包：`bash scripts/dev.sh up --nginx`（首次自动构建 `shijiangtai-nginx:latest`；前端改动后加 `--build`）：
  - `nginx/Dockerfile` 多阶段构建：`node:22-alpine` 执行 `npm ci && npm run build` → `nginx:1.27-alpine`；
  - Nginx 托管 `/usr/share/nginx/html` 下的 Vue 构建产物（SPA history fallback、`/assets/` 长缓存、`/index.html` 不缓存）；
  - 同一容器继续代理 `/api`（含 `auth_request`、限流、身份头清理）、`/ws`、`/actuator/health`，并拒绝 `/internal/`；
  - 访问 `http://localhost:8081`；`NGINX_PORT` 可覆盖宿主机端口；
  - 也可手动：`docker compose --profile gateway up -d --build nginx`。
- 两种模式互斥：`up --nginx` 会停止 Vite；普通 `up` 会停止打包 Nginx 容器；`down` / `stop` / `restart` 同时覆盖 gateway profile。

## M10 搜索 demo 数据档位

日常只需要 demo 级数据时，用 `search-demo.sh clean` 删除合成课程，或
`search-demo.sh small` 生成 10,000 条用于验证深分页。档位会先清理旧的
`DEMO-DEEP-*` 课程，再写入目标数量；只删除合成数据，不动真实课程。

```bash
./scripts/dev.sh up
./scripts/search-demo.sh small   # 10k 条 + ES 512 MB
./scripts/search-demo.sh clean   # 回到标准 demo 数据
```

`search-demo.sh` 在 app 健康时会调用 `POST /internal/search/reindex?type=course&cleanup=true`
重建课程索引并清理旧物理索引；ES 未运行时会按档位 heap 启动。

1000 万条只作为显式性能测试档位（`./scripts/search-demo.sh 10m`），默认不再生成。
10M 档建议 ES heap 2 GB，并把 `POSTGRES_SHARED_BUFFERS` / `POSTGRES_MAINTENANCE_WORK_MEM`
调高；单机 8 GB 环境不建议使用。

旧的 `./scripts/seed-deep-search.sh` 仍可用，默认 10,000 条；切换档位时优先用
`search-demo.sh`，避免旧合成数据残留。

## 访问地址

- 前端：<http://localhost:5173/login>
- 后端健康：<http://localhost:8090/actuator/health>
- WSL IP 备用：`http://<WSL-IP>:5173/login`

账号密码统一 `Demo1234!`：

| 账号 | 角色 |
|---|---|
| `student.a01` | 学生 |
| `teacher.a1` | 教师 |
| `admin.a` | 学校管理员 |
| `sysadmin` | 系统管理员（数据库初始唯一账号） |

## 录制页必须用 localhost

课堂 / 面试 / 训练录制依赖 `getUserMedia` / `getDisplayMedia`，浏览器只在安全上下文暴露这些 API：

- ✅ `http://localhost:5173`
- ✅ `https://...`
- ❌ `http://192.168.x.x:5173`

所以录制验收请在 Windows 宿主机浏览器打开 `http://localhost:5173`。普通页面（课程、任务、报告、管理端）可以用 LAN IP。

## 常见问题

### Docker 未运行

脚本会提示启动 Windows 上的 Docker Desktop。也可以在 WSL 中指定路径自动拉起：

```bash
export DOCKER_DESKTOP_EXE='/mnt/c/Program Files/Docker/Docker/Docker Desktop.exe'
./scripts/dev.sh up
```

### 后端构建卡在 Maven Central TLS 握手

先单独构建 app 镜像：

```bash
docker build --network=host -t shijiangtai-app:latest ./server
./scripts/dev.sh up
```

### 评测一直 pending

确认 `eval-worker` 在运行：

```bash
./scripts/dev.sh status
./scripts/dev.sh logs eval-worker
```

FastAPI `ai` 服务只提供 HTTP capability，不消费 Redis Stream；`eval-worker` 才是评测消费者。

### 端口被占用

- `5173`：脚本检测到已有服务会复用；需要重启时先 `./scripts/dev.sh down`。
- `8090`：本机 `8080` 已被其他项目占用，Compose 固定映射到 8090；如果 8090 也被占用，请先释放端口。
- `9000/9001`：MinIO；回放预签名 URL 默认指向 `http://localhost:9000`。

### 前端日志

```bash
tail -f .run/frontend.log
```
