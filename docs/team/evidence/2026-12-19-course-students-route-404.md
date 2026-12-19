# 2026-12-19 修复课程学生管理入口 404 + 空课程学生页

## 1. 问题

测试无在课学生课程时，从课程任务页右侧「学生管理」或课程上下文 tab「学生」进入学生页会落到前端 404：
链接使用 `/teacher/courses/:courseId/students`，而实际注册的页面路由是 `/courses/:courseId/students`。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `frontend/src/views/course/course.routes.ts` | 保留 `/courses/:courseId/students` 作为 `course-students` 规范路由；新增 `/teacher/courses/:courseId/students` 重定向到规范路由，兼容旧链接 / 原型路径 |
| `frontend/src/layouts/AppShell.vue` | 管理员 / 教师课程上下文 tab「学生」改为 `/courses/:courseId/students` |
| `frontend/src/views/task/TeacherTaskListPage.vue` | 侧栏快捷入口「学生管理」改为 `/courses/:courseId/students` |
| `frontend/src/views/course/CourseStudentsPage.vue` | 课程无学生时显示专用空态：标题“暂无在课学生”、说明添加方式与自助加入方式，并为教师提供「添加学生」按钮 |
| `frontend/src/app/router.spec.ts` | 增加旧 `/teacher/courses/:courseId/students` 重定向路由存在断言 |
| `docs/design/09-前端设计.md`、`docs/design/03-M1-M2-账号组织课程设计.md` | 路由表与重定向说明同步为规范 `/courses/:courseId/students`、旧 `/teacher/courses/:courseId/students` 重定向 |

## 3. 验证

| 项目 | 命令 | 结果 |
|---|---|---|
| 路由测试 | `cd frontend && npx vitest run src/app/router.spec.ts --maxWorkers=2` | 通过（1 file / 15 tests） |
| 前端构建 | `cd frontend && npm run build` | 通过（`vue-tsc -b` + `vite build`） |

> Vite 开发服务热更新即可生效；若使用 Nginx 打包模式需重新执行 `bash scripts/dev.sh up --nginx --build`。
