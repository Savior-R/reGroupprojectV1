# M3A 任务预填 / M6 关联任务后端契约与前端落地（2026-11-29）

> 授权：用户作为架构 owner 明确要求「修改后端接口，来适配前端，完成剩余任务」。
> 范围：M3A 任务配置、M6 训练模板、前端任务编辑器 / 模板详情、共享错误码、迁移版本冲突与文档。
> 未新增业务表迁移：`m3_classroom.tasks.source_training_template_id` 已在 V16 存在。

## 0. 迁移版本冲突修复

合并分支持续存在两个 `V18`：`V18__m1_security_events_permission.sql` 与
`V18__m6_personal_template_followup.sql`。Flyway 在 `shijiangtai_test` 上直接报
`Found more than one migration with version 18`，任何全新库迁移都会失败。

- 保留 M1 权限种子为 `V18`（QA 报告与已执行记录按 V18 记录）；
- 将 M6 follow-up 重命名为 `V19__m6_personal_template_followup.sql`；
- 更新看板与 2026-11-27 M5/M6 证据中的 V18 引用；
- `shijiangtai_test` 当前历史停在 V17，重命名后 Flyway 正常应用 V18 / V19。
- 已应用过旧 `V18__m6_personal_template_followup.sql` 的本地库需要 `flyway repair` 或重建；
  已应用 M1 `V18` 的本地库保留 V18，Flyway 会自动补 V19。

## 1. M3A：从教师训练模板预填任务

### 后端

- 新增消费方端口 `m3classroom.application.port.TrainingTemplateQueryPort`：
  - `findTaskConfig(teacherId, courseId, templateId)`；
  - 返回课题、教材版本、推荐 / 最长时长、权重、虚拟学生、参考材料元数据与字节。
- M6 提供 `TrainingTemplateQueryAdapter`：
  - 仅本人、`owner_role=teacher`、`status=active`、同校课程可用；
  - 模板不存在 / 非本人 / 已删除 / 跨校返回空，M3 映射 `TASK_TEMPLATE_INVALID`（422）；
  - 模板材料对象读取失败抛 `TASK_TEMPLATE_MATERIAL_COPY_FAILED`（502）。
- `CreateTaskRequest` / `CreateTaskCommand` 增加可选 `sourceTrainingTemplateId`；`TaskRequestMapper` 透传。
- `TaskPublishServiceImpl.createAndPublish`：
  - 来源模板仅允许 `mode=free`；
  - 请求体已传字段优先，缺失字段回填模板（课题 / 教材 / 时长 / 权重 / 虚拟学生）；
  - 无上传材料时，`ReferenceMaterialFactory.copyFromTemplate` 将模板对象复制到
    `materials/{school_id}/{course_id}/{task_id}/{material_id}.{ext}`；
  - 任务写入 `source_training_template_id`，创建后不再读取模板；
  - 失败整体回滚，不留下任务或材料。
- `Task` 领域对象 / `TaskEntity` / `TaskRepositoryAdapter` 增加来源字段；旧 `create` / `rehydrate`
  重载保留，测试调用不变。
- 共享错误码新增 `TASK_TEMPLATE_INVALID`（422）、`TASK_TEMPLATE_MATERIAL_COPY_FAILED`（502）。

### 前端

- `TeacherTaskEditorPage` 基本信息卡新增「从训练模板预填」：
  - 独立窗口列出本人 active 教师模板，支持按名称 / 课题搜索；
  - 选择后调用既有 `GET /training/my-templates/{id}/task-config` 带入课题、教材、时长、权重、虚拟学生；
  - 显示来源模板与「创建时复制参考材料」提示，可清除来源；
  - 切换非 `free` 模式自动清除来源；
  - 创建 payload 带 `source_training_template_id`。
- `TaskWritePayload` 增加 `source_training_template_id`。

## 2. M6：模板详情「关联任务」

- `SourceTaskPort` 增加 `findLinkedTasks(templateId)`；`SourceTaskJdbcAdapter` 按
  `m3_classroom.tasks.source_training_template_id` 联表 M2 课程查询。
- `TrainingTemplateDetailView` 增加只读 `linked_tasks`：
  `task_id / course_id / course_name / topic / status / published_at / created_at`。
- 前端 `TrainingTemplateDetail` 增加 `linked_tasks`；教师模板详情页新增「关联任务」卡，
  可进入任务详情，并提示任务创建后与模板解耦。

## 3. 验证

- 后端（本地下载 JDK 21 + Gradle 8.14.3，工作副本 `/tmp/server-build`，避免仓库内 root 所有的旧 `build/`）：
  - `gradle compileJava` → BUILD SUCCESSFUL；
  - `gradle compileTestJava` → BUILD SUCCESSFUL；
  - `TaskPublishServiceTest`（含新增模板预填 / 模板不可用 2 条）通过；
  - `TaskRequestMapperTest`、其余 `*Task*Test`、`ArchitectureTest` 通过；
  - `TrainingTemplateQueryAdapterTest`（新增）通过；
  - `M6ModuleSmokeTest` 通过；
  - `TaskRepositoryIT` 在 `shijiangtai_test`（真实 PostgreSQL）通过，含新增
    `persistsSourceTrainingTemplateId`，验证 `source_training_template_id` 持久化与 V18/V19 迁移。
- 迁移检查：`ls db/migration | awk -F__ '{print $1}' | sort | uniq -d` 为空。
- 前端：
  - `npm run build`（`vue-tsc -b && vite build`）通过；
  - `npx vitest run`：24 个测试文件 / 176 条用例全部通过。
- 未运行：PostgreSQL / Redis / MinIO 集成测试、完整全量后端测试、Playwright E2E。
  `server/build/` 内部分旧资源文件属 root，仓库目录直接执行 Gradle 会因无法删除而失败；
  本次使用 `/tmp/server-build` 副本验证，未改仓库权限。

## 4. 已知限制

- 来源模板仅支持 `free` 模式；教师在 UI 切换模式会清除来源，后端也会拒绝 `source + 非 free`。
- 请求体字段优先于模板；模板材料只在无上传文件时复制，上传文件覆盖模板材料。
- `linked_tasks` 包含已发布 / 已关闭 / 已删除任务，用于追溯；已删除任务仍可看到状态但不可进入课堂。
- M3 的 `createPrepared` 内部测试入口只记录来源 ID，不执行材料复制；公共创建接口才走完整预填。
