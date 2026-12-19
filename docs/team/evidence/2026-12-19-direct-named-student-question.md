# 2026-12-19 向指定学生提问直接回答 + 学生提问关闭文案修正

## 1. 现象与原因

- 课堂中教师说“林小雨回答我，……谁更好喝？”时，规则识别 `ask_student`（姓名唯一匹配）只写 `teacher.intent_classified`；讲解态语音提问走 Python 分类→通用 `classroom.question_asked` 举手窗口，所有学生举手，需再手动点名。若 30 秒窗口超时后再点名学生（“林小雨请回答我”），讲解态忽略 `call_on`，导致该学生不回答。
- 虚拟学生举手卡片将内部 `hand_raise_reason=question` 显示为「想问问题」，与“学生提问已关闭”混淆（实际未触发 `student.question`）。
- 控制条「点名回答」原先仅在 `qa.waiting_hands` 可用，教师无法直接对选中学生提问。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `server/src/main/java/com/shijiangtai/m3classroom/domain/classroom/ClassroomStateMachine.java` | 新增 `askNamedStudent(now)`：讲解态直接点名提问以 `source=voice` 进入 `qa.waiting_hands`（并刷新语音提问冷却） |
| `server/src/main/java/com/shijiangtai/m3classroom/application/SessionActor.java` | 讲解态教师语音命中 `ask_student` / `call_on` 且姓名唯一、置信度 ≥ 0.85 → 直接 `askNamedStudent` + `handleCallOn`，生成首条 `student.answer`，不调度举手窗口；`handleCallOn` 支持讲解态直接点名（先进入 QA 再 call_on）；`waiting_hands` 同样接受唯一姓名的 `ask_student` 点名。仍不生成 `student.question` |
| `frontend/src/components/classroom/ClassroomControls.vue` | 「点名回答」在讲解态选中学生后即可用（QA 中仍仅 `waiting_hands` 可用），补充 title 提示 |
| `frontend/src/components/classroom/VirtualStudentCard.vue` | 举手原因文案由「想问问题」改为「举手回答」 |
| `frontend/src/components/classroom/VirtualStudentCard.spec.ts` | 更新文案与讲解态直接 call-on 测试 |
| `server/src/test/java/com/shijiangtai/m3classroom/application/SessionActorDialogueTest.java` | 新增 3 条测试：语音向指定学生提问直接回答（无举手窗口、无 `student.question`）、讲解态语音 `call_on` 直接回答、讲解态手动 `call_on` 直接回答 |
| `docs/requirements/M3-虚拟课堂与录制.md`、`docs/design/05A-M3-课堂状态机与WebSocket.md`、`docs/README.md` | 规则 / FR-M3-05 / FR-M3-07 / 验收 / 事件说明同步；M3 需求 V1.8、05A V1.5；明确学生提问保持关闭、举手卡片显示「举手回答」、直接点名立即回答 |

## 3. 验证

| 项目 | 命令 | 结果 |
|---|---|---|
| 后端定向 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.m3classroom.application.SessionActorDialogueTest' --tests 'com.shijiangtai.m3classroom.application.SessionActorPerceptionTest' --tests 'com.shijiangtai.m3classroom.application.SessionActorTest' --tests 'com.shijiangtai.m3classroom.domain.classroom.ClassroomStateMachineTest'` | 通过（`BUILD SUCCESSFUL`，54s） |
| 前端定向 | `cd frontend && npx vitest run src/components/classroom/VirtualStudentCard.spec.ts src/views/classroom/ClassroomPage.spec.ts --maxWorkers=2` | 通过（2 files / 26 tests） |
| 运行环境 | 重建并重启 `shijiangtai-app-1`（search-lite + demo override） | 健康 `UP` |

> 说明：本次属于 M3B 课堂行为与前端控制条改动，按全项目整合授权执行，待 M3 Owner 追认。Vite 前端热更新已生效；Nginx 打包模式需重新执行 `bash scripts/dev.sh up --nginx --build`。
