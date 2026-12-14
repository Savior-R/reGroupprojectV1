#!/usr/bin/env bash
# =============================================================================
# M10 搜索 demo 数据档位：按需选择 PostgreSQL / Elasticsearch 的数据量。
#
# 用法：
#   ./scripts/search-demo.sh tiny      # 1,000 条，ES 512 MB
#   ./scripts/search-demo.sh small     # 10,000 条，ES 512 MB
#   ./scripts/search-demo.sh medium    # 100,000 条，ES 1 GB
#   ./scripts/search-demo.sh large     # 1,000,000 条，ES 1.5 GB
#   ./scripts/search-demo.sh 10m       # 10,000,000 条，ES 2 GB（默认不做，显式选择）
#   ./scripts/search-demo.sh clean     # 删除所有 DEMO-DEEP-* 合成课程
#   ./scripts/search-demo.sh status    # 查看当前合成课程 / ES 文档量
#
# 说明：
#   - 每次切换档位都会先按批删除旧合成课程，再写入目标数量；
#   - 只删除 code 以 DEMO-DEEP- 开头的课程，不动真实课程；
#   - 若 app 正在运行，会自动触发 course 索引重建并清理旧物理索引；
#   - ES 未运行时按档位 heap 启动；已在运行时不会擅自重建，会打印调堆命令。
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BATCH_SIZE="${M10_DEMO_COURSE_BATCH_SIZE:-50000}"

compose() {
  local files=(-f "$ROOT/docker-compose.yml" -f "$ROOT/scripts/compose.demo.yml")
  if [ -f "$ROOT/docker-compose.override.yml" ]; then
    files+=(-f "$ROOT/docker-compose.override.yml")
  fi
  docker compose "${files[@]}" "$@"
}

die() { echo "错误：$*" >&2; exit 1; }

usage() {
  sed -n '2,22p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
}

preset() {
  case "$1" in
    tiny)   COUNT=1000;       HEAP="-Xms512m -Xmx512m" ;;
    small)  COUNT=10000;      HEAP="-Xms512m -Xmx512m" ;;
    medium) COUNT=100000;     HEAP="-Xms1g -Xmx1g" ;;
    large)  COUNT=1000000;    HEAP="-Xms1536m -Xmx1536m" ;;
    10m)    COUNT=10000000;   HEAP="-Xms2g -Xmx2g" ;;
    clean)  COUNT=0;          HEAP="-Xms512m -Xmx512m" ;;
    status) COUNT=-1;         HEAP="" ;;
    *) die "未知档位：$1（可用 tiny / small / medium / large / 10m / clean / status）" ;;
  esac
}

db_count() {
  compose exec -T postgres psql -U shijiangtai -d shijiangtai_demo -tAc \
    "$1" | tr -d '[:space:]'
}

ensure_demo_db() {
  compose up -d --wait postgres >/dev/null
  if ! compose exec -T postgres psql -U shijiangtai -d postgres -tAc \
    "SELECT 1 FROM pg_database WHERE datname = 'shijiangtai_demo'" | grep -qx 1; then
    die "shijiangtai_demo 不存在，请先执行 ./scripts/dev.sh up 或 ./scripts/dev.sh reset-demo --yes"
  fi
}

clean_synthetic() {
  echo "清理旧 DEMO-DEEP-* 合成课程（batch=${BATCH_SIZE}）..."
  compose exec -T postgres psql \
    -U shijiangtai \
    -d shijiangtai_demo \
    -v ON_ERROR_STOP=1 \
    -v "batch_size=${BATCH_SIZE}" \
    -f - < "$ROOT/scripts/sql/m10_clean_deep_courses.sql"
}

es_running() {
  [ "$(docker inspect -f '{{.State.Running}}' shijiangtai-elasticsearch-1 2>/dev/null || true)" = "true" ]
}

start_es_if_needed() {
  if es_running; then
    echo "ES 已在运行；如需按本档位调整 heap，执行："
    echo "  M10_ES_JAVA_OPTS=\"$HEAP\" docker compose -f docker-compose.yml -f scripts/compose.demo.yml --profile search-lite up -d --force-recreate elasticsearch"
    return
  fi
  echo "启动 Elasticsearch（heap=$HEAP）..."
  M10_ES_JAVA_OPTS="$HEAP" compose --profile search-lite up -d elasticsearch
  for _ in $(seq 1 60); do
    [ "$(docker inspect -f '{{.State.Health.Status}}' shijiangtai-elasticsearch-1 2>/dev/null || true)" = "healthy" ] && return
    sleep 3
  done
  die "Elasticsearch 未在预期时间内 healthy，请查看 docker logs shijiangtai-elasticsearch-1"
}

reindex_if_app_ready() {
  if ! curl -fsS http://localhost:8090/actuator/health >/dev/null 2>&1; then
    echo "app 未运行，跳过自动重建。启动 app 后执行："
    echo "  curl -X POST -H \"X-Internal-Token: \$M1_INTERNAL_TOKEN\" 'http://localhost:8090/internal/search/reindex?type=course&cleanup=true'"
    return
  fi
  local token
  token="$(grep -E '^M1_INTERNAL_TOKEN=' "$ROOT/server/.env" 2>/dev/null | head -1 | cut -d= -f2- || true)"
  [ -n "$token" ] || die "server/.env 缺少 M1_INTERNAL_TOKEN"
  echo "重建 course 索引并清理旧物理索引..."
  curl -fsS -X POST \
    -H "X-Internal-Token: $token" \
    "http://localhost:8090/internal/search/reindex?type=course&cleanup=true"
  echo
}

status() {
  ensure_demo_db
  local synthetic total
  synthetic="$(db_count "SELECT count(*) FROM m2_course.courses WHERE code LIKE 'DEMO-DEEP-%'")"
  total="$(db_count "SELECT count(*) FROM m2_course.courses")"
  echo "合成课程：$synthetic"
  echo "课程总数：$total"
  if es_running; then
    echo -n "ES course_v1 文档数："
    curl -fsS 'http://localhost:9200/course_v1/_count' | sed -E 's/.*"count":([0-9]+).*/\1/' || true
  else
    echo "ES：未运行"
  fi
  echo
  echo "档位：tiny=1k / small=10k / medium=100k / large=1m / 10m=10m"
}

main() {
  [ $# -ge 1 ] || usage
  command -v docker >/dev/null 2>&1 || die "未找到 docker 命令"
  docker info >/dev/null 2>&1 || die "Docker 未运行"
  preset "$1"

  if [ "$COUNT" -lt 0 ]; then
    status
    exit 0
  fi

  ensure_demo_db
  clean_synthetic
  if [ "$COUNT" -gt 0 ]; then
    "$ROOT/scripts/seed-deep-search.sh" "$COUNT"
  else
    echo "已清理为 0 条合成课程。"
  fi
  start_es_if_needed
  reindex_if_app_ready
  echo
  echo "完成：合成课程 ${COUNT} 条，ES heap 建议 ${HEAP}。"
}

main "$@"
