# 2026-12-14 E2E 测试补齐报告总结

> 执行人：架构 Owner（按用户指令补齐 E2E；E2E 归属 Score/QA Owner，待其追认）
> 日期：2026-12-14　工具：Playwright 1.65.1（Chromium 1255，官方容器）
> 关联：[全流程测试报告（最终复跑）](2026-12-14-full-process-test-final.md)、[10 测试与验收](../../design/10-测试与验收.md) §7.7

## 1. 结论摘要

| 指标 | 结果 |
|---|---|
| E2E spec 文件 | **10 个**（原有 M1 3 个 + 本轮新增 7 个） |
| E2E 用例数 | **15 个**（原有 7 个 + 本轮新增 8 个） |
| 执行结果 | **15 / 15 passed** |
| 稳定性 | 连续两轮完整套件均为 **15 passed**：25.5s / 25.3s |
| 失败 / 重试 | 0 failed；重试策略 0 次 |
| 证据 | [最终第 1 轮日志](2026-12-14-e2e-completion/playwright-e2e-final-run1.log)、[最终第 2 轮日志](2026-12-14-e2e-completion/playwright-e2e-final-run2.log) |

本轮补齐后，E2E 从仅 M1 的 3 个 spec 扩展到覆盖 **M1 / M2 / M3A / M3B / M5 / M6 / M7 / M9 与跨校隔离** 的主干流程；同时发现 2 个产品缺陷（F-11、F-12，见 §5）并在测试侧做了规避。

## 2. 环境与执行配置

| 项 | 值 |
|---|---|
| E2E 数据库 | `shijiangtai_e2e`（PostgreSQL 18） |
| 后端 | `shijiangtai-app:latest`，**`SPRING_PROFILES_ACTIVE=docker`**，端口 8091 |
| 关键覆盖配置 | `M3_STORAGE=memory`、`M3_TICKET_STORE=memory`、`M1_MAIL_MOCK=true`、`M1_WECHAT_MOCK=true`、`SPRING_DATA_REDIS_HOST=redis` |
| 前端 | Vite dev server（代理 `/api`、`/ws` 到 8091） |
| 浏览器 | `mcr.microsoft.com/playwright:v1.65.1-noble` 容器；宿主缺 `libnspr4.so` |
| 种子 | 全局 setup 经 REST 幂等创建 E2E 账号、学校 / 专业 / 班级，并预热 M5 题库 |
| 测试数据 | 新建资源名全部 `uniqueName()`；跨校账号固定用户名并幂等注册 / 登录 |

**为什么后端必须用 `docker` profile**：`test` profile 下 M3 的 `DevDataConfig` 启用
`InMemoryCourseQueryAdapter` / `InMemoryQuestionBankQueryAdapter`，只认识固定 dev 课程与题目 ID；
真实 M2 课程 / M5 题库创建的任务会返回 `RESOURCE_NOT_FOUND`。`docker` profile 启用
`JdbcCourseQueryAdapter` / `JdbcQuestionBankQueryAdapter` 读取真实表；同时通过环境变量把
MinIO 存储覆盖为 `memory`、Mail/WeChat 覆盖为 Mock，避免依赖 MinIO 与真实外部服务。
（`application-docker.yml` 默认 `m3.storage=minio`，环境变量优先级更高。）

## 3. 新增用例与覆盖范围

| 文件 | 场景 | 内容 |
|---|---|---|
| `tests/m1-m2-admin-course.spec.ts` | E2E-04 / M2 | 管理员建专业 / 班级、教师专业范围约束、管理员不能建课；教师建课、按班级加学生、学生退出 / 重新加入、教师列表、管理员归档 / 恢复、归档后禁止建任务；管理端组织页与教师 / 学生课程页 UI |
| `tests/m2-m3-task-flow.spec.ts` | E2E-01（非录制） | 建课加人 → multipart 材料创建即发布自由试讲 → 教师 / 学生任务列表 → 学生详情不泄露权重 / 材料 / 答案要点 → 会话创建 → WS ticket + `recording.ready` → WS `session.start` → REST end → 未录制提交返回 `RECORDING_INCOMPLETE` → 新会话取消 → 任务关闭 / 无会话任务软删除；任务列表 / 详情 UI |
| `tests/m5-m3-interview.spec.ts` | M5 / M3A | 种子题库懒初始化、类别 / 题目创建、学生 403、结构化面试任务创建即发布（2 题）、题库编辑 / 停用不影响任务快照、学生任务详情脱敏；题库页 UI 与 403 守卫 |
| `tests/m6-training-flow.spec.ts` | E2E-03（非录制 / 非评测） | 教师个人模板创建、发布到课程、重复发布 409、学生模板列表 / 详情（不返回权重与材料）、复制模板、模板 / 自由训练会话创建 + WS 启动 + 结束、下架后学生不可见但副本保留、教师访问学生训练会话 / 记录 / 复制 403；训练模板页与训练首页 UI |
| `tests/m7-grading-read.spec.ts` | M7 | 评分配置懒创建（70/30）与更新（60/40 总分模式，版本 1→2）、评分名册（已分配 / 未提交 / 无会话）、统计与排行榜空态、CSV 导出（BOM / 表头 / 未提交行）、教师不能看学生成绩、管理员不能访问 M7、学生成绩列表与不存在提交 404；评分 / 统计页 UI |
| `tests/m9-chat-flow.spec.ts` | M9 | 同课程师生联系人、建会话、消息 `client_message_id` 幂等、未读会话与通知、已读 / 全部已读、未读数清零、管理员非参与者 404、自聊 403；消息页选择会话并发送 / 展示 |
| `tests/e2e-06-cross-school.spec.ts` | E2E-06 | 学校 B 用户跨校访问学校 A 的课程详情 / 任务列表 / 学生任务 / 题库编辑与查询 / 模板发布与学生查看 / M7 评分配置 / M9 会话全部拒绝；教师 / 学生课程与任务列表不泄露；学校 B 可正常访问自己的课程（正反对照）；学生 B 课程页 UI 不显示学校 A 课程 |

原有 3 个 M1 spec（M1-T08 / T09 / T10，7 个用例）继续通过。

## 4. E2E 场景覆盖与边界

| 场景 | 本轮状态 | 已覆盖 | 未覆盖 / 说明 |
|---|---|---|---|
| E2E-01 课程任务闭环 | ◐ 部分通过 | 管理员 / 教师 / 学生主干、任务创建发布、会话创建 / WS 启动 / 结束 / 取消、未录制提交拒绝、关闭 / 删除 | 三路录制字节上传、MinIO、提交成功、M4 自动评测、M7 评分与最终分（内存存储不保存媒体字节，提交门禁按设计拒绝） |
| E2E-02 结构化面试闭环 | ◐ 部分通过 | M5 题库、面试任务发布、快照不可变、学生任务详情 | 面试会话 / 录制 / 提交 / 三维评测 / 教师评分 |
| E2E-03 训练闭环 | ◐ 部分通过 | 个人模板、发布 / 下架、学生复制、模板 / 自由训练会话 WS 启动 / 结束、隐私边界 | 训练记录选中（依赖三路录制全部上传）、1 个月过期清理、训练报告 |
| E2E-04 管理员组织 | ◐ 部分通过 | 建校（M1-T09）、专业 / 班级创建、教师专业范围、建课约束、归档 / 恢复、管理端 UI | CSV / XLSX 批量导入（由 M1 集成测试覆盖，未在 E2E 做文件上传） |
| E2E-05 归档与保留 | ◐ 部分通过 | 归档 / 恢复、归档后学生 / 教师列表隐藏、归档课程禁建任务 | 保留期清理任务、录像 / 报告级联删除、接口 404 验证 |
| E2E-06 跨校隔离 | ◐ 部分通过 | M2 课程 / M3 任务 / M5 题库 / M6 训练 / M7 评分 / M9 消息跨校 403 与列表不泄露、UI 不显示 | M4 报告（无提交数据）、M10 搜索（E2E 环境未启动 ES） |

## 5. 发现的产品缺陷（未修改生产代码）

### F-11：M3 REST 会话 start 对训练会话 NPE（500）

- 位置：`server/src/main/java/com/shijiangtai/m3classroom/application/SessionApplicationServiceImpl.java:258`
- 现象：M6 训练会话 `task_id = null`；调用 REST `POST /api/v1/sessions/{sessionId}/start`
  在 actor 已开始后写日志 `updated.taskId().value()` 触发 `NullPointerException`，请求返回 500
  `INTERNAL_ERROR`，事务回滚，会话仍为 `preparing`。
- 证据：E2E 首轮日志 trace `8d9f84ce-8906-4a4f-adb1-873b79804351`；随后 M6 `end` 只能把 preparing 会话改为 `cancelled`。
- 影响：训练会话的 REST 回退启动路径不可用；WS 主路径 `session.start` 正常（`ClassroomWebSocketHandler` 直接调用 actor 并持久化）。
- 测试侧规避：`helpers/api.ts` 的 `startSessionViaWs()` 通过真实控制 WebSocket 发送 `session.start` 并等待 `server.ack`。
- 建议修复：日志改为 `updated.taskId() == null ? null : updated.taskId().value()`，并补一条训练会话 REST start 单测/IT。

### F-12：M5 题库首次并发懒初始化竞态（500）

- 位置：`m5question` `SeedServiceImpl.ensureLibrary` → `LibraryInitializer.initialize`（`maxSortOrder` / `libraries` 唯一键）
- 现象：两个 E2E worker 并行首次访问同一学校题库时，一个请求插入 `m5_question.libraries` 触发唯一冲突，另一个请求在同一已中止事务中执行 `CategoryRepositoryAdapter.nextSortOrder`，返回 500
  `INTERNAL_ERROR`（日志：`current transaction is aborted, commands ignored until end of transaction block`）。
- 影响：并行首访问 / 真实并发首屏可能偶发 500，与 `04 §4.3` 的并发幂等声明不符。
- 测试侧规避：全局 setup 在测试开始前串行预热一次题库（`helpers/seed.ts`）。
- 建议修复：初始化采用独立事务 / `INSERT ... ON CONFLICT DO NOTHING` 后再读取，或捕获唯一冲突后在新事务中重查；为并发初始化补集成测试。

> 以上两处问题均为 E2E 实测发现；测试侧规避不影响生产代码，待 M3 / M5 owner 修复。

## 6. 变更与归属

| 文件 | 归属 | 变更 |
|---|---|---|
| `frontend/e2e/tests/*.spec.ts`（新增 7 个） | Score/QA Owner | 补齐 M2/M3/M5/M6/M7/M9/跨校 E2E |
| `frontend/e2e/helpers/api.ts`（新增） | Score/QA Owner | API 造数、多账号、WS `recording.ready` / `session.start`、学校 B 种子 |
| `frontend/e2e/helpers/seed.ts` | Score/QA Owner | 全局 setup 增加 M5 题库预热 |
| `frontend/e2e/README.md` | Score/QA Owner | 更新全量用例、docker profile 前置、发现与规避 |
| `docs/team/evidence/2026-12-14-e2e-completion.md` 及日志 | 证据 | 本报告与最终两轮 E2E 日志 |
| `docs/design/10-测试与验收.md` §7.7、`docs/team/02-进度看板.md` | 文档 | 更新 E2E 场景状态与证据链接 |

未修改生产代码 / API / DTO / 错误码 / WebSocket 事件 / 数据库表 / 迁移。E2E 测试文件与 helper 归 **Score/QA Owner**，由架构 Owner 按用户指令补齐，**待其追认**。

## 7. 复现命令

```bash
# 后端（docker profile + 内存存储 + Mock 外部服务）
docker run -d --name shijiangtai-e2e-app --network shijiangtai_default -p 8091:8080 \
  --env-file server/.env \
  -e SPRING_PROFILES_ACTIVE=docker \
  -e SPRING_DATASOURCE_URL='jdbc:postgresql://postgres:5432/shijiangtai_e2e?stringtype=unspecified' \
  -e SPRING_DATASOURCE_USERNAME=shijiangtai -e SPRING_DATASOURCE_PASSWORD=shijiangtai_dev \
  -e SPRING_DATA_REDIS_HOST=redis -e M3_STORAGE=memory -e M3_TICKET_STORE=memory \
  -e M1_MAIL_MOCK=true -e M1_WECHAT_MOCK=true shijiangtai-app:latest

# 前端 + Playwright（本地有浏览器依赖时）
cd frontend
VITE_API_TARGET=http://localhost:8091 npm run dev
E2E_API_URL=http://localhost:8091 npm run e2e
```

容器方式（本机实际执行）：在 `mcr.microsoft.com/playwright:v1.65.1-noble` 容器内启动 Vite 并运行
`npx playwright test --config e2e/playwright.config.ts`，环境变量
`E2E_API_URL=http://shijiangtai-e2e-app:8080`、`E2E_BASE_URL=http://localhost:5173`。

## 8. 证据索引

| 产物 | 路径 |
|---|---|
| 最终第 1 轮完整 E2E 日志（15 passed / 25.5s） | [playwright-e2e-final-run1.log](2026-12-14-e2e-completion/playwright-e2e-final-run1.log) |
| 最终第 2 轮完整 E2E 日志（15 passed / 25.3s） | [playwright-e2e-final-run2.log](2026-12-14-e2e-completion/playwright-e2e-final-run2.log) |
| 首次全量 15 passed 日志（24.7s） | [playwright-e2e-full.log](2026-12-14-e2e-completion/playwright-e2e-full.log) |
| E2E 使用说明与已知问题 | [frontend/e2e/README.md](../../../frontend/e2e/README.md) |
| 新增 spec | `frontend/e2e/tests/m1-m2-admin-course.spec.ts`、`m2-m3-task-flow.spec.ts`、`m5-m3-interview.spec.ts`、`m6-training-flow.spec.ts`、`m7-grading-read.spec.ts`、`m9-chat-flow.spec.ts`、`e2e-06-cross-school.spec.ts` |
| API / WS 助手 | `frontend/e2e/helpers/api.ts`、`frontend/e2e/helpers/seed.ts` |

## 9. 尚未覆盖 / 后续建议

- 完整录制链路（真实/内存媒体字节上传、multipart part、提交成功、回放漂移）与 M4 自动评测 / 报告：需要 MinIO 或支持写入对象大小的测试适配器，以及 M4 评测 worker / mock 结果。
- M7 教师评分写入、最终分与排行榜非空数据：依赖已提交 submission（当前录制门禁阻止在 E2E 中造出提交）。
- M10 搜索 E2E：需启动 Elasticsearch / Kafka / indexer，本轮 E2E 未启用搜索 profile。
- E2E-04 的 CSV / XLSX 批量导入、E2E-05 的保留期清理任务。
- 视觉 / 可访问性 / 跨浏览器 E2E 未在本次补齐范围内。
- 建议将 E2E 后端环境固化为 Compose `e2e` profile（docker + memory storage + mock），并在 CI nightly 运行全量 15 个用例。
