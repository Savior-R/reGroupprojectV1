# 全站前端按原型重建（2026-11-29）

> 授权：当前使用者为架构 owner，明确要求「按照原型重新构造前端页面；前端页面布局和样式必须按照原型严格执行；前端有的功能后端允许添加接口」。
> 范围：`frontend/**`、`docs/prototype/README.md`、`docs/design/09-前端设计.md`、`docs/team/02-进度看板.md`。
> 后端：未新增 / 修改 API、DTO、表结构或迁移；现有接口不足处使用真实字段的保守回退，不伪造数据。

## 1. 视觉基线

- `docs/prototype/assets/tokens.css`、`site.css` 原样复制到 `frontend/src/styles/prototype-tokens.css`、`prototype-site.css`，由 `frontend/src/style.css` 全局导入；页面与原型使用同一套颜色、字体、间距、圆角、阴影、按钮、表单、表格、卡片、抽屉、弹窗、舞台与响应式规则。
- 各原型页面的局部 `<style>` 抽取到 `frontend/src/styles/pages/*.css`；页面通过 `<style scoped src="...">` 引用，避免复制后漂移。
- 新增共享组件：
  - `components/common/AppIcon.vue` + `iconPaths.ts`：从 `docs/prototype/assets/site.js` 生成的同一套 24×24 图标；
  - `AppModal.vue` / `AppDrawer.vue` / `AppPagination.vue`：原型 `.modal` / `.drawer` / `.pagination` 的 Vue 封装；
  - `EmptyState` / `ErrorState` / `LoadingState` 改为原型 `.empty` / `.alert` / 加载态，不再使用 Element Plus 的视觉。
- `AppShell.vue` 改为原型 `app-header` / `brand` / `nav-link` / `account-menu` / `context-bar`：学生「课程 / 任务 / 训练 / 我的成绩」，教师「课程 / 题库 / 训练模板」，管理员「学校与组织 / 教师管理 / 课程管理」；课程详情页隐藏重复的课程上下文条，保留页面自身返回行。
- `ImmersiveLayout.vue` 改为原型 `stage-shell` / `stage-bar`，统一深色舞台、标题、状态、退出与底部进度线。

## 2. 页面清单

已按原型重做或逐页复核：

- 认证 / 公共：登录、注册、微信引导注册、账号与安全、403、404、创建学校。
- 学生：工作台、课程、课程详情、任务、课前检查、课堂、面试、回看 / 提交、AI 报告、成绩总览、课程成绩、成绩详情、训练首页、训练配置、我的模板编辑、训练记录、记录详情、训练报告。
- 教师：课程任务列表、任务编辑、任务评分、任务统计、题库、类别管理、训练模板、模板详情 / 编辑、课程创建、课程学生、老师组、课程统计。
- 管理员：学校与组织、教师管理、课程管理、管理员课程详情。
- 共享：顶部导航、账号菜单、课程上下文条、课程角色视图、空 / 错 / 加载状态、分页、抽屉、弹窗、舞台。

## 3. 已知差距

- 原型中的静态演示字段若现有 API 不提供，页面使用真实字段回退或省略：任务截止时间、课程编码（部分聚合视图）、教师课程列表的提交平均分、课程学生「待处理申请」、题库类别题目数、讲师姓名等。
- 原型中的「预览 / 导出」等演示按钮未接入真实能力时，保留按钮但不伪造成功结果；已有 API 的导出、分页、搜索、增删改、发布 / 下架、归档 / 恢复、评分 / 批量评分均保留。
- 未新增后端接口；若后续需要 100% 还原截止时间、课程级平均分等字段，再按跨模块契约补 API。
- 正式 E2E、无障碍审计、真实后端联调仍未在本轮执行。

## 4. 验证

- `cd frontend && npm run build`：通过（仅 Vite chunk >500 kB 提示）。
- `cd frontend && npx vitest run --maxWorkers=2`：24 个测试文件 / 178 条用例全部通过。
- 使用 Playwright + 模拟 API 对登录、学生工作台、任务、课前检查、课程列表 / 详情、教师课程任务 / 编辑 / 评分、学生成绩 / 课程成绩、训练首页 / 配置 / 模板编辑 / 记录、管理员课程详情、403 等页面截图核对，未发现阻断性布局问题。
- 未运行后端编译 / E2E；本机无 Java / Docker。

## 5. 说明

- 原型中的 9—11px 密集元信息按「严格执行」保留；设计文档 09 §5.2 的中文正文最小 12px 约定与原型存在冲突，已在 09 中标注以原型视觉为准，后续无障碍审计再统一评估。
- 本次工作沿用 2026-11-16 全项目整合授权；跨模块页面（M2—M7、共享前端）均为视觉 / 交互重构，未改变 API 契约与权限口径。

## 6. 验收追加修复（同日）

- **登录链路**：`authClient` 不再给 `/auth/login`、`/auth/register`、邮箱验证码、OAuth 公开接口和 `/public/*` 附加旧 Bearer token。此前 localStorage 里残留的过期 JWT 会让 Spring Security 在进入登录接口前直接返回 `401 invalid_token`，即使账号密码正确。新增两条回归测试（公开登录不带旧 token、受保护请求仍带 token）。
- **虚拟课堂结束跳转**：课堂 / 面试收到 `session.ended` 后立即跳转到 `/student/sessions/:id/review`（训练为 `/student/training/sessions/:id/review`），不再等待上传完成；已启动的上传在页面卸载后继续，ReviewPage 轮询并显示每路进度，全部完成后可提交。未正常结束而离开时仍会中止上传，避免半截录制。
- 验证：`npm run build` 通过，Vitest 24 files / 180 tests 通过；真实浏览器 + fake media 验证结束后面试页约 2 秒内进入 review，约 2 秒后两路录制均显示“已完成”，提交按钮可用，无控制台错误。

## 7. 老师组添加教师交互（同日）

- 课程老师组页移除 UUID 输入框；打开「添加教师」窗口后按姓名搜索本校同专业教师候选（`GET /courses/teacher-candidates`），点击列表项引用，底部提交所选 `account_id`。
- 候选列表过滤已在组教师；支持含历史成员时重新加入已移出教师；无候选时显示明确空态。
- 后端接口与专业交集校验不变；前端 build + Vitest 24 files / 180 tests 通过；真实教师账号验证空候选态渲染正常。
