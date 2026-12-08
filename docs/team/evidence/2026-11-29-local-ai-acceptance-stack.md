# 本地验收栈：真实 AI 与 demo seed 修复（2026-11-29）

> 授权：用户要求打开项目、启用 AI 选项进行验收。
> 范围：`scripts/dev.sh`、本地 `docker-compose.override.yml`（未提交）、
> `server/src/main/resources/db/demo/V900__demo_seed.sql`。

## 1. 真实 AI 启用

- `docker-compose.override.yml`（本地未提交）为 `ai` / `eval-worker` 增加 `env_file: ./ai/.env`，
  并设置 `AI_MOCK=false`、`SERVICE_TOKEN=dev-service-token`。
- 容器确认：
  - `shijiangtai-ai-1`：`AI_MOCK=false`，DeepSeek / OCR / ASR key 已注入；
  - `shijiangtai-eval-worker-1`：`AI_MOCK=false`，DeepSeek key 已注入。
- 真实 DeepSeek smoke：
  `POST http://localhost:8001/internal/v1/classroom/question` 返回
  `model_version=deepseek-flash`、`prompt_version=m3-classroom-v1` 的中文学生提问，非 mock。

## 2. dev.sh 支持本地 override

- `scripts/dev.sh` 的 compose 调用现在按顺序叠加：
  `docker-compose.yml` → `scripts/compose.demo.yml` → 可选 `docker-compose.override.yml`。
- 这样本地 AI / 其他验收覆盖不需要改提交版 compose 文件。

## 3. demo seed 修复

- 全新 demo 库按 V0—V22 → V900 → V901 顺序执行时，`V900__demo_seed.sql` 中一条
  `status='draft', config_version=0` 的任务违反 V17 的
  `ck_tasks_status` / `ck_tasks_config_version`，导致 reset-demo 失败。
- 已删除该无引用、无材料的草稿任务行；demo 其余任务 / 账号 / 训练数据不变。
- demo 库已通过 `reset-demo --yes` 重建并应用 V22；V901 训练评测种子成功。
  注意：该操作清空并重建了 `shijiangtai_demo` 数据卷中的业务数据。

## 4. 当前运行状态

| 组件 | 地址 / 状态 |
|---|---|
| 前端 | http://localhost:5173/login |
| 后端 | http://localhost:8090/actuator/health → UP |
| AI | http://localhost:8001/healthz → ok，AI_MOCK=false |
| PostgreSQL / Redis / MinIO / eval-worker | healthy / running |

demo 账号密码统一 `Demo1234!`：`student.a01` / `teacher.a1` / `admin.a`。

## 4.1 登录页首帧 401 修复

- 现象：打开 `/login` 时网络面板出现 `GET /api/v1/auth/me 401`，容易被误认为登录失败。
- 原因：`router.isReady()` 之前 `route.meta` 为空，`App.vue` 默认套用 `AppShell`，AppShell 在无 token 时请求 `/auth/me`。
- 修复：`main.ts` 等 `router.isReady()` 后再挂载；`App.vue` 未解析布局时使用 `blank`，不再提前套 AppShell。
- 复测：fresh context 打开 `/login` 后直接登录，网络无初始 `/auth/me` 401；登录 POST 200，跳转 `/student`。

## 4.2 登录页按原型 V1.5 重做

- 登录页由旧的左右浅色布局改为 `login.html` V1.5：左侧深绿品牌封面（印章 / 衬线标题 / 琥珀强调 /
  三路录制与 AI 评测卖点），右侧 WELCOME BACK 表单、tabs-line、进入讲台按钮、注册入口。
- 新增本地演示账号快捷登录（仅 `import.meta.env.DEV`）：学生 `student.a01` / 教师 `teacher.a1` /
  管理员 `admin.a`，密码 `Demo1234!`；快捷按钮直接 POST 正确凭据，不经过浏览器 autofill。
- 演示环境默认预填 `student.a01` / `Demo1234!`；登录失败时页面内显示后端消息与**提交的账号名**，
  便于区分账号输错与密码错误。
- 明确区分：`POST /auth/login 401` 是后端返回“用户名或密码错误”；之前看到的 `GET /auth/me 401`
  是首帧误套 AppShell，已在 §4.1 修复。
- 清理 `node_modules/.vite` / `.vitest-cache` 并重启 Vite，排除旧模块缓存。

## 5. 验证

- 前端 `npm run build` ✅；Vitest 178 tests ✅（本轮前）。
- 后端健康检查 UP；AI 真实调用 smoke ✅。
- 未运行完整 E2E；demo 媒体对象因本机无 ffmpeg 未上传，涉及预置录像回放的 demo 记录可能缺少对象。
