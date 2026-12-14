# 2026-12-13 学生任务详情隐藏虚拟学生

## 1. 需求

用户要求：任务详细界面不需要展示虚拟学生。

## 2. 改动

`frontend/src/views/task/StudentTaskDetailPage.vue`：

- 移除任务说明侧栏中的「虚拟学生 N 名」元信息；
- 移除虚拟学生姓名 chip 列表；
- 「本次流程」中试讲步骤文案由「虚拟学生互动」改为「课堂试讲」；
- 删除不再使用的 `.brief__students` 样式。

教师任务详情（已发布 / 已关闭的只读态）同样不展示虚拟学生：

- `TeacherTaskEditorPage.vue` 只在新建 / 可编辑态渲染虚拟学生编辑器；
- 只读详情隐藏「虚拟学生」标题、紧凑列表、摘要行与发布检查项；
- 删除 `task-editor.css` 中不再使用的 `.student-compact` / `.student-row` 样式。

未改后端 API / DTO：学生任务详情接口仍按 05C §6.5 返回虚拟学生姓名 /
头像，页面只不再展示；新建任务的虚拟学生配置与课堂内的虚拟学生仍保留。

## 3. 验证

| 项目 | 结果 |
|---|---|
| `npm run build` | 通过 |
| `npx vitest run` | 30 files / 199 tests 通过 |
| `StudentTaskDetailPage.spec.ts` | 断言不再出现「虚拟学生」「小明」「小红」 |
| 教师只读详情 | 源码检查：虚拟学生编辑器仅在 `!readOnly` 时渲染 |

## 4. 回滚

恢复 `StudentTaskDetailPage.vue` 的虚拟学生元信息、chip 列表与流程文案，
并把测试断言改回 `toContain`。
