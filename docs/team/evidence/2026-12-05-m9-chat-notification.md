# M9 消息与通知实现（2026-12-05）

> 授权：当前使用者为架构 Owner，明确要求「导航栏通知也要包含消息通知，按原型修改文档并开始实现」。
> 范围：新增 M9 消息与通知模块；原型 V1.6、需求 / 设计 / 数据库 / API / 前端 / Java / 测试 / 看板。
> 跨模块说明：M9 Owner 暂由架构 Owner 兼任；只读 M1 `m1_auth` 与 M2 `m2_course`，未修改其表、API 或 DTO。前端 `router` / `AppShell` 属 Score/QA 共享层，已在本次整合授权下修改，请 Score/QA Owner 合并前追认。

## 1. 原型

- `docs/prototype/messages.html`（V1.6）：会话列表 + 当前会话双栏、联系人窗口、`?role=` / `?contact=`。
- 顶部导航：消息图标（未读数）、通知铃铛下拉（消息 + 系统提醒）；账号菜单「消息中心」。
- 入口：课程详情老师组、教师课程学生名单、学生工作台快捷入口。
- 原型验证：35 页面链接 / 重复 id 检查通过；Playwright 学生 / 教师 / 管理员视图、会话切换、发送、联系人创建、深链、通知中心、0 控制台错误。

## 2. 文档

- 新增 `docs/requirements/M9-消息与通知.md`（FR-M9-01—08；范围 / 规则 / 异常 / 验收）。
- 新增 `docs/design/17-M9-消息与通知.md`（数据模型、REST、WS、权限、Java 类、前端、测试、开放问题）。
- 更新：`requirements/需求规格说明书.md`、`design/README.md`、`00`、`01`、`02`、`09`、`10`、`12`、`13`、`14`、`15`、`team/01`、`team/02`。
- M8 保留为「达标与认证（暂缓）」；新模块使用 M9，避免编号冲突。

## 3. 后端实现

### 3.1 数据库与权限

- `V23__m9_chat.sql`：
  - `m9_chat.conversations`：`(school_id, user_low, user_high)` 唯一，`user_low < user_high`。
  - `m9_chat.messages`：正文 1—2000，`(conversation_id, sender_account_id, client_message_id)` 唯一幂等。
  - `m9_chat.read_cursors`：每会话 / 账号一条，未读数实时计算。
  - `m9_chat.notifications`：只存系统通知。
  - `chat:use` / `notification:read` 权限授予 student / teacher / admin；`/api/v1/chat/**`、`/api/v1/notifications/**` 切入表驱动授权。
- `db/demo/V902__demo_chat.sql`：学生 / 教师 / 管理员 Demo 会话、消息、系统通知。
- `application-demo.yml`：`flyway.out-of-order=true`，兼容已执行 V900+ 的本地 Demo 库。

### 3.2 Java `m9chat`

- domain：`ChatConversation`（会话对规范化）、`ChatMessage`、`ChatNotification`。
- application：`ChatApplicationService`（联系人 / 会话 / 消息 / 已读 / 未读 / ticket）、`NotificationApplicationService`、`ChatWsTicketService`。
- ports：目录、会话 / 消息 / 已读 / 通知仓储、实时推送、在线状态、ticket。
- infrastructure：
  - `JdbcChatDirectoryAdapter` 只读 `m1_auth` / `m2_course`：同校 + 共享 active 课程；管理员可联系本校 teacher/admin。
  - `Jdbc*Repository`：会话列表 LATERAL 最后消息 + 未读聚合；消息分页 / 幂等；游标 `GREATEST`；系统通知。
  - `ChatConnectionRegistry`：account → WS sessions；`message.created` / `conversation.read`；在线状态。
  - `ChatWebSocketHandler` / `ChatHandshakeInterceptor` / `M9WebSocketConfig` / `InMemoryChatTicketStore`：`/ws/v1/chat`，ticket 30 秒一次性，失败 4001。
- api：`ChatController`（7 个端点）、`NotificationController`（4 个端点）、请求 DTO。
- 错误码：`CHAT_NOT_ELIGIBLE` 403、`CHAT_CONVERSATION_NOT_FOUND` 404、`CHAT_MESSAGE_INVALID` 422。

## 4. 前端实现

- `api/chat.ts`、`stores/chat.ts`（未读汇总、通知列表、WS 重连 / 轮询兜底）。
- `views/messages/MessagesPage.vue` + `styles/pages/messages.css`：真实 API 双栏、筛选、搜索、发送、已读、联系人窗口、空 / 错 / 加载态。
- `AppShell.vue`：消息图标 + 未读数、通知铃铛下拉（消息 / 系统）、账号菜单「消息中心」、30 秒未读轮询。
- 入口：`CourseDetailPage.vue` 老师组、`CourseStudentsPage.vue` 学生行、`StudentHomePage.vue` 快捷入口。
- `router.ts`：新增 `/messages`（登录用户）。
- 图标：`send` / `paperclip` / `smile`；`prototype-site.css` 补 `.count-badge` / `.icon-btn.is-active`。

## 5. 验证

| 验证 | 命令 / 方式 | 结果 |
|---|---|---|
| Java 编译 | `gradle compileJava` / `compileTestJava`（gradle:8.14.3-jdk21） | 通过 |
| 迁移 | 全新库应用 V0—V23；M1 `AuthControllerIT` | 7 / 7 通过；`m9_chat` / `chat:use` / V23 history 存在 |
| Demo seed | 新库执行 V0—V23 + V900—V902 | 通过；学生 a01 会话未读 2 + 1、系统通知 2 |
| M9 UT | `ChatApplicationServiceTest` | 6 通过 |
| M9 IT | `M9ChatIT`（真实 PostgreSQL） | 1 通过（联系人 / 会话 / 发送 / 未读） |
| 回归套件 | M9 + M1 全量 + M2/M3 ArchUnit + shared | 126 通过 / 0 失败 |
| 真实 REST | Demo student.a01 / teacher.a1 | 登录、联系人、会话、消息、发送、通知已读均通过 |
| 真实 WS | `/ws/v1/chat` ticket + student 发消息 | teacher 收到 `message.created`；联系人 `online=true` |
| 前端构建 | `npm run build`（vue-tsc + vite） | 通过 |
| 前端测试 | `npx vitest run` | 26 files / 187 tests 通过（新增 MessagesPage 3 条） |
| 真实浏览器 | Playwright 双账号（Vite 15173 + Java 18090） | 登录、`/messages`、通知中心、发送、教师实时收到；0 页面错误 |

说明：本地 Demo 库已执行 V900/V901，新增 V23 需 `flyway.out-of-order=true`；fresh 库不需要。M1 IT 7 条为迁移回归，完整 M1 IT 69 条在日志任务中已通过。

## 6. 已知边界 / 后续

- 只做 1:1 文本；群聊、附件、撤回、举报、免打扰、内容审核未实现。
- 系统通知本轮只有存储 / 查询 / Demo 样例；任务截止、待评分等写入方后续接入。
- ticket / 在线状态为进程内；多实例部署需迁 Redis。
- 消息无自动过期；保留期、审计与 PII 策略待定。
- 契约 fixture、完整 M9-T01—09 安全用例、正式 Playwright E2E 待补。
