# 全流程 E2E 测试（Playwright）

覆盖 `docs/design/10-测试与验收.md` §6 / §7 的主要前端与跨模块 REST / WebSocket 流程。
当前共 **10 个 spec、15 个用例**，两轮完整执行均为 15/15 通过（约 25s）。

## 用例清单

| 用例 / 场景 | 文件 | 覆盖内容 |
|---|---|---|
| M1-T08 | `tests/m1-t08-account-readonly.spec.ts` | 账号信息只读；无修改资料 / 改密码接口 |
| M1-T09 | `tests/m1-t09-admin-setup.spec.ts` | 未建校管理员强制 `/admin/setup`；建校后可进入管理端 |
| M1-T10 | `tests/m1-t10-rbac-403.spec.ts` | 学生 / 教师管理路由 403；后端 RBAC 403 |
| E2E-04 / M2 | `tests/m1-m2-admin-course.spec.ts` | 管理员建专业 / 班级、教师专业范围约束；建课、加入 / 退出、归档 / 恢复、归档禁建任务；管理端 / 课程页 UI |
| E2E-01 / M2 / M3 | `tests/m2-m3-task-flow.spec.ts` | 建课加人 → 自由试讲创建即发布（multipart 材料）→ 学生任务列表 / 详情脱敏 → 会话创建、WS `recording.ready` + `session.start`、结束、未录制提交拒绝、取消 → 关闭 / 软删除；任务页 UI |
| M5 / M3A | `tests/m5-m3-interview.spec.ts` | 种子题库懒初始化、类别 / 题目 CRUD、学生 403、结构化面试任务与发布快照不可变、学生详情脱敏；题库页 UI |
| E2E-03 / M6 | `tests/m6-training-flow.spec.ts` | 教师模板创建、发布、重复发布 409、学生可见 / 详情 / 复制、下架后副本保留、模板与自由训练会话（WS 启动 + 结束）、教师隐私 403；训练模板 / 训练首页 UI |
| M7 | `tests/m7-grading-read.spec.ts` | 评分配置懒创建 / 更新版本、评分名册、统计 / 排行榜空态、CSV 导出（BOM / 表头 / 未提交）、角色边界；评分 / 统计页 UI |
| M9 | `tests/m9-chat-flow.spec.ts` | 同课程师生联系人、建会话、消息幂等、未读 / 已读、通知中心、非参与者 404、自聊 403；消息页发送 UI |
| E2E-06 | `tests/e2e-06-cross-school.spec.ts` | 学校 B 用户跨校访问课程 / 任务 / 题库 / 训练 / 评分 / 消息全部 403，列表不泄露；正反对照 |

## 运行前置

```bash
# 0. 独立 E2E 数据库（避免与集成测试共用 shijiangtai 库）
docker exec shijiangtai-postgres-1 psql -U shijiangtai -d postgres \
  -c "CREATE DATABASE shijiangtai_e2e OWNER shijiangtai;"

# 1. 后端：必须同时满足
#    - docker profile：启用 M3 的 JDBC 跨模块适配器（test profile 的
#      DevDataConfig 只认识固定 dev 课程，无法用于真实课程 / 任务 / 题库 E2E）
#    - 内存存储 + Mock 外部服务，避免依赖 MinIO / 真实邮件微信
docker run -d --name shijiangtai-e2e-app --network shijiangtai_default -p 8091:8080 \
  --env-file server/.env \
  -e SPRING_PROFILES_ACTIVE=docker \
  -e SPRING_DATASOURCE_URL='jdbc:postgresql://postgres:5432/shijiangtai_e2e?stringtype=unspecified' \
  -e SPRING_DATASOURCE_USERNAME=shijiangtai \
  -e SPRING_DATASOURCE_PASSWORD=shijiangtai_dev \
  -e SPRING_DATA_REDIS_HOST=redis \
  -e M3_STORAGE=memory -e M3_TICKET_STORE=memory \
  -e M1_MAIL_MOCK=true -e M1_WECHAT_MOCK=true \
  shijiangtai-app:latest

# 2. 前端 dev server（代理指向 8091）
cd frontend && VITE_API_TARGET=http://localhost:8091 npm run dev

# 3. Playwright 浏览器（首次）
npx playwright install chromium
```

> 若宿主缺少 `libnspr4.so` 等浏览器系统库，可使用 `mcr.microsoft.com/playwright:v1.65.1-noble`
> 容器运行前端 dev server 与 Playwright（见 `docs/team/evidence/2026-12-14-e2e-completion.md`）。

## 执行

```bash
cd frontend
npm run e2e                                  # 全部 10 个 spec / 15 个用例
npm run e2e -- e2e/tests/e2e-06-cross-school.spec.ts   # 单个 spec
npm run e2e -- -g "M1-T09"                   # 单用例
```

## 种子与测试数据约定

全局 setup（`helpers/global-setup.ts` → `helpers/seed.ts`）通过 REST API 幂等创建：

- `E2E未建校管理员`（admin，无 school —— M1-T09）
- `E2E建校管理员`（admin，已建校 / 专业 / 班级 —— M1-T09/T10 及管理端用例）
- `E2E教师甲`（teacher，绑定专业）
- `E2E学生甲`（student，绑定班级）
- 预热本校 M5 种子题库（避免并发首次访问触发懒初始化竞态）

密码统一 `Passw0rd!23`，仅用于本地 E2E 库。跨校场景通过 `helpers/api.ts` 的
`ensureSchoolB()` 幂等创建 `E2E学校B管理员 / 教师 / 学生` 与学校 B 专业 / 班级。
所有新建课程 / 任务 / 题库 / 模板名称使用 `uniqueName()`，保证重复运行不冲突。

## 已知产品问题（测试侧规避，待模块 owner 修复）

- **M3 REST `POST /api/v1/sessions/{id}/start` 对训练会话 NPE**：
  `SessionApplicationServiceImpl.start` 记录日志时调用 `updated.taskId().value()`，
  训练会话 `taskId=null` 导致 500。E2E 改走 M3 主路径 WebSocket `session.start`；建议修复日志为空安全。
- **M5 题库首次并发懒初始化竞态**：两个并行首次请求同时创建 library 时，后到请求在
  已中止事务中执行 `maxSortOrder`，返回 500 `current transaction is aborted`。
  全局 setup 预热题库规避；建议 M5 owner 加强并发幂等处理。

测试代码归 **Score/QA Owner**；本轮由架构 Owner 按用户指令补齐，待其追认。
