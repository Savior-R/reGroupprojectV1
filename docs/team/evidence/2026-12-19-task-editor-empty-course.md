# 2026-12-19 创建任务表单体验优化 + 无在课学生允许建任务

## 1. 目标

- 优化创建 / 编辑任务页的任务模式 tab 样式与键盘可访问性；
- 优化填表校验错误提示：字段内联、顶部汇总定位、后端错误可读化；
- 允许教师在课程暂无在课学生时创建并发布任务（分配名单为空）。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `server/src/main/java/com/shijiangtai/m3classroom/domain/task/TaskPublishPolicy.java` | 移除 `TASK_NO_STUDENTS` 校验与 `activeStudents` 参数；优化字段错误文案（课题 / 教材版本 / 时长 / 虚拟学生 / 权重 / 参考材料） |
| `server/src/main/java/com/shijiangtai/m3classroom/application/TaskPublishServiceImpl.java` | 适配 `validateForPublish` 签名；0 名学生时仍发布任务，分配名单为空（事件 `assignedCount=0`） |
| `frontend/src/views/task/TeacherTaskEditorPage.vue` | 任务模式改为胶囊式 tab（图标 + 说明 + 选中勾选，支持左右方向键切换 / roving tabindex）；表单校验错误字段内联展示、顶部错误汇总可点击定位、聚焦首个错误；`ApiError` 按错误码 / 字段映射为可读中文提示且不暴露机器错误码；发布确认与发布设置区提示 0 名在课学生时分配名单为空；摘要增加在课学生数 |
| `frontend/src/styles/pages/task-editor.css` | 新 tab 样式、错误汇总 / 内联错误 / 非法区块 / 题库加载重试样式，移动端自适应 |
| `frontend/src/views/task/TeacherTaskEditorPage.spec.ts` | 新增 4 条前端测试：tab 切换与键盘、校验错误内联与清除、0 名学生发布确认、后端 `WEIGHT_SUM_INVALID` 映射 |
| `server/src/test/java/com/shijiangtai/m3classroom/domain/task/TaskPublishPolicyTest.java` | `draftWithZeroStudentsIsAllowed`；适配校验方法签名 |
| `server/src/test/java/com/shijiangtai/m3classroom/application/TaskPublishServiceTest.java` | `zeroStudentsPublishesTaskWithEmptyAssignments`：任务发布 / 快照 / 0 分配 / 事件 assignedCount=0 |
| `server/src/test/java/com/shijiangtai/m3classroom/persistence/TaskPublishPersistenceIT.java` | 真实 PostgreSQL 下 0 名学生发布成功且分配名单为空 |
| `docs/requirements/M3-虚拟课堂与录制.md`、`docs/design/02-API与实时协议.md`、`docs/design/05C-M3-任务配置与结构化面试.md`、`docs/design/10-测试与验收.md`、`docs/implementation/04-M3-实现设计.md`、`docs/README.md` | 规则 / 校验清单 / 发布事务 / 页面交互 / 测试边界同步：0 名在课学生允许创建发布，分配名单为空；后续加入学生不自动纳入，无试讲记录时编辑保存可重建名单；`TASK_NO_STUDENTS` 保留为历史错误码不再返回；同步 0 学生与表单错误提示说明 |

## 3. 验证

| 项目 | 命令 | 结果 |
|---|---|---|
| 后端定向 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.m3classroom.domain.task.TaskPublishPolicyTest' --tests 'com.shijiangtai.m3classroom.application.TaskPublishServiceTest' --tests 'com.shijiangtai.m3classroom.persistence.TaskPublishPersistenceIT' --tests 'com.shijiangtai.m3classroom.api.TaskControllerIT'` | 通过（`BUILD SUCCESSFUL`，1m14s） |
| 前端构建 | `cd frontend && npm run build` | 通过（`vue-tsc -b` + `vite build`） |
| 前端定向 | `cd frontend && npx vitest run src/views/task/TeacherTaskEditorPage.spec.ts --maxWorkers=2` | 通过（1 file / 4 tests） |

> 说明：本任务以用户明确指令「优化创建任务的 tab 样式, 优化填表错误的提示信息, 课程任务无学生也能创建」及补充「老师在课程创建任务时, 课程无学生也能创建」执行；涉及 M3A 后端 / 前端与契约文档，经全项目整合授权修改，待 M3 Owner 追认。全量前端 / 后端回归本轮未重跑（用户中断全量前端测试），前端构建与后端定向测试已覆盖本次改动。
