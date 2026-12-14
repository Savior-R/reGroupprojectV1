# 2026-12-13 学生「我的课程」与 ES 课程搜索

## 1. 问题

学生 `/courses` 此前调用 `GET /courses` 拉取本校全部启用课程并按 `created_at`
分页。demo 库包含 10,000,008 门深分页课程时：

- 第一页通常是合成课程，学生自己的课程不在其中，表现为“看不到自己的课程”；
- 关键字搜索走 `ILIKE` 扫描全校课程，响应很慢；
- 页面把“已加入”和“发现”混在同一份全量分页结果里。

## 2. 改动

### 后端

- `GET /courses?scope=joined`：学生只返回 `course_students.status='active'`
  且属于当前账号的课程；`CourseSearchCriteria` 新增 `joinedStudentId`，
  SQL 使用 `EXISTS` 过滤。
- V26 迁移新增 `m2_course.course_students (student_account_id, status)` 索引。
- 默认 `GET /courses`（不传 scope）仍返回本校启用课程，供其他客户端 / 发现场景。
- 教师 / 管理员列表行为不变。

### 前端

- `CourseListPage.vue` 学生端：
  - 初始加载只请求 `scope=joined`，展示「我的课程」卡片 + 任务进度；
  - 搜索框回车 / 点击搜索时调用 M10 `GET /api/v1/search?type=course`，
    使用 ES 返回的分组结果；不在关键字路径上回退 DB `ILIKE`；
  - 搜索结果单独展示，带「已加入 / 进入课程 / 加入课程」状态；
  - 加入 / 退出后刷新本人课程与当前搜索结果；
  - 本人课程最多取前 100 门，避免一次拉取过多。
- 全局搜索接口、权限和 DTO 未改。

## 3. 验证

| 项目 | 结果 |
|---|---|
| M2 定向测试（含 `scope=joined` 用例） | 通过 |
| 前端 `npm run build` | 通过 |
| 前端 `npx vitest run` | 30 files / 199 tests 通过 |
| 真实 Demo（student.a01）`GET /courses?scope=joined` | 200，2 门本人课程，重复请求 35—154 ms |
| 真实 Demo ES 搜索（10M 合成课程） | `type=course` 200；首次约 15.7 s（冷启动），后续 `语文` 2.98 s、`数学` 1.56 s、`教学论` 2.14 s |
| 页面验证 | 学生页初始 2 张本人课程卡片；搜索“语文”出现 ES 搜索结果，本人课程仍保留 |

10M 合成数据的 ES 响应时间受 `track_total_hits` 与全量匹配影响；正常规模数据应显著更快。
后续若需进一步压缩，可把学生课程页搜索限制在 `title + body` 字段并降低 total 统计精度，
但会改变 M10 搜索字段契约，本次未改。

## 4. 回滚

前端恢复 `load()` 学生分支直接查询全校课程；后端删除 `scope=joined` 分支与
V26 索引迁移。未改表结构字段，回滚无数据风险。
