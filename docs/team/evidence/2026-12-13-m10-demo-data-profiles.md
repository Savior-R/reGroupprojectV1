# 2026-12-13 M10 demo 数据档位与单机内存收敛

## 1. 背景

demo 库曾包含 10,000,008 门课程（其中 10,000,000 条 `DEMO-DEEP-*`
深分页合成数据），ES 索引约 2.7 GB；单机同时跑 app / PostgreSQL / ES 时内存和
查询耗时都过高。用户明确表示：现在只需要 demo 级数据，不需要很多。

## 2. 当前处理

- `shijiangtai_demo` 重建为标准 demo seed：4 门课程、4 个任务、0 条
  `DEMO-DEEP-*` 合成课程（88 KB 课程表）。
- ES data volume 重建，heap 降为 `-Xms512m -Xmx512m`；索引从 4 门课程 /
  4 个任务 / 6 个题库 / 2 个模板 / 6 份报告重新生成，ES `course_v1` 仅 4 篇文档。
- PostgreSQL 增加可调内存参数，默认 demo 低占用：
  `shared_buffers=128MB`、`work_mem=8MB`、`maintenance_work_mem=64MB`。

## 3. 新增按需数据档位

- `scripts/search-demo.sh`：

| 档位 | 合成课程 | ES heap |
|---|---:|---|
| `tiny` | 1,000 | 512 MB |
| `small` | 10,000 | 512 MB |
| `medium` | 100,000 | 1 GB |
| `large` | 1,000,000 | 1.5 GB |
| `10m` | 10,000,000 | 2 GB |
| `clean` | 0 | 512 MB |
| `status` | 查看当前合成课程 / ES 文档量 | — |

- 切换档位时先按批删除 `code LIKE 'DEMO-DEEP-%'` 的旧合成课程（保留真实课程），
  再写入目标数量；app 健康时调用
  `POST /internal/search/reindex?type=course&cleanup=true` 重建课程索引并清理
  旧物理索引。
- 新增 `scripts/sql/m10_clean_deep_courses.sql`；`InternalSearchController`
  的 reindex 增加 `cleanup` 参数。
- `seed-deep-search.sh` / Compose `deep-search-seed` 默认条数从 10,000,000
  改为 10,000；1000 万改为显式档位。

## 4. 验证

| 项目 | 结果 |
|---|---|
| `./scripts/search-demo.sh clean` | 通过：0 条合成课程；course 索引重建 4 篇 |
| `./scripts/search-demo.sh status` | 合成 0 / 总数 4 / ES course_v1 4 |
| 学生 `GET /courses?scope=joined` | 200，约 0.3 s |
| 学生 ES 搜索 `语文` | 200，2 条课程，约 0.36 s（对比 10M 时 1.5—3 s） |
| 容器内存 | ES 约 1.06 GB RSS（512 MB heap）、PostgreSQL 约 48 MB、app 约 548 MB |
| 前端 `npx vitest run` | 30 files / 199 tests 通过 |
| 后端 M10 定向测试 | 通过 |

## 5. 边界

- `clean` 只删除 `DEMO-DEEP-*` 合成课程，不动真实 demo / 手工课程；但若执行
  `dev.sh reset-demo --yes` 会恢复标准 demo seed（本次为降低数据量执行过）。
- 10M 档仍保留，用于显式深分页性能测试；单机 8 GB 不建议使用。
