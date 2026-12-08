# M3B 课堂对话 UI：轮次分组 / 低置信提示 / 回放过滤（2026-11-29）

> 授权：用户作为架构 owner 要求继续实现未完成任务。
> 范围：M3 `session_texts` 轮次字段、课堂对话面板、低置信提示、回放时间线、测试与文档。

## 1. 后端：文本轮次字段

- 迁移 `V22__m3_session_text_dialogue_turn.sql`：
  - `m3_classroom.session_texts` 新增 `dialogue_id uuid`、`turn_no integer`；
  - 索引 `(session_id, dialogue_id, turn_no, at_ms)`。
- `SessionText` / `SessionTextView` 增加 `dialogueId` / `turn`；旧构造重载保留，避免破坏既有测试。
- `SessionActor` 在 ASR / 学生提问 / 学生回答 / 追问写入时携带当前 `dialogue_id` 与 `round`；非对话文本为 null。
- `SessionTextEntity` / `SessionTextStoreAdapter` / `ReplayQueryServiceImpl` / `GET /sessions/{id}/texts` 同步。

## 2. 前端

- `DialoguePanel`：
  - 按 `dialogue_id` 分组，组头显示“对话 · 第 N 轮 · #短 ID”；
  - 每行显示轮次标签；无对话 id 的 ASR 单行保持独立；
  - 轮次顺序按 `at_ms` 排序，保留教师 ASR + `teacher.reply` 去重语义（reply 只引用 text_id）。
- 课堂页低置信提示：`question_suggested` 置信度存在且不在对话中时，右侧显示“识别到可能的提问（x%）”，提示点击底部提问按钮确认，不自动执行。
- reducer：`question_asked` / `qa_ended` 清除 `questionSuggestedConfidence`。
- 回放 `EventTimeline`：过滤 `teacher.intent_classified` 记录型调试事件，并按 `payload.dialogue_id` 将连续事件分组显示「对话 · #短 ID」；不改变事件的拉取 / 完整性。
- 课堂页 dev-only 意图调试卡：显示 `teacher.intent_classified` 的主意图、置信度、候选标签、模型版本与学生名；生产构建不显示。
- 虚拟学生卡片：`student.hand_raised` 事件新增 `reason=question`，举手态显示「举手 · 想问问题」；状态仍只来自服务端事件。
- 测试：
  - `DialoguePanel.spec` 覆盖轮次组头；
  - `classroomReducer.spec` 覆盖提示置信度清除；
  - `ReplayPlayer.spec` 覆盖 `intent_classified` 不出现在时间线。

## 3. 验证

- 后端 `compileJava` / `compileTestJava` ✅；
- M3 `application.*Test`、`contract.*Test`、`domain.task.*Test` 342 tests ✅（真实 PostgreSQL 未用于该组）；
- 前端 `npm run build` ✅；`vitest run --maxWorkers=2` 24 files / 178 tests ✅。
- 未运行：Playwright E2E、完整 M3 IT。

## 4. 仍未完成

- TD-F-09 E2E、TD-F-10 正式无障碍审计。
