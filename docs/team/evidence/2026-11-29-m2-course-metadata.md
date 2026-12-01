# M2 课程元数据 / 建课老师组 / 元数据审计（2026-11-29）

> 授权：用户作为架构 owner 要求继续实现未完成任务，后端接口适配前端原型。
> 范围：M2 课程（`m2course`）、前端课程创建 / 详情 / 管理员详情、迁移 V20 / V21、文档。

## 1. 课程元数据

- 迁移 `V20__m2_course_metadata.sql`：
  - `m2_course.courses` 新增 `code varchar(50)`、`description varchar(500)`；
  - `(school_id, code)` 部分唯一索引（`code IS NULL` 不参与）。
- 创建 `POST /api/v1/courses` 新增可选 `code` / `description`；`PATCH /courses/{id}` 可修改 / 清空。
- 错误码新增 `COURSE_CODE_TAKEN`（409）；编码 / 简介长度与空值归一化在 `CoursePolicy`。
- `CourseCardView` / `CourseDetailView` 返回 `code` / `description`；前端类型、列表、详情、创建与编辑弹窗同步。

## 2. 建课老师组

- `POST /api/v1/courses` 新增可选 `teacher_ids`：
  - 同校、`account_type=teacher`、有效专业与课程专业范围有交集；
  - 课程创建事务内与创建者一起写入 `course_teachers`；
  - 非法账号按既有错误码 `RESOURCE_NOT_FOUND` / `VALIDATION_ERROR` / `CROSS_SCHOOL_ACCESS` / `COURSE_MAJOR_MISMATCH`。
- 新增 `GET /api/v1/courses/teacher-candidates?major_ids=...`：
  - 同校、有效专业有交集、status active 的教师；
  - 返回 `{account_id, username}`；仅教师 / 管理员。
- 前端建课页专业范围变化时加载候选，支持多选、排除创建者、摘要显示老师组名单。

## 3. 管理员课程元数据变更日志

- 迁移 `V21__m2_course_audit_logs.sql`：`m2_course.course_audit_logs`（course / actor / action / summary / created_at + 索引 + 外键）。
- 记录动作：`COURSE_CREATED` / `COURSE_UPDATED` / `COURSE_ARCHIVED` / `COURSE_RESTORED` / `TEACHER_ADDED` / `TEACHER_REMOVED`。
- 新增 `GET /api/v1/courses/{course_id}/audit-logs?limit=3`（老师组 / 管理员可读，最大 50）。
- 管理员课程详情「概览」新增「元数据变更」最近 3 条卡片（操作人 + 时间）。
- M2 契约测试同步端点与 `COURSE_CODE_TAKEN`。

## 4. 验证

- 后端（JDK 21 + Gradle 8.14.3，`/tmp/server-build` 副本）：
  - `compileJava` / `compileTestJava` ✅；
  - `gradle test --tests 'com.shijiangtai.m2course.*'` ✅（60 tests，真实 PostgreSQL `shijiangtai_test`，Flyway V20 / V21 已应用）；
  - 新增 IT：元数据 + 初始老师组建课、编码重复 409、教师候选过滤、审计日志动作。
- 前端：
  - `npm run build` ✅；
  - `npx vitest run` ✅ 24 files / 176 tests。

## 5. 已知限制

- 老师组候选仅按专业范围过滤，未做分页（单校教师量级小；后续可加分页 / 关键词）。
- 课程审计只记录课程元数据与老师组变更；学生加入 / 移出未入审计（原型只展示元数据变更）。
- 审计日志仅管理员详情页使用；教师详情页不展示。
- 未运行 E2E / 完整后端全量测试。
