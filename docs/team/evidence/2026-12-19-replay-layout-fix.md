# 2026-12-19 回放页布局样式修复

## 1. 问题

- 回放进度条右侧存在与进度条抢剩余的 `.spacer`（同为 `flex: 1`），进度条无法铺满控制栏剩余宽度；
- `.replay-screen` 使用 `width: calc(100% - 44px)`、`max-width: 1040px`、`aspect-ratio: 16/9`、`max-height: calc(100% - 28px)`，在宽屏 / 高屏容器中四周留白，录制画面未填满舞台容器。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `frontend/src/components/replay/ReplayControls.vue` | 移除 `.spacer`；`replay-controls__seek` 设 `flex: 1 1 200px; width: 100%; min-width: 160px`，时间文本与右侧控件 `flex: none`，进度条铺满剩余宽度 |
| `frontend/src/styles/pages/review.css` | `.replay-screen` 改为 `width/height: 100%`、`flex: 1 1 auto`，移除 `max-width / aspect-ratio / max-height / 边框`；`.replay-stage` 对齐改为 stretch |
| `frontend/src/components/replay/ReplayPlayer.vue` | `.replay-player` 增补 `width/height: 100%`；舞台 `min-height: 0; flex: 1 1 auto`，让录制屏幕随容器铺满高度（视频自身仍 `object-fit: contain` 保持画面比例） |

## 3. 验证

| 项目 | 命令 | 结果 |
|---|---|---|
| 回放相关测试 | `cd frontend && npx vitest run src/components/replay/ReplayPlayer.spec.ts src/views/replay/ReplayPage.spec.ts src/views/replay/ReviewPage.spec.ts --maxWorkers=2` | 通过（3 files / 21 tests） |
| 前端构建 | `cd frontend && npm run build` | 通过 |

> Vite 开发模式热更新即可生效；如使用 Nginx 打包模式需重新执行 `bash scripts/dev.sh up --nginx --build`。证据本次属于 M3C 回放前端样式，经全项目整合授权修改，待 Media/Training Owner 追认。

## 4. 补充：音量条覆盖全屏按钮

- 原因：音量控件 `<label>` 复用了 `.icon-btn`（固定 36px 宽、inline-grid），内部 70px 的音量 `input[type=range]` 溢出并覆盖右侧全屏按钮。
- 修复：Volume 控件去掉 `icon-btn` 类，改为 `display: inline-flex; width: auto; gap: 6px`，图标固定 15px，音量滑块固定 76px、`flex: none`，不再溢出覆盖相邻控件。
- 验证：`npx vitest run src/components/replay/ReplayPlayer.spec.ts src/views/replay/ReviewPage.spec.ts --maxWorkers=2`（18 tests 通过）、`npm run build` 通过。
