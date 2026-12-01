# 学生学习工作台 `/student`（2026-11-29）

> 授权：用户作为架构 owner 要求继续实现未完成任务。
> 范围：前端 `student/StudentHomePage.vue`、路由 / `homeFor`、AppShell 导航、文档与看板。

## 1. 页面

`/student` 由原重定向改为独立工作台（FD-03），组合现有接口，不新增后端 API：

- 下一件事：`GET /student/tasks` 中第一个 `assigned + published` 任务，进入任务说明 / 课前检查；
- 课程进度：按 `course_id` 聚合任务数与已提交数；
- 最近反馈：`GET /student/results` 最近 4 条，状态 / 最终分 / 详情；
- 能力画像：已完成提交的 `/submissions/{id}/result` 维度平均；
- 本周训练：`GET /training/records` 最近记录按周一 00:00 过滤；
- 快捷入口：任务 / 训练 / 成绩 / 课程。

## 2. 路由与导航

- `/student` 路由 `student-home`，学生角色，AppShell 布局；
- `homeFor(student)` 改为 `/student`；登录后落到工作台；
- AppShell 学生导航新增「工作台」，并对 `/student` 做精确高亮（避免在任务 / 训练页误高亮）。

## 3. 验证

- `npm run build` ✅；
- `vitest run --maxWorkers=2` 24 files / 178 tests ✅（新增 `/student` 路由断言；工作台本身由 build/类型检查覆盖）；
- 未运行 E2E / 真实浏览器验收。

## 4. 备注

- 页面只读；开始任务仍走任务详情页的设备检查门禁。
- 工作台不新增后端接口；训练记录接口失败不影响任务 / 成绩区域展示。
- 本周训练按本地时区周一起算；训练记录只取最近 50 条，更多记录以后可补分页。
