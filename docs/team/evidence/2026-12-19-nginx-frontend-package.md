# 2026-12-19 前端打包进 Nginx（开发继续使用 Vite）

## 1. 目标

- 打包模式：`frontend` 构建产物进入 Nginx 镜像，由 Nginx 托管 Vue SPA 与 `/api`、`/ws`、`auth_request` 网关；
- 开发模式：继续保持 `scripts/dev.sh up` 使用 Vite（5173）与 `/api`、`/ws` 代理；
- 两种前端运行方式可通过 `scripts/dev.sh` 切换，避免旧静态产物占用端口。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `nginx/Dockerfile` | 新增多阶段构建：`node:22-alpine` 执行 `npm ci --no-audit --no-fund && npm run build`，`nginx:1.27-alpine` 复制 `dist/` 到 `/usr/share/nginx/html/`，并内置 `nginx/templates/` 作为无挂载兜底 |
| `.dockerignore` | 新增根上下文忽略：排除 `.git`、`backups/`（1GB+ WAL）、`frontend/node_modules`、`frontend/dist`、`server/`、`ai/`、`.env` 等 |
| `nginx/templates/default.conf.template` | 增加 `root /usr/share/nginx/html`、`index.html`、gzip；新增 SPA fallback `location / { try_files $uri $uri/ /index.html; }`、`/assets/` 一年 immutable 缓存、`/index.html` no-cache；保留原有 `/api`（公开 / 限流 / auth_request）、`/ws`、`/internal` deny 与 `/_auth` |
| `docker-compose.yml` | `nginx` 改为基于 `nginx/Dockerfile` 构建镜像 `shijiangtai-nginx:latest`，端口 `${NGINX_PORT:-8081}:80`，保留 `gateway` profile 与模板挂载 |
| `scripts/dev.sh` | `up --nginx`：gateway profile + 跳过 Vite；首次缺少镜像自动构建；等待 `http://127.0.0.1:${NGINX_PORT}/login`；`--nginx` 模式与 Vite 互斥（切换时停止另一方）；`build --nginx`；`status` 同时显示 Vite / Nginx 前端状态；`logs nginx`；`down` / `stop` / `restart` 覆盖 gateway profile；本地 curl 统一 `--noproxy '*'` |
| `frontend/README.md`、`scripts/README.md`、`docs/design/02-API与实时协议.md`、`docs/README.md` | 记录开发 / 打包两种模式、命令、端口与 Nginx 静态配置；02 版本 V2.9 |

## 3. 验证

| 项目 | 命令 | 结果 |
|---|---|---|
| Nginx 模板语法 | `docker run --rm -e JAVA_UPSTREAM=127.0.0.1:8080 -e M1_INTERNAL_TOKEN=test-token -v "$PWD/nginx/templates:/etc/nginx/templates:ro" nginx:1.27-alpine sh -c 'envsubst ... && nginx -t'` | `syntax is ok` / `test is successful` |
| Compose 配置 | `docker compose --profile gateway config -q` | 通过 |
| Nginx 镜像构建 | `docker compose --profile gateway build nginx` | 通过：`npm ci` + `vite build` 成功，生成 `shijiangtai-nginx:latest` |
| 打包模式启动 | `bash scripts/dev.sh up --nginx` | 启动成功；`/login` 返回 200；Vite 已停止 |
| 静态资源 / SPA | `curl http://127.0.0.1:8081/login`、`/student/tasks`、`/assets/index-*.js` | `/login` 200 HTML（标题 `三尺讲台 · 课堂试讲`）；深链 `/student/tasks` 200（fallback index）；资产 200 且 `Cache-Control: public, max-age=31536000, immutable` |
| API 代理 | `GET /api/v1/public/schools`、无 token `GET /api/v1/auth/me`、登录后 `GET /api/v1/auth/me`（均经 8081） | 公共接口 200；无 token 401；登录后 200 返回 `teacher.a1 / teacher` |
| 开发模式切换 | `bash scripts/dev.sh up` | 停止 nginx 容器，Vite 5173 返回 200；8081 不再监听 |
| 模式互斥 | 先 `up --nginx` 再 `up`，再检查容器/端口 | `--nginx` 停止 Vite 且 8081=200 / 5173=000；`up` 停止 nginx 容器且 5173=200 / 8081=000；`docker ps -a` 显示 nginx 已退出 |

> 当前运行栈已切回默认 Vite 开发模式（5173）；打包模式用 `bash scripts/dev.sh up --nginx` 启用（8081）。
> 录制页仍必须通过 `http://localhost:5173` 或 `http://localhost:8081` 等 localhost / HTTPS 安全上下文访问。
