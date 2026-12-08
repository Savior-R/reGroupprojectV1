# M10 关键词高亮 + 深分页 + 10M 演示数据（2026-12-06）

> 授权：当前使用者为架构 Owner（兼 M10 临时 Owner），明确要求「添加搜索结果匹配关键词高亮 / 使用深分页搜索 / demo 数据库引入一千万条随机生成课程」。
> 范围：M10 后端搜索 / 索引重建、前端搜索结果页、demo 数据生成、Compose / 文档。
> 状态：编码完成；真实 ES / Kafka / 10M 容器级验证未执行（本机 Docker / PostgreSQL 不可用）。

## 1. 关键词高亮

- `ElasticsearchSearchIndex` 的 highlight 增加 `require_field_match=false`，使拼音子字段（`title.pinyin`）与精确标题（`title.keyword`）命中也能在原文 `title` / `description` / `body` 上返回 `<em>` 片段。
- 前端继续使用 `escapeHtml` → `<mark>` 的安全渲染（`frontend/src/utils/highlight.ts`）；搜索结果页与 AppShell 下拉均复用。
- ES 适配新增 `JSON_UTF8` / `NDJSON_UTF8` 显式字符集，避免 `StringHttpMessageConverter` 默认 ISO-8859-1 把中文标题写成 `?`（由新增 bulk 单测暴露并修复）。

## 2. 深分页

- 前 10,000 条（`m10.search.max-result-window`）保留 `page/size` 的 `from + size` 分页。
- 更深的页返回 `next_cursor`；客户端回传 `cursor`，后端使用 `search_after`，不读取被跳过的文档。
- 排序固定为 `_score desc`、`updated_at desc`、`id asc`；`id` 作为 `search_after` 的确定性 tiebreaker。
- `SearchCursor` / `SearchCursorCodec`：base64url JSON，绑定查询词 / 类型 / size / 账号 / 学校 / 角色指纹；跨查询、跨账号复用返回 400。
- 多类型结果按类型分别保存 `search_after` 与总数；已耗尽的类型在后续游标页跳过，计数仍使用游标中保存的总数。
- 前端：`AppPagination` 增加可选 `maxPage`；搜索页前 1,000 页（size=10）使用页码与“跳至页”，结果超过 10,000 条可一键“直达深分页起点（第 1000 页）”；之后切换“上一页 / 下一页”游标；深页 URL 携带 `cursor`，刷新可继续。

## 3. 全量重建 / 10M 性能

- 新增 `SearchDocumentRepository.findBatch`（课程表使用 keyset SQL 批量组装，避免每行一次查询）。
- 新增 `SearchIndexPort.upsertBatchInto` / `upsertBatch`；`ElasticsearchSearchIndex` 使用 `_bulk`（每批 500 条）写入物理重建索引。
- Compose `search-indexer` 默认 `M10_INDEXER_PAGE_SIZE=1000`；10M 课程不再逐行 HTTP / SQL。
- `connect-init` 支持 `M10_DEBEZIUM_SNAPSHOT_MODE=no_data`，避免 10M 数据在 Connector snapshot 与 indexer 全量重建中重复处理。

## 4. Demo 10M 课程

- 新增 `scripts/sql/m10_deep_courses.sql`：PL/pgSQL 按 `generate_series` 批次生成，默认 1000 万条；id / 名称 / 编码由序号确定性生成，`ON CONFLICT DO NOTHING` 可重复执行；每批 `COMMIT` 控制事务大小。
- 新增 `scripts/seed-deep-search.sh`：检查 `shijiangtai_demo` 后执行 SQL，默认 `10,000,000` 条，可传条数 / `M10_DEMO_COURSE_BATCH_SIZE`。
- Compose 新增 `deep-search` profile 的 `deep-search-seed` 服务。
- 合成课程统一包含「深分页演示课程」，用于检索到 1000 万条并验证 `search_after`；不生成 `course_teachers` / `course_majors`，控制 demo 体积。

## 5. 文档

- `docs/design/18-M10-全局搜索.md` V0.3：高亮、排序 tiebreaker、深分页 API、批量重建、10M demo、测试矩阵、实现章节。
- `docs/design/02-API与实时协议.md` V2.4：`/api/v1/search` 增加 `cursor` / `has_more` / `next_cursor`。
- `docs/requirements/M10-全局搜索.md` V0.2：新增 FR-M10-08 高亮与深分页。
- `infra/search/README.md`、`scripts/README.md`、`docs/team/02-进度看板.md` 同步。

## 6. 验证

| 项 | 命令 / 环境 | 结果 |
|---|---|---|
| 后端编译 | Windows JDK 21 `javac` 编译全部非 Kafka 主源码 + 全部测试源码（Gradle / Docker 本轮不可用） | 通过 |
| 后端 M10 UT | 手动 JUnit launcher（Windows JDK 21，编译 `m10search` 变更类 + 测试） | 29 tests passed（权限策略 5、查询编排 9、游标 3、索引器 7、ES 适配 5） |
| 前端全量 Vitest | `npx vitest run` | 28 files / 194 tests passed |
| 前端构建 | `npm run build` | 通过 |
| 后端 IT | `M10SearchDocumentIT` | 未运行：本机 PostgreSQL / Docker 不可用；新增 `findBatch` 断言已编译 |
| 真实 ES / Kafka / Connect | Compose `search` profile | 未运行：本机 Docker 不可用 |
| 10M demo | `scripts/seed-deep-search.sh` | 未执行：需要 demo PostgreSQL + 磁盘 / 时间；SQL 已静态检查 |

## 7. 风险与后续

- 深分页不支持任意跳页；UI 在 result window 后使用游标“上一页 / 下一页”。若产品要求任意深页跳转，需要额外的 checkpoint / 服务端游标缓存，成本较高。
- 10M 首次索引耗时与 ES heap / 磁盘强相关；建议 `M10_ES_JAVA_OPTS=-Xms2g -Xmx2g`，重建完成后 `M10_INDEXER_REINDEX_ON_START=false`。
- `AppPagination` 属前端共享组件（Score/QA Owner），本次为搜索页增加可选 `maxPage`，需 Score/QA 追认。
- 共享路径 `docker-compose.yml`、`application.yml`、`SearchController` 等按架构 Owner 授权修改；Foundation / Score-QA 评审仍待追认。
