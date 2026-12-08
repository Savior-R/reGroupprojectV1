# M10 全局搜索实现（2026-12-05）

> 授权：当前使用者为架构 Owner（兼 M10 临时 Owner），明确要求「开始实现 M10」。
> 范围：M10 后端搜索 API、权限策略、ES 索引 / 全量重建、Debezium + Kafka indexer、前端导航搜索栏 / 结果页、Compose search profile。
> 状态：P0 编码落地并通过模块 UT / 文档组装 IT / 前端测试；真实 ES + Kafka + Connect 容器联调与 E2E 未执行。

## 1. 后端

- `server/src/main/java/com/shijiangtai/m10search/`
  - `api/SearchController`：`GET /api/v1/search?q=&type=&page=&size=`，返回分组 / 计数 / 高亮 / `took_ms`。
  - `api/InternalSearchController`：`POST /internal/search/reindex?type=`，内部令牌保护；全量或单类型重建。
  - `application/SearchPermissionPolicy`：学生 / 教师 / 多角色 scope；所有过滤条件由服务端生成，客户端不能传权限字段。
  - `application/SearchApplicationService`：按角色允许的对象类型逐索引查询；空查询返回空结果；不读 PostgreSQL。
  - `application/index/SearchIndexerService`：CDC 事件按源表重建文档；课程老师组 / 课程专业 / 任务分配 / 题目类别 / 训练记录变更会联动重建相关文档。
  - `infrastructure/elasticsearch/ElasticsearchSearchIndex`：ES 8 HTTP 适配；稳定别名 `*_v1`，重建写新物理索引后原子切别名；高亮解析。
  - `infrastructure/persistence/JdbcSearchDocumentRepository`：只读组装课程 / 任务 / 报告 / 题库 / 模板文档，字段严格按 M10 §3 允许列表。
  - `infrastructure/kafka/SearchCdcListener`：消费 `shijiangtai.(m2_course|m3_classroom|m4_eval|m5_question|m6_training).*`；3 次重试后写 `<source-topic>.dlq`，不阻塞后续文档。
  - `infrastructure/kafka/SearchIndexBootstrapRunner`：先建别名 / 可选全量重建，再启动 Kafka listener，避免重建窗口内 CDC 事件写入旧索引。
- `shared/infrastructure/security/SecurityConfig`：内部安全链新增 `/internal/search/**`。
- `V24__m10_search_permission.sql`：`search:use` 仅授予 student / teacher；管理员无权限（API 403）。
- 无 PostgreSQL 业务表变更；ES / Kafka 数据可重建。

## 2. 前端

- `frontend/src/api/search.ts`：搜索 API 客户端与 snake_case 类型。
- `frontend/src/stores/search.ts`：最近搜索（localStorage，最多 8 条）、按角色热门搜索；不缓存结果。
- `frontend/src/utils/highlight.ts`：先转义再只把 `<em>` 转成 `<mark>`，防止索引内容注入 HTML。
- `frontend/src/views/search/SearchPage.vue`：`/search` 结果页；类型筛选、分组、计数、分页、空 / 错 / 加载态、最近 / 热门、管理员停用提示。
- `frontend/src/layouts/AppShell.vue`：学生 / 教师显示导航搜索栏；`Ctrl/Cmd K`、`/` 聚焦、`Esc` 关闭、下拉分组、类型筛选、最近 / 热门、查看全部；管理员不渲染入口。
- `frontend/src/app/router.ts`：新增 `/search` 路由；管理员直接访问时页面显示停用提示，API 仍由后端 403。
- `frontend/src/styles/pages/search.css`：结果页样式；导航下拉样式在 `AppShell.vue` scoped style 中。

## 3. 基础设施

- `infra/search/elasticsearch/Dockerfile`：ES 8.15.3 + analysis-ik + analysis-pinyin；同义词词典随镜像挂载。
- `infra/search/elasticsearch/config/analysis/education-synonyms.txt`：试讲 / 结构化面试 / 教案 / 课堂同义词。
- `infra/search/connect/postgres-connector.json`：Debezium PostgreSQL Connector；`snapshot.mode=initial`、`publication.autocreate.mode=filtered`、JSON Converter 无 schema；`column.exclude.list` 排除答案要点、材料 / 场景配置、评测错误信息、报告 issue 正文等。
- `infra/search/connect/register.py`：按 `POSTGRES_DB` / 凭据注册或更新 Connector。
- `docker-compose.yml`：
  - PostgreSQL 开启 `wal_level=logical`；
  - `search` profile：ES、Kafka KRaft、Kafka Connect、Connector 注册、独立 `search-indexer` 容器；
  - app 增加 `M10_ELASTICSEARCH_URL`；demo overlay 将 indexer / connector 指向 `shijiangtai_demo`。
- `infra/search/README.md`：启动、重建、版本覆盖说明。

## 4. 契约 / 文档

- `docs/design/02-API与实时协议.md`：内部接口表新增 `POST /internal/search/reindex`。
- `docs/design/18-M10-全局搜索.md`：V0.2；开放问题落定（报告正文取 issues、无 Schema Registry、DLQ、内部重建）并新增实现落地章节。
- `docs/team/02-进度看板.md`：M10 行、测试行、变更记录同步。

## 5. 验证

| 项 | 命令 / 方式 | 结果 |
|---|---|---|
| 后端编译 + M10 UT | `gradle test --tests 'com.shijiangtai.m10search.application.*' --tests 'com.shijiangtai.m10search.infrastructure.elasticsearch.*'`（Gradle 8.14.3 / JDK 21 容器） | 22 tests 通过；ES HTTP mock 覆盖 snake_case source / 高亮 / alias 切换 / delete 404 |
| 文档组装 PostgreSQL IT | `gradle test --tests 'com.shijiangtai.m10search.M10SearchDocumentIT'`（`shijiangtai_test`） | 1 test 通过 |
| 前端构建 | `npm run build`（vue-tsc + vite） | 通过 |
| 前端测试 | `npx vitest run` | 28 files / 194 tests 通过 |
| Compose 配置 | `docker compose -f docker-compose.yml -f scripts/compose.demo.yml --profile search config` | 通过 |
| ES 插件 URL | `curl -I https://get.infini.cloud/elasticsearch/analysis-ik/8.15.3` 等 | 200 / zip |
| 真实 ES / Kafka / Connect 联调 | 未执行（本机未拉取 ES / Kafka / Connect 镜像） | 待补 |
| E2E / 索引延迟 | 未执行 | 待补 |

## 6. 未验证 / 风险

- 真实 ES 容器 + IK / pinyin 插件启动、mapping 创建、查询高亮未在容器内验证；插件安装依赖 `get.infini.cloud` 网络。
- Debezium Connector 与 PostgreSQL 18 的兼容性、初始 snapshot、CDC 增量、DLQ 重放未联调。
- 前端搜索栏 / 结果页未做真实浏览器 + 真实 ES 的 Playwright E2E；仅 Vitest + 构建通过。
- 全量重建期间的手动重建接口仍可能与 CDC 事件存在最终一致窗口；启动重建已通过 listener 延迟启动规避。
- 报告正文 v1 取 `m4_eval.issues.evidence` + `suggestion`；M4 若后续提供维度评语快照需扩展字段并确认契约。
