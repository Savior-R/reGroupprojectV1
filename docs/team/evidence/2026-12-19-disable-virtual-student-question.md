# 2026-12-19 关闭虚拟学生自主提问功能

## 1. 背景与决定

用户决定：**关闭虚拟学生自主提问功能**（课堂「让学生提问」/ `teacher.ask_student_question` 方向）。该功能生成的问题尚不成熟，当前不使用。

保留：

- 教师「向全班提问」`teacher.ask_class`、举手窗口、点名回答、教师发起对话与追问；
- `ClassroomStateMachine.askStudentQuestion` / `student_question` 意图、`student.question` / `student.follow_up` 事件与 `dialogue.started.initiator=student` 领域代码，供未来 A 阶段重新评估；
- 历史事件回放与 M4 统计对旧事件的解析（`EventTimeline` / `classroomReducer` 保留映射）。

## 2. 修改范围

| 位置 | 修改 | 归属 / 跨模块 |
|---|---|---|
| `frontend/src/components/classroom/ClassroomControls.vue` | 移除「让学生提问」按钮与 `askStudentQuestion` emit | 前端共享层（Score/QA；用户全项目整合授权下执行，待追认） |
| `frontend/src/views/classroom/ClassroomPage.vue` | 移除 `askStudentQuestion` 处理函数与组件绑定 | 前端 M3 课堂页（M3 / 前端共享层；用户授权） |
| `frontend/src/components/classroom/VirtualStudentCard.spec.ts` | 从控件断言移除该按钮；新增「不渲染让学生提问按钮」断言 | 前端测试（用户授权） |
| `server/src/main/java/com/shijiangtai/m3classroom/application/SessionActor.java` | `dispatch` 中对 `SessionCommand.AskStudentQuestion` 直接抛出 `DomainException(ErrorCode.FORBIDDEN, "虚拟学生自主提问功能已关闭")`；不进入状态机、不调度举手、不写事件 | M3（用户全项目整合授权下执行，待 M3 Owner 追认） |
| `server/src/test/java/com/shijiangtai/m3classroom/application/SessionActorTest.java` | 删除两条学生提问成功路径用例，新增 `askStudentQuestionIsDisabled`（返回 `FORBIDDEN`、状态保持 `lecturing`、无调度 / 无事件） | M3 测试（用户授权） |
| `server/src/test/java/com/shijiangtai/m3classroom/application/SessionActorDialogueTest.java` | 删除两条依赖「让学生提问」的 `initiator=student` 用例及测试辅助方法 | M3 测试（用户授权） |
| `docs/requirements/M3-虚拟课堂与录制.md` | 版本 V1.5（2026-12-19）；FR-M3-06 标注关闭、规则 8 / 控制条 / FR-M3-17 同步；新增决策 A32 | 需求文档（用户授权） |
| `docs/design/02-API与实时协议.md` | 版本 V2.7；`teacher.ask_student_question` 命令行标注 2026-12-19 起返回 `FORBIDDEN` | 契约文档（用户授权） |
| `docs/design/05A-M3-课堂状态机与WebSocket.md` | 版本 V1.4；按钮清单、学生提问触发规则、命令表标注关闭 | M3 设计（用户授权） |
| `docs/design/00-总体设计.md` | M3 AI 内容 / 关键流程标注虚拟学生提问方向关闭 | 架构设计（用户授权） |

未改动 `ClassroomStateMachineTest`：状态机方法 `askStudentQuestion` 仍作为未来 A 阶段预留保留，测试继续覆盖领域逻辑；用户入口与命令分发层已关闭。

## 3. 行为说明

- 课堂 / 训练复用同一 `ClassroomPage` 与 `SessionActor`，因此**课堂与训练**均不再显示「让学生提问」按钮。
- 任何客户端仍发送 `teacher.ask_student_question`（WS）时，服务端返回错误 `FORBIDDEN` / `虚拟学生自主提问功能已关闭`，且：
  - 课堂 macro state 保持 `lecturing`；
  - 不调度举手任务、不产生 `classroom.question_asked` / `student.hand_raised` / `student.question` 事件；
  - 不调用 Python 内容生成。
- 历史会话已有 `student.question` / `student.follow_up` 事件仍可回放和统计；不新增此类事件。

## 4. 验证

| 项目 | 命令 | 结果 |
|---|---|---|
| Java 定向测试 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.m3classroom.application.SessionActorTest' --tests 'com.shijiangtai.m3classroom.application.SessionActorDialogueTest' --tests 'com.shijiangtai.m3classroom.domain.classroom.ClassroomStateMachineTest' --tests 'com.shijiangtai.m3classroom.ws.WsEnvelopeTest'` | 通过（`BUILD SUCCESSFUL`，52s） |
| 后端全量回归 | `docker compose --profile test run --rm test` | **1433 tests / 0 failed / 0 errors / 6 skipped**（212 test classes，`BUILD SUCCESSFUL`，5m39s；比此前 1436 少 3 条：净删除 4 条学生提问成功路径用例、新增 1 条关闭断言） |
| 前端定向测试 | `cd frontend && npx vitest run src/components/classroom/VirtualStudentCard.spec.ts src/views/classroom/ClassroomPage.spec.ts` | 2 files / **26 tests passed** |
| 前端全量回归 | `cd frontend && npx vitest run --maxWorkers=2` | **37 files / 218 tests passed**（默认并发下 `StudentTaskDetailPage.spec.ts` 偶发 5s 超时，单独与降并发重跑均通过，与本改动无关） |
| 前端构建 | `cd frontend && npm run build` | 通过；`ClassroomPage` 产物中 `ask-student-question` 计数为 0 |
| 运行栈重建 | `bash scripts/dev.sh up --build`（清除代理环境变量后 `env -u ... bash scripts/dev.sh up` 启动 Vite） | `app` healthy（新镜像已含拒绝逻辑）、`ai` / `kafka` / `postgres` / `minio` / `redis` healthy、`eval-worker` 已加入 `eval-workers`；Vite 5173 返回 200 |

> 说明：运行栈中 `ReplayPage` 构建产物仍包含历史事件的「让学生提问」标签映射（`EventTimeline`），用于回放旧会话事件；课堂控制条产物已无该按钮。
