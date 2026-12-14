# 2026-12-13 虚拟课堂舞台与侧栏布局

## 1. 需求

- 师范生的录屏（共享屏幕）需要充满容器，不保留舞台卡片周围 / 画面内黑边；
- 虚拟学生与 ASR 实时识别不再用 tab 切换，改为上下两块同时展示。

## 2. 改动

`frontend/src/views/classroom/ClassroomPage.vue`：

- 移除 `asideTab` 状态与「虚拟学生 / 课堂对话」tab；
- 侧栏改为纵向两段：
  - 上：虚拟学生（标题 + 数量，卡片列表可滚动）；
  - 下：实时识别 · 课堂对话（`DialoguePanel`，含实时转写与意图提示）；
- 两段使用 `classroom-aside__stack` 网格，按 0.9 / 1.1 分配高度，均随侧栏拉伸；
- 意图提示 / dev 调试保留在对话段内。

`frontend/src/styles/pages/classroom.css`：

- `.room-screen` 从固定 16:9 卡片改为 `position: absolute; inset: 0`，铺满
  `.stage-panel--stage`；
- 保留圆角与标签、摄像头画中画、课堂字幕的叠层。

`frontend/src/components/classroom/ScreenShare.vue`：

- 共享画面 `object-fit: cover`，按容器铺满；源比例不一致时裁切而不是留黑边。

`frontend/src/views/classroom/InterviewPage.vue`：

- `classroom.css` 从 `<style src>` 改为脚本 `import`，避免同一 CSS 被
  ClassroomPage / InterviewPage 以不同 style 索引引用时触发 vite:vue
  `getSrcDescriptor` 缓存冲突（`Cannot read properties of undefined (reading 'scoped')`）。

## 3. 验证

| 项目 | 结果 |
|---|---|
| `npm run build` | 通过 |
| `npx vitest run ClassroomPage.spec.ts DialoguePanel.spec.ts` | 20 tests 通过 |
| 布局 | 舞台画面绝对铺满；侧栏上下两段同时渲染，无 tab |

未做真实摄像头 / 屏幕共享的浏览器截图验证（需要手动开始一次课堂）；
组件与样式构建通过，逻辑未改。
