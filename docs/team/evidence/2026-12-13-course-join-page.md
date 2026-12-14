# 2026-12-13 学生未加入课程独立加入页

## 1. 需求

学生通过搜索或直链访问一个尚未加入的课程时，需要与已加入课程的详情区分：
先进入课程加入页，展示课程概览与老师组，再加入；未加入前不直接看到任务 /
成绩等详情。

## 2. 改动

- 新增 `frontend/src/views/course/CourseJoinPage.vue` 与路由
  `/courses/:courseId/join`（`course-join`，仅学生）：
  - 展示课程名称、代码、简介、老师组、专业范围、学生数、结课日期、状态；
  - 提供「加入课程」与「返回课程列表」；
  - 课程已结束 / 不可加入时禁用按钮并说明原因；
  - 已加入学生访问时直接重定向课程详情。
- `CourseDetailPage.vue`：学生加载课程后若 `joined=false`，重定向到加入页，
  不再加载任务 / 成绩区块。
- `CourseListPage.vue`：学生搜索结果中未加入课程按钮改为「查看并加入」，
  跳转 `/courses/:id/join`；已加入仍直接进入详情。
- AppShell / `/search` 的课程结果仍使用后端 `url=/courses/:id`，由详情页
  的未加入重定向兜底。
- 未改后端 API / DTO / 表：复用 `GET /courses/{id}` 的 `joined` / `can_join`
  与 `POST /courses/{id}/join`。

## 3. 验证

| 项目 | 结果 |
|---|---|
| `npm run build` | 通过 |
| `npx vitest run` | 31 files / 202 tests 通过 |
| `CourseJoinPage.spec.ts` | 展示概览、点击加入调用 `joinCourse` 并进入详情；已加入直接回详情 |
| `router.spec.ts` | `/courses/course-1/join` 解析为 `course-join` |
| 真实 Demo（student.a01） | `/courses/<数学教学论>/join` 显示概览且不含“当前课程任务”；点击「加入课程」跳转详情，详情出现任务区块；验证后已退出课程恢复原状 |

## 4. 回滚

删除加入页与路由，恢复课程详情对未加入学生的直接访问，并把搜索结果按钮
改回直接进入详情。
