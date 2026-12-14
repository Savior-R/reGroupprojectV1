#!/usr/bin/env bash
# =============================================================================
# M10 深分页 demo 数据：向 shijiangtai_demo 批量写入合成课程。
#
# 用法：
#   ./scripts/seed-deep-search.sh                 # 默认 10,000 条（demo 级）
#   ./scripts/seed-deep-search.sh 10000000        # 显式生成 1000 万条（需大内存）
#   M10_DEMO_COURSE_BATCH_SIZE=50000 ./scripts/seed-deep-search.sh
#   ./scripts/search-demo.sh small|medium|large|10m  # 推荐：按档位清理+生成+重建
#
# 前置：
#   ./scripts/dev.sh up                          # demo 数据库已由 Flyway 建好
#
# 说明：
#   - 脚本只写 PostgreSQL；search-indexer 启动时会全量重建到 ES。
#   - 重复执行安全：id / 名称 / 编码由序号确定性生成，ON CONFLICT 跳过。
#   - 1000 万条约占用数 GB 磁盘，首次索引耗时较长；可先用较小 count 验证。
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COUNT="${1:-${M10_DEMO_COURSE_COUNT:-10000}}"
BATCH_SIZE="${M10_DEMO_COURSE_BATCH_SIZE:-100000}"

if ! [[ "$COUNT" =~ ^[0-9]+$ ]] || [ "$COUNT" -le 0 ]; then
  echo "错误：课程数量必须是正整数，收到：$COUNT" >&2
  exit 1
fi

if ! [[ "$BATCH_SIZE" =~ ^[0-9]+$ ]] || [ "$BATCH_SIZE" -le 0 ]; then
  echo "错误：M10_DEMO_COURSE_BATCH_SIZE 必须是正整数" >&2
  exit 1
fi

compose() {
  local files=(-f "$ROOT/docker-compose.yml" -f "$ROOT/scripts/compose.demo.yml")
  if [ -f "$ROOT/docker-compose.override.yml" ]; then
    files+=(-f "$ROOT/docker-compose.override.yml")
  fi
  docker compose "${files[@]}" "$@"
}

compose up -d --wait postgres

if ! compose exec -T postgres psql -U shijiangtai -d postgres -tAc \
  "SELECT 1 FROM pg_database WHERE datname = 'shijiangtai_demo'" | grep -qx 1; then
  echo "错误：shijiangtai_demo 不存在。请先执行 ./scripts/dev.sh up 或 ./scripts/dev.sh reset-demo --yes" >&2
  exit 1
fi

echo "开始生成 ${COUNT} 条合成课程（batch=${BATCH_SIZE}）..."
started="$(date +%s)"
compose exec -T postgres psql \
  -U shijiangtai \
  -d shijiangtai_demo \
  -v ON_ERROR_STOP=1 \
  -v "count=${COUNT}" \
  -v "batch_size=${BATCH_SIZE}" \
  -f - < "$ROOT/scripts/sql/m10_deep_courses.sql"
finished="$(date +%s)"
echo "完成：${COUNT} 条合成课程，耗时 $((finished - started)) 秒。"

cat <<'EOF'

接下来让 search-indexer 重建索引（首次或数据变更后）：
  docker compose -f docker-compose.yml -f scripts/compose.demo.yml \
    --profile search up -d elasticsearch kafka connect connect-init search-indexer

若 indexer 已在运行，可调用内部重建接口：
  curl -X POST -H "X-Internal-Token: $M1_INTERNAL_TOKEN" \
    http://localhost:8090/internal/search/reindex?type=course

10M 数据建议：
  - ES heap 至少 2 GB：M10_ES_JAVA_OPTS="-Xms2g -Xmx2g"
  - 避免 Connector 重复 snapshot：M10_DEBEZIUM_SNAPSHOT_MODE=no_data
  - 重建完成后把 M10_INDEXER_REINDEX_ON_START 设为 false，避免重启重跑。
EOF
