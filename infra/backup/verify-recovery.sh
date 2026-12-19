#!/usr/bin/env bash
# 对正在运行的临时恢复实例执行校验查询（配合 restore-to-time.sh --keep）。
set -euo pipefail

# shellcheck source=infra/backup/lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

CONTAINER=""
DB="shijiangtai"
SQL=""

usage() {
  cat <<'EOF'
用法：infra/backup/verify-recovery.sh [--container <名称>] [--db <数据库>] [--sql <SQL>]

缺省检查当前最近的临时恢复容器（shijiangtai-recovery-*）中：
  - 当前数据库与用户 schema 表数量；
  - Flyway 迁移历史最大版本（若存在 public.flyway_schema_history）。
可传入 --sql 执行自定义查询；只做只读校验，不修改数据。
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --container)
      [ "$#" -ge 2 ] || die "--container 需要参数"
      CONTAINER="$2"
      shift 2
      ;;
    --db)
      [ "$#" -ge 2 ] || die "--db 需要参数"
      DB="$2"
      shift 2
      ;;
    --sql)
      [ "$#" -ge 2 ] || die "--sql 需要参数"
      SQL="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *) die "未知参数：$1（--help 查看用法）" ;;
  esac
done

if [ -z "$CONTAINER" ]; then
  CONTAINER="$(docker ps --filter 'name=shijiangtai-recovery-' --format '{{.Names}}' | head -n 1 || true)"
  [ -n "$CONTAINER" ] || die "没有正在运行的恢复实例；请先执行 restore-to-time.sh --keep"
fi
if [ -z "$(docker ps -q --filter "name=^${CONTAINER}$")" ]; then
  die "恢复容器不在运行：$CONTAINER"
fi

run_psql() {
  local sql="$1"
  docker exec -e PGPASSWORD="$PGPASSWORD" "$CONTAINER" \
    psql -h 127.0.0.1 -U shijiangtai -d "$DB" -v ON_ERROR_STOP=1 -c "$sql"
}

if [ -n "$SQL" ]; then
  run_psql "$SQL"
  exit 0
fi

log "恢复实例：$CONTAINER（数据库 $DB）"
run_psql "SELECT current_database() AS database, pg_size_pretty(pg_database_size(current_database())) AS size;"
run_psql "SELECT count(*) AS user_tables FROM information_schema.tables WHERE table_schema NOT IN ('pg_catalog', 'information_schema');"
run_psql "SELECT CASE WHEN to_regclass('public.flyway_schema_history') IS NOT NULL
            THEN (SELECT max(version) FROM public.flyway_schema_history)
            ELSE '无 public.flyway_schema_history' END AS flyway_version;"
