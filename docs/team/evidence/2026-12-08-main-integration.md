# 2026-12-08 main 分支集成合并

## 1. 范围

将 `feat/logging-observability` 合并到 `main` 并推送到 `origin/main`，包含：

- 统一业务日志：M1—M7 应用日志、Python provider / worker 日志、前端失败日志；
- M9 消息与通知：`m9chat`、V23 / V902、前端 `/messages`、AppShell 入口；
- M10 全局搜索：`m10search`、V24、`infra/search`、前端 `/search`、深分页与高亮；
- M2 学生跨专业选课契约与相应测试；
- 文档：M9 / M10 需求与设计、原型 V1.7、看板与证据。

## 2. 冲突处理

`origin/main` 已合入 `feat/m2-course`（c721feb，M2-F-01—05 Element Plus 新版页面），与
本分支独立实现的 M2 课程前端发生 6 个文件冲突：

- `AdminCourseDetailPage.vue`
- `CourseCreatePage.vue`
- `CourseDetailPage.vue`
- `CourseListPage.vue`
- `CourseStudentsPage.vue`
- `course.routes.ts`

处理方式：

1. 全部采用 `origin/main` 的新版页面与路由，保持 main 上已验收的 M2 前端实现；
2. 在新版页面上重新应用本分支的两处产品意图：
   - 建课 / 学生页文案改为「学生可跨专业加入」；
   - 课程详情老师组、课程学生名单增加 M9「消息」入口（排除当前账号）；
3. 路由 canonical 统一为 `/courses/:courseId/students`，删除已不存在的
   `/teacher/courses/:courseId/students` 断言，保留 course-students 解析测试；
4. `AdminCourseDetailPage.spec.ts` 夹具补齐 `CourseDetailView` 的 `code` / `description` 字段。

## 3. 验证

| 项目 | 结果 |
|---|---|
| 前端 `npm run build` | 通过 |
| 前端 `npx vitest run` | 30 files / 199 tests 通过 |
| 后端 `compileJava` / UT / IT | 未重跑：当前环境无 JDK / Gradle / Docker |
| Python `pytest` | 未重跑：当前环境无 pytest |
| `origin/main` 差异 | 自 4bf3241 起远端仅改动 M2 前端，本次合并不引入后端远端变更 |

后端与 Python 结果沿用
[2026-12-05-business-config-external-logging](2026-12-05-business-config-external-logging.md)、
[2026-12-05-m9-chat-notification](2026-12-05-m9-chat-notification.md)、
[2026-12-05-m10-search-implementation](2026-12-05-m10-search-implementation.md)、
[2026-12-06-m10-highlight-deep-pagination](2026-12-06-m10-highlight-deep-pagination.md)。

## 4. 提交

- `fd6b1c6` feat(observability): 补齐统一日志与 trace_id 链路
- `a4af4cf` feat: 集成 M9 消息、M10 搜索与统一业务日志
- `fe210fe` Merge remote-tracking branch 'origin/main' into feat/logging-observability
- `80b85c3` Merge branch 'feat/logging-observability' into main（已推送）

未修改 API / DTO / 错误码 / WebSocket 事件 / 数据库表 / 迁移；无跨模块契约变更。
