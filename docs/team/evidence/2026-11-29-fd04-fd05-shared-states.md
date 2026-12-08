# FD-04 共享状态组件 / FD-05 基础可访问性（2026-11-29）

> 授权：用户作为架构 owner 要求继续完成需要代码实现的任务。

## FD-04

新增 `components/common/`：

- `EmptyState.vue`：统一空态（ElEmpty + 可选操作 slot，`role="status"`）；
- `ErrorState.vue`：统一错误态（ElAlert + 错误码 + 重试，`role="alert"`）；
- `LoadingState.vue`：统一加载态（spinner + 文本，`role="status" aria-live="polite"`，支持 inline）。

已接入：

- 学生工作台、学生成绩总览、课程成绩详情；
- 课程列表、课程详情、课程学生、管理员课程详情；
- 教师任务列表 / 编辑、学生任务详情；
- 训练模板编辑。

所有页面级 `ElEmpty` 已替换为 `EmptyState`（仅暗色课堂对话面板保留局部 `ElEmpty`）；
表单 / 抽屉内的错误提示继续使用 `ElAlert`（无重试语义）；抽屉 / 对话框 / 分页沿用 Element Plus 标准组件。

## FD-05

基础可访问性改进：

- AppShell 新增「跳到主要内容」skip link，`<main id="main-content" tabindex="-1">`；
- 主导航 / 课程上下文 tab 增加 `aria-current="page"`；
- 共享 Loading / Error / Empty 组件使用 live regions；
- 全局已有 `:focus-visible` 与 `prefers-reduced-motion`。
- FD-01：`style.css` 新增沉浸式舞台 / 图表 / 反色文本 token；所有 `.vue` 中的硬编码 hex 已替换为 CSS 变量（`rgba()` 透明度仍局部使用）。

正式审计结果（本机 Chromium 1254 + axe-core 4.14，WCAG 2 A/AA）：

- 路由 `/login`、`/register`、`/404`、`/403`、`/student`、`/courses`、`/student/results`：
  **0 个 axe 违规**；
- 修复：`--m1-text-secondary` 加深到 `#5f6d69`、`--m1-accent` 加深到 `#8a5f2f`，
  保证浅底 4.5:1；auth footer 链接加下划线；错误页印章去掉透明度。
- 键盘：`/student` 首次 Tab 聚焦「跳到主要内容」，Enter 后焦点进入 `main#main-content`。
- 环境说明：Chromium 缺少 `libnspr4/libnss3/libasound2`，审计时将 .deb 解压到 `/tmp/chromium-libs`
  并设置 `LD_LIBRARY_PATH`；未向仓库引入 axe 依赖。

## 验证

- `npm run build` ✅
- `vitest run --maxWorkers=2` 24 files / 178 tests ✅
- 未运行真实浏览器无障碍检查。
