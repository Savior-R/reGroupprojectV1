# 2026-12-13 M2 教师仅可见本人课程

## 1. 需求

用户明确要求：教师只能看自己的课程。此前的 M2 设计允许教师通过课程页
「全校课程」只读浏览本校课程，与新要求不一致。

## 2. 改动

### 后端

- `CourseApplicationServiceImpl.list()`：`TEACHER` 分支强制
  `teacherId = 当前账号`，`scope=all` 不再生效（仅保留参数兼容）；学生仍返回
  本校启用课程，管理员仍返回本校全部课程（含归档）。
- `CoursePolicy.requireCourseReadRight()`：新增课程详情读权限；教师访问非本组
  课程返回 `TEACHER_NOT_IN_GROUP`。学生 / 管理员行为不变。
- `CourseApplicationServiceImpl.get()` 使用新权限规则；学生归档课程仍按
  `RESOURCE_NOT_FOUND` 隐藏。

### 前端

- `CourseListPage.vue`：移除教师「我的课程 / 全校课程」切换、顶部全校课程
  按钮和全校课程只读表格；教师只渲染本人课程卡片和创建课程卡片。
- 教师端查询不再发送 `scope`；后端即使收到 `scope=all` 也只返回本人课程。

## 3. 影响与契约

- API 路径 / DTO / 数据库表 / 迁移均未变；`GET /courses` 的教师返回范围和
  `GET /courses/{id}` 的教师权限发生变化。
- 已同步文档：
  - `docs/design/02-API与实时协议.md`（课程列表 / 详情权限）
  - `docs/design/03-M1-M2-账号组织课程设计.md`（FR-M2-02、列表形态）
  - `docs/design/09-前端设计.md`（课程页形态）
  - `docs/requirements/M2-课程操作与管理.md`（FR-M2-02）
- M10 全局搜索此前已限制教师只搜自己的课程，无需变更。
- 学生跨专业浏览 / 加入本校启用课程不受影响；管理员课程管理与归档不受影响。

## 4. 验证

| 项目 | 结果 |
|---|---|
| M2 定向测试（Gradle 容器 + PostgreSQL） | 通过 |
| 新增：教师 `scope=all` 只返回本组课程 | 通过 |
| 新增：教师读取非本组课程详情返回 403 `TEACHER_NOT_IN_GROUP`；学生 / 管理员仍可读 | 通过 |
| 前端 `npm run build` | 通过 |
| 前端 `npx vitest run` | 30 files / 199 tests 通过 |
| 真实 Demo（teacher.a1） | `GET /courses?scope=all` 返回 6 门且全部含本人；`GET /courses/<数学教学论>` 返回 403 `TEACHER_NOT_IN_GROUP`；课程页无「全校课程」入口 |

## 5. 回滚

恢复 `CourseApplicationServiceImpl.list()` 的 `scope=all` 分支和
`CourseListPage.vue` 的全校课程视图，并删除 `requireCourseReadRight` 的
教师限制。本次未改数据库，回滚无迁移风险。
