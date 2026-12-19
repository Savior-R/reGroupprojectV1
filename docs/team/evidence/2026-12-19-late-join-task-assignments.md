# 2026-12-19 后加入课程学生自动获得已发布任务

## 1. 目标

课程已有已发布任务时，后加入课程的学生（教师 / 管理员按班级或按账号添加、学生自行加入）也应能看到并完成任务，不再因发布时未生成 `task_assignments` 而看不到。

## 2. 规则

- 发布任务：仍按当时课程在课学生生成 `task_assignments`（允许 0 行）。
- 后加入学生：加入课程时自动分配该课程当前 `published` 状态的任务；`closed` / `deleted` 任务不补分配。
- 幂等：`task_assignments` 唯一约束 + `INSERT ... ON CONFLICT DO NOTHING`，重复加入 / 重复同步不重复创建。
- 历史数据：V29 为已加入课程的在课学生回填当前 `published` 任务的分配。

## 3. 改动

| 文件 | 改动 |
|---|---|
| `server/src/main/java/com/shijiangtai/m2course/domain/CourseStudentsJoinedEvent.java` | 新增 M2 集成事件：课程 ID + 新增学生账号列表 |
| `server/src/main/java/com/shijiangtai/m2course/application/CourseMembershipServiceImpl.java` | `addStudentsByClass` / `addStudentByAccount` / `join` 成功后事务提交后发布 `CourseStudentsJoinedEvent` |
| `server/src/main/java/com/shijiangtai/m3classroom/application/TaskAssignmentSyncService.java` | 新服务：`REQUIRES_NEW` 事务内为事件中当前在课学生幂等分配课程 `published` 任务，班级快照取学生当前 `class_id` |
| `server/src/main/java/com/shijiangtai/m3classroom/application/CourseStudentJoinedListener.java` | `@EventListener` 消费 `CourseStudentsJoinedEvent`，失败仅记录日志，不影响已提交的加入操作 |
| `server/src/main/java/com/shijiangtai/m3classroom/domain/task/TaskAssignmentRepository.java`、`infrastructure/persistence/jpa/TaskAssignmentRepositoryAdapter.java` | 新增 `insertIfAbsent`（PostgreSQL `ON CONFLICT DO NOTHING`） |
| `server/src/main/resources/db/migration/V29__m3_backfill_late_student_assignments.sql` | 回填历史：为已加入课程的在课学生在当前 `published` 任务上补 `task_assignments` |
| `frontend/src/views/task/TeacherTaskEditorPage.vue`、`TeacherTaskEditorPage.spec.ts` | 无学生课程发布确认 / 发布设置文案改为“后续学生加入课程时会自动获得该任务” |
| `docs/requirements/M3-虚拟课堂与录制.md`、`docs/design/05C-*`、`07-*`、`01-*`、`12-*`、`docs/implementation/04-*`、`docs/README.md` | 规则 / 发布事务 / M7 名单 / 数据模型 / 迁移清单 / 实现说明同步；M3 需求 V1.7、05C V0.9、implementation/04 V0.6 |
| 测试 | 新增 `TaskAssignmentSyncServiceTest`（3 tests）；`TaskPublishPersistenceIT` 增加真实 PostgreSQL 后加入学生分配 + 幂等用例并清理临时数据 |

## 4. 验证

| 项目 | 命令 / 场景 | 结果 |
|---|---|---|
| 后端定向 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.m3classroom.application.TaskAssignmentSyncServiceTest' --tests 'com.shijiangtai.m3classroom.application.TaskQueryServiceTest' --tests 'com.shijiangtai.m3classroom.application.TaskPublishServiceTest' --tests 'com.shijiangtai.m3classroom.persistence.TaskPublishPersistenceIT' --tests 'com.shijiangtai.m2course.api.CourseControllerIT'` | 通过（`BUILD SUCCESSFUL`） |
| 前端定向 | `cd frontend && npx vitest run src/views/task/TeacherTaskEditorPage.spec.ts --maxWorkers=2` | 通过（4 tests） |
| V29 迁移（demo） | 重建 app 重启，Flyway 应用 `V29 - m3 backfill late student assignments` | `Successfully applied 1 migration ... now at version v29` |
| 历史回填 | demo 课程 `01a28d5d-0407-79dd-82aa-631b373f4d05` 的两条 published 任务 | 分配数由 `0 / 5` 变为 `6 / 6` |
| 学生可见 | `student.a01`（后加入）`GET /api/v1/student/tasks` | 返回两条课程任务（`01a28d77` / `01a28d71`） |
| 实时加入事件 | 临时调用 `POST /api/v1/courses/{id}/students/account` 加入 `student.a02`，验证后清理临时关系 | 日志 `task_assignments_synced ... students=1 tasks=2 created=2`；两条任务分配数各 +1；清理后恢复 |
| 搜索索引 | `POST /internal/search/reindex?type=task` | 6 docs 重建成功 |

> app 已重建并重启（`docker,demo` + `search-lite` 模式），当前健康。全量后端 / 前端回归本轮未重跑；上述定向测试与真实 demo 链路已覆盖本次改动。跨模块改动经全项目整合授权执行，待 M3 / M2 Owner 追认。
