# 关键业务 / 初始化配置 / 外部调用日志补齐（2026-12-05）

> 授权：当前使用者为架构 Owner，明确要求「在程序的关键业务变化、初始化和配置、外部 API 调用添加日志」。
> 范围：`m1auth` / `m2course` / `m3classroom` / `m4eval` / `m5question` / `m6training` / `m7teacher`、`shared` 启动与安全配置、`ai/**`、`frontend/src/main.ts` / `api/auth.ts` / `app/router.ts`、`docs/**`。
> 跨模块说明：上述模块均非 M1 默认路径，按架构 Owner 的全局权限执行；未修改 API 路径、DTO、错误码、WebSocket 事件、数据库表或迁移。M2 / M3 / M4 / M5 / M6 / M7 与前端共享层（`router.ts`）的改动请对应 owner 在合并前追认。

## 1. 背景与缺口

2026-12-01 已补齐统一日志基础设施（trace_id、访问日志、前端 logger、Nginx / Docker 轮转），但应用日志仍集中在少数 WARN：

- M1：登录 / 邮箱验证码 / OAuth 只写 DB 审计，微信 HTTP 调用无日志；条件装配的 Mock / SMTP / Redis 实现启动时不可见。
- M2：课程与成员生命周期没有任何日志。
- M3：会话 / 任务 / 提交 / 录制状态迁移无 INFO；Python 感知与 ASR 适配器、MinIO 适配器无失败日志。
- M4：评测创建 / 回调 / 死信无日志；Redis 队列无日志。
- M5：类别 / 题目 CRUD 无日志。
- M6：模板 / 发布 / 训练 session / 记录 / 材料无日志；维护调度启动无摘要。
- M7：评分配置 / 教师评分 / 最终分计算无日志。
- Python：DeepSeek / OCR / ASR provider 调用无日志；维度失败 / 超时被吞掉。
- 前端：`api/auth.ts` 失败绕过 logger；路由拒绝与启动环境不可见。

## 2. 实现

### 2.1 Java 业务状态变化（INFO / WARN）

| 模块 | 日志点 |
|---|---|
| M1 | 密码登录成功 / 失败、邮箱验证码发送 / 登录 / 绑定 / 解绑、微信回调 / ticket 兑换 / 扫码登录 / 绑定 / 解绑、微信注册、学校更新、专业 / 班级创建更新、组织导入行数、教师专业与管理员角色变更、验证码限流 |
| M2 | 课程创建 / 更新 / 归档 / 恢复、课程老师增删、学生单个 / 批量 / 自助加入与退出、批量导入计数 |
| M3 | 会话创建 / 启动 / 结束 / 取消 / 超时自动结束 / 失败、任务预创建 / 创建并发布 / 重新发布 / 关闭 / 删除、提交、录制流开始 / 完成 / 中止、Control / Perception WebSocket 连接与关闭 |
| M4 | 评测创建（含 job / source / mode）、worker start / complete / fail 回调、评测重试耗尽死信、对账创建计数 |
| M5 | 类别创建 / 更新、题目创建 / 更新、demo 题库初始化；题库已存在降为 DEBUG |
| M6 | 模板创建 / 复制 / 重命名 / 更新 / 删除、发布 / 下架 / 自动下架、训练 session 创建 / 结束 / 取消 / 自动结束、训练记录选择 / 选中淘汰 / 评测完成 / 删除、材料上传 / 删除、清理批次计数、维护调度启动 |
| M7 | 评分配置更新、清空评分、教师评分保存 / 批量汇总、最终分重算计数与状态、对账汇总 |

### 2.2 初始化与配置（INFO / WARN）

- `ServerApplication`：`ApplicationReadyEvent` 输出应用名、active profiles、端口。
- `M1Config`：邮件（Mock / SMTP）、微信（Mock / 真实）、OAuth state（Redis / 内存）实际实现。
- `SecurityConfig`：内部令牌为空时 WARN（fail closed），已配置时 INFO。
- `M4InternalSecurityConfig`：使用 `dev-service-token` 开发默认值时 WARN。
- `M4Config` / `M7Config`：评测调度、最终分对账启用摘要。
- `M3Config`：调度器、内容 / OCR / 话语分类 / ASR 降级实现。
- `WebSocketConfig`：control / perception 端点、最大帧、`*` 开发 CORS 风险提示。
- `PythonPerceptionHttpClient` / `PythonAsrStreamClient`：Python 服务地址、超时；不输出 service token。
- `MinioMaterialObjectStorage` / `MinioRecordingObjectStorage`：endpoint、presign endpoint、bucket、region；不输出 access / secret key。
- `TrainingMaintenanceScheduler`：自动结束 / 模板对账 / 清理间隔。

### 2.3 外部调用（DEBUG 成功 / WARN 失败）

- 微信 OAuth：access_token / userinfo 两步状态码、耗时、errcode；不记录 URL、code、access_token。
- Python 感知 HTTP：OCR / 分类 / 内容生成 path、status、耗时；不记录图片 base64 与请求体。
- Python ASR WebSocket：连接结果、task started / finished / failed；不记录 PCM 与转写文本。
- MinIO：multipart 创建 / 完成、presign、stat、delete、bucket 创建；不记录预签名 URL。
- M4 Redis Streams：job publish / dead-letter 的 job / evaluation / attempt / reason。
- Python provider：DeepSeek / OCR 的 model、status、latency、token 用量；ASR task 生命周期；评测维度失败 / 超时 / provider code；worker 输入分页与回调 path / status / duration。
- 前端：`api/auth.ts` 失败分级日志；启动 mode / API base / 日志级别；路由拒绝与重定向；WebSocket 连接成功、重连失败与终态失败（只记录 `session_id` / `reason`）。

### 2.4 脱敏修正

- `SmtpMailSender` / `MockMailSender` / `EmailCodeService` 不再输出收件人邮箱或验证码正文，只输出 `purpose` / `cause`。
- 新增业务日志只使用 `account_id` / `course_id` / `task_id` / `session_id` / `evaluation_id` / `job_id` / 状态 / 计数；错误日志只输出异常类型或错误码。

## 3. 验证

| 验证 | 命令 / 方式 | 结果 |
|---|---|---|
| Java 编译 | `gradle compileJava`（`gradle:8.14.3-jdk21`） | 通过 |
| Java 非 IT 定向套件 | m1auth UT、M2 / M3 ArchUnit、M3 application、M4 application、M5 / M6 smoke、M7、shared web | 421 通过 / 0 失败 |
| M1 集成测试 | 同一套件在全新 `shijiangtai_test` 数据库上运行 `com.shijiangtai.m1auth.api.*` | 69 / 69 通过 |
| 前端全量 | `npx vitest run` | 25 files / 184 tests 通过 |
| 前端构建 | `npm run build`（含 `vue-tsc -b`） | 通过 |
| Python 全量 | `pytest --tb=no` | 112 passed / 3 skipped / 1 failed |
| Python 定向 | `pytest tests/providers tests/capabilities tests/evaluation` | 92 passed |

说明：

- Java 首次运行定向套件的 69 个失败全部是 `m1auth.api.*IT`，根因是临时 Gradle 容器没有 `SPRING_DATASOURCE_URL`（`'url' must start with "jdbc"`），与日志改动无关；随后连接本地 `postgres` 容器、新建 `shijiangtai_test` 库后 69 / 69 通过。
- Python 唯一失败为既有环境依赖：本机 `ai/.env` 含真实 provider key，`tests/test_config.py::test_live_mode_requires_all_provider_keys` 期望缺 key 抛错，因此不成立；与本次日志改动无关（2026-12-01 证据中已记录同一问题）。

## 4. 文档

- `docs/design/16-日志与可观测.md` 升级 V1.1：新增 §4.4 业务 / 初始化 / 外部调用日志约定、§5.3 Python provider 日志、§6.2 前端认证 / 路由 / 启动日志；§11 将原 P2「按模块补充关键业务日志」标记完成。
- `docs/team/02-进度看板.md` 更新记录新增 2026-12-05 行。

## 5. 后续

- 指标（Micrometer / Prometheus）与集中采集（Loki / ELK）仍按 §11 P1 推进。
- 新增业务状态时沿用本文件级别与字段约定；外部调用新增适配器时必须同时补成功 DEBUG 与失败 WARN。
