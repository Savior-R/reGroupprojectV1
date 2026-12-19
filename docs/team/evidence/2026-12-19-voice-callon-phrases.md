# 2026-12-19 举手后语音点名识别补充（「林小雨来回答」等）

## 1. 现象

课堂中教师向全班提问后，虚拟学生举手；教师继续说「林小雨来回答」/「林小雨来回答。」时，`teacher.intent_classified` 仍是 `other`，没有触发 `teacher.call_on` 与学生回答。另外「虚拟学生举手后不会自动回答」是当前 P0 路线：举手只进入 `qa.waiting_hands`，需要教师点名；自动选人回答属于 FR-M3-13（A 阶段，尚未实现）。

## 2. 改动

- `RuleBasedTeacherIntentClassifier.CALL_ON_PHRASES` 补充自然说法：`来回答 / 回答一下 / 回答我 / 来答 / 来答一下 / 来说说 / 来读 / 来讲解`，使「林小雨来回答」「林小雨回答一下」「林小雨回答我」等在姓名唯一匹配时识别为 `call_on`（>= 0.9）。
- `waiting_hands` 中原有 `call_on` / 唯一姓名 `ask_student` 处理不变；讲解态中直接姓名提问会走上一轮已实现的直接点名回答路径。
- 新增 `RuleBasedTeacherIntentClassifierTest.callOnRecognizesNaturalAnswerPhrases` 与 `SessionActorDialogueTest.voiceNaturalCallOnInWaitingHandsStartsDialogue` 测试。

## 3. 验证

| 项目 | 命令 | 结果 |
|---|---|---|
| 后端定向 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.m3classroom.domain.classroom.RuleBasedTeacherIntentClassifierTest' --tests 'com.shijiangtai.m3classroom.application.SessionActorDialogueTest'` | 通过（`BUILD SUCCESSFUL`） |
| 运行环境 | app 重建并重启 | 健康 |

> 说明：ASR 需正确识别学生姓名；如「林小雨」被识别成「明小雨」，姓名槽位无法匹配，不会误点名。无举手自动回答仍需实现 FR-M3-13。
