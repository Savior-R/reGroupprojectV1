# 前端路由 ↔ 原型页面逐页对齐（2026-11-29）

> 授权：用户要求检查前端路由是否导航到按原型实现的页面，不符合的按原型制作。

## 1. 路由检查结论

- 路由表没有指向已删除 / 占位组件的死路由；所有规范路由都能解析到实际页面。
- 保留的兼容重定向：`/question-bank`、`/teacher/training-templates`、
  `/teacher/evaluations/:id`、`/admin/courses`、`/courses/:id/students`、`/training/records/:id/report`。
- 路由正确不等于页面视觉已按原型实现；本轮开始逐页对照 `docs/prototype/*.html`。

## 2. 本轮已按原型重做

| 路由 | 组件 | 原型 | 处理 |
|---|---|---|---|
| `/login` | `LoginView.vue` | `login.html` | 深绿封面 + WELCOME BACK + tabs-line + 演示账号快捷登录 |
| `/register` | `RegisterView.vue` | `register.html` | 顶部品牌栏 + 注册摘要侧栏 + 01/02/03 分节 + 步骤条 |
| `/student/tasks` | `StudentTasksPage.vue` | `student-tasks.html` | 任务 tabs/计数、卡片网格、成绩/报告、开始前清单、训练建议 |
| `/courses` | `CourseListPage.vue` | `courses.html` | 学生课程卡片 / 教师工作台 / 管理员表格、发现课程、`?role=` 视图 |
| `/courses/:id` | `CourseDetailPage.vue` | `course-detail.html` | 深绿课程封面、进度统计条、任务 tabs + 行、课程信息 / 老师组 / 我的成绩侧栏 |
| 全局 | `AppShell.vue` | 公共导航 | 品牌印章 + 中英文名、朱砂下划线当前项、64px 顶栏 |

## 3. 路由与原型对照状态

| 路由 | 状态 | 下一步 |
|---|---|---|
| `/login`、`/register`、`/student/tasks`、`/courses`、`/courses/:id` | ✅ 已按原型 | — |
| `/student` | ◐ 工作台结构已有，视觉未完全对齐 | 下一批 |
| `/student/tasks/:id` | ◐ 功能完整，未按原型课前检查页排版 | 下一批 |
| `/teacher/courses/:id/tasks`、`/tasks/new|:id` | ◐ 功能完整，列表 / 布局 B 待按原型细化 | 后续 |
| `/teacher/courses/:id/students` | ◐ 功能完整，未按原型三栏 / 抽屉排版 | 后续 |
| `/teacher/courses/:id/tasks/:id/grading`、`/stats` | ◐ M7 自定义样式 | 后续 |
| `/teacher/question-bank`、`/categories` | ✅ M5 已按原型落地 | 复核 |
| `/teacher/training/**`、`/student/training/**` | ✅ M6 已按原型落地 | 复核 |
| `/student/sessions/**/classroom|interview|review` | ◐ M3 舞台功能完整，逐页视觉复核 | 后续 |
| `/student/results`、`/student/results/courses/:id` | ◐ M7 自定义列表 / 课程成绩 | 后续 |
| `/evaluations/:id/report`、`/submissions/:id/report` | ◐ M4 报告组件 | 后续 |
| `/admin/org`、`/admin/teachers` | ◐ M1 近期原型落地，逐页复核 | 复核 |
| `/admin/courses/:id` | ✅ 已按原型管理员课程详情 | — |
| `/courses/new` | ✅ 已按原型建课页 | — |
| `/403`、`/404` | ✅ 原型错误页风格 | — |

## 4. 验证

- 登录 / 注册 / 学生任务页截图与原型结构对齐。
- `npm run build` ✅；Vitest 178 tests ✅。
- 后端 / AI 仍运行；本轮只改前端。

## 5. 说明

- 原型中的静态演示数据（课程进度、截止时间、训练建议）在真实页面中用现有接口可得字段替代；
  没有接口的数据不伪造，显示为空态或通用说明。
- 课程列表 / 详情已把 `/student/tasks`、`/student/results` 聚合成原型卡片
  （进度、下一任务、成绩、老师组）；教师 / 管理员视图保留任务 / 评分 / 归档入口。
