# 前端路由契约与原型对齐（2026-11-29）

> 授权：用户当前为架构 owner，明确要求「更改路由 / 文档契约对齐，并开始修改前端页面符合原型」。
> 范围：`frontend/**`、`docs/design/03`、`docs/design/07`、`docs/design/09`、`docs/team/02`。
> 未改后端 API / DTO / 表结构 / 迁移。

## 1. 路由契约

| 设计路径 | 实现 |
|---|---|
| `/courses/new` | 新增 `CourseCreatePage.vue`，教师独立建课页 |
| `/admin/courses/:courseId` | 新增 `AdminCourseDetailPage.vue`，管理员概览 / 学生 / 老师组 |
| `/teacher/courses/:courseId/students` | 设为规范路径；旧 `/courses/:courseId/students` 重定向 |
| `/student/results/courses/:courseId` | 新增 `StudentCourseResultsPage.vue` |
| `/admin/courses` | 保留重定向到共享 `/courses` 管理员视图 |
| `/student/results/:submissionId` | 保留为单条成绩详情（设计路由表中未列，作为下钻页） |

- `/student` 仍按既有决策重定向 `/student/tasks`；FD-03 学生工作台仍为原型提案，未落地。
- 未新增后端接口；M7 课程聚合通过 `GET /student/tasks` 的 `task_id → course_id` 映射完成，符合 07 §11.6「不新增 API / DTO」。

## 2. 前端页面

- M2-F-01：独立建课页（基本信息、专业范围、老师组 owner、课程预览 / sticky 摘要、确认）。创建者自动加入老师组，其他教师创建后在老师组页添加（03 §4.2 既有契约）。
- M2-F-02：教师课程学生页新增「成绩」抽屉；按课程任务逐个读取 M7 `grading-submissions` 汇总该生任务级 AI / 教师 / 最终分。
- M2-F-03：管理员课程详情；概览 / 学生 / 老师组三个 tab，只读名单 + 成员管理入口，不含任务 / 评分 / 报告 / 统计。
- M2-F-05：课程详情补「当前任务 / 我的成绩 / 课程任务」区块；学生用任务与成绩映射，教师用 `listCourseTasks`。
- M3A-F-01：教师任务列表增加全部 / 已发布 / 已关闭计数按钮。
- M3A-F-02：任务编辑器改为布局 B：左侧分节，右侧 sticky 任务摘要与发布检查。
- M3B-F-05：学生任务详情增加课前检查卡片（摄像头 / 麦克风、共享窗口），保留原面试提示与开始门禁。
- M7-F-01：学生成绩总览改为按课程卡片聚合（平均 / AI 平均 / 教师平均 / 最高 / 完成数 / 最近任务 / 能力画像）。
- M7-F-02：课程成绩详情页（课程统计卡、任务分数表、课程能力画像、教师评语、报告 / 回放入口；无课程切换条）。
- FD-02：AppShell 新增 320px 账号抽屉（学校 / 邮箱 / 学生班级专业 / 教师专业 / 账号安全 / 退出）与带 `courseId` 路由的课程上下文条。
- FD-06：`docs/prototype/README.md` 新增逐页实现状态表（✅ / ◐ / ⬜）并链接本证据。
- 看板 §9 状态按现有模块行与代码同步：M1 / M3B-F-01—03 / M3C / M4 / M5 / M6（F-01—03、F-05）/ M7-F-03—05 标为 ✅；保留 M2-F-04、M3A-F-03、M3B-F-04、M6-F-04、FD-01 / FD-03 / FD-04 / FD-05 / FD-06 为 ◐ 或 ⬜。
- 顶部主导航仍按角色派生，尚未迁移到 `meta.nav` 声明式配置。

## 3. 已知未完成

- M3A-F-03 训练模板引用窗口：已在同日第二批后端契约中完成，见 [2026-11-29-m3a-m6-template-prefill](2026-11-29-m3a-m6-template-prefill.md)。
- M6-F-04 模板详情「关联任务」区块：已在同日第二批后端契约中完成，见 [2026-11-29-m3a-m6-template-prefill](2026-11-29-m3a-m6-template-prefill.md)。
- M2-F-04 `?role=` 预选：实际按登录角色渲染，未实现原型对比用的 query 预选；真实应用不应允许 query 覆盖角色。
- 建课页未包含原型中的课程简介 / 课程编码与「创建时添加老师」：`POST /courses` 当前只接受名称 / 专业 / 结束时间，创建者自动成为老师；其余教师创建后在老师组页添加。未擅自扩展 M2 API。
- 管理员课程详情未包含原型中的「元数据变更」日志：当前无课程审计查询接口。
- M7 课程详情 AI / 教师 / 维度统计依赖已完成行的 `submission detail`，最多取前 200 条；更大规模需要后续聚合 API。
- FD-03 学生工作台、FD-05 可访问性审计、FD-06 原型↔路由对照清单仍未完成。
- E2E-01—06 仍未开始；本次未运行 Playwright（需独立 PostgreSQL + 后端）。

## 4. 验证

- `cd frontend && npm run build`（`vue-tsc -b && vite build`）通过；仅 Vite chunk >500 kB 提示。
- `npx vitest run`：24 个测试文件 / 176 条用例全部通过（新增 `studentResults.spec.ts` 覆盖课程聚合 / 过滤 / 统计 / 维度平均，`router.spec.ts` 覆盖新增路由）。
- 未运行后端编译（本机无 Java）与 Playwright E2E。
