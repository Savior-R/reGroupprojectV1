# 2026-12-13 教师端课程页面恢复原型实现

## 1. 问题

2026-12-08 合并 `feat/m2-course` 时，M2 课程前端采用了 `origin/main` 的
Element Plus 版本（`c721feb`），覆盖了本仓库已有的原型实现（`edc057a`，
「全站前端按原型重建」）。运行中的教师端 `/courses`、`/courses/new`、
`/courses/:courseId`、`/courses/:courseId/students` 与
`docs/prototype/courses.html?role=teacher`、`teacher-course-create.html`、
`course-detail.html?role=teacher`、`teacher-course-students.html` 的版式、
信息层级与操作区不一致。

## 2. 范围与处理

恢复以下教师端页面为原型实现（来源 `edc057a`），保留 2026-12-08 之后的
产品意图：

- `frontend/src/views/course/CourseListPage.vue`
- `frontend/src/views/course/CourseCreatePage.vue`
- `frontend/src/views/course/CourseDetailPage.vue`
- `frontend/src/views/course/CourseStudentsPage.vue`

重新应用的产品意图：

1. 跨专业选课文案：建课页「专业范围用于课程分类与教师校验，学生可跨专业加入」，
   学生页「添加只显示本校学生；学生可跨专业加入」，课程发现「仅显示本校且
   启用中的课程；学生可跨专业加入」。
2. M9 消息入口：课程详情老师组为其他教师显示「消息」；学生名单为在课学生
   显示「消息」，均跳转 `/messages?peer=<account_id>`，排除当前账号。
3. `CourseCreatePage.spec.ts` 按恢复后的原型页面重写：校验分节渲染、跨专业
   文案、专业选择后确认创建并提交 `teacher_ids` 契约。

未修改：`AdminCourseDetailPage.vue`（管理员端不在本次教师端范围）、
`course.routes.ts`（保留 `/courses/:courseId/students` canonical 与管理员
课程路由）、后端 API / DTO / 错误码 / 表 / 迁移。

## 3. 验证

| 项目 | 结果 |
|---|---|
| 前端 `npm run build` | 通过 |
| 前端 `npx vitest run` | 30 files / 199 tests 通过 |
| Playwright 真实登录（teacher.a1）截图 | `/courses`、`/courses/new`、`/courses/:id`、`/courses/:id/students` 与对应原型版式一致 |
| 消息入口 | 课程详情 `teacher.a2`、学生名单 `student.a01` 显示「消息」；当前账号不显示 |
| 后端 | 未重启、未改代码；使用运行中的 8090 服务验证真实数据 |

## 4. 归属与授权

- 页面归属：M2 课程（Course/Question Owner）；共享路由未改。
- 执行依据：用户 2026-11-16 全项目整合授权；本次用户明确要求修改教师端页面。
- 跨模块契约：无 API / DTO / 错误码 / WebSocket / 表 / 迁移变更。

## 5. 建课专业范围按账号专业过滤

现象：`/courses/new` 的专业范围始终显示本校全部启用专业（demo 学校为
「汉语言文学」「数学与应用数学」两个），即使登录教师只被分配了其中一个。

原因：页面只调用 `GET /public/schools/{schoolId}/majors` 获取全校专业，
没有使用 `GET /auth/me` 返回的 `teacher.majors`；而 M2
`CourseApplicationServiceImpl.validateMajorsForCreate` 会校验所选专业必须
全部属于创建者本人专业，导致教师可以选到必然返回
`COURSE_MAJOR_MISMATCH`（所选专业超出本人专业范围）的专业。

修复：`CourseCreatePage.loadMajors` 同时请求全校启用专业与 `/auth/me`，
按 `teacher.majors` 求交集渲染可选项；非教师账号显示「只有教师账号可以创建
课程」，教师未配置专业时提示联系管理员在教师管理中设置。专业范围仍是真实
接口数据，不再出现超出本人范围的可选值。

验证：`teacher.a1` 只显示「汉语言文学」；`teacher.a2` 显示
「数学与应用数学」「汉语言文学」；前端 build + Vitest 199 tests 通过。

## 6. 回滚

单文件级回滚：`git checkout 056a658 -- frontend/src/views/course/{CourseListPage,CourseCreatePage,CourseDetailPage,CourseStudentsPage}.vue`
（恢复 Element Plus 版本），并同步恢复对应测试。
