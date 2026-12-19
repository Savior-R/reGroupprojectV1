#!/usr/bin/env bash
# 课程验收演示：模拟误删数据，通过「基础备份 + WAL 日志重放」恢复到误删前。
#
# 流程：
#   1. 创建基础备份；
#   2. 写入一条事故前记录并切 WAL、等待归档；
#   3. 记录恢复目标时间（事故前）；
#   4. 模拟误删该记录并写入事故后记录；
#   5. 在临时恢复实例上按目标时间 PITR，断言事故前记录存在、事故后记录不存在。
set -euo pipefail

# shellcheck source=infra/backup/lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

DB="${DEMO_DB:-shijiangtai_demo}"
KEEP_DEMO=0
TABLE="ops.recovery_demo_records"
MARKER_ID="marker-before-accident"
AFTER_ID="created-after-accident"

usage() {
  cat <<'EOF'
用法：infra/backup/demo-log-recovery.sh [--db <数据库>] [--keep-demo-table]

在指定数据库（默认 shijiangtai_demo）创建 ops.recovery_demo_records 演示表：
基础备份 → 写入事故前记录 → 模拟误删 → WAL PITR 恢复到事故前并断言。
演示结束后默认删除演示表；--keep-demo-table 保留演示表便于人工查看。
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --db)
      [ "$#" -ge 2 ] || die "--db 需要参数"
      DB="$2"
      shift 2
      ;;
    --keep-demo-table)
      KEEP_DEMO=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *) die "未知参数：$1（--help 查看用法）" ;;
  esac
done
case "$DB" in
  *[!A-Za-z0-9_]*) die "--db 仅允许字母数字下划线" ;;
esac

ensure_backup_dirs
require_postgres >/dev/null
ensure_archive_on

db_exists="$(pg_scalar postgres "SELECT 1 FROM pg_database WHERE datname = '$DB'")"
[ "$db_exists" = "1" ] || die "数据库 $DB 不存在；请先初始化（./scripts/dev.sh up）或指定 --db"

log "1/5 创建基础备份（写入演示数据之前）"
base_line="$("$BACKUP_LIB_DIR/backup-base.sh" --tag demo | tail -n 1)"
case "$base_line" in
  base/*) BASE_NAME="${base_line#base/}" ;;
  *) die "无法解析基础备份目录：$base_line" ;;
esac
log "基础备份：$BASE_NAME"

log "2/5 写入事故前记录（$TABLE / $MARKER_ID），切换并归档 WAL"
pg_exec "$DB" "CREATE SCHEMA IF NOT EXISTS ops"
pg_exec "$DB" "DROP TABLE IF EXISTS $TABLE"
pg_exec "$DB" "CREATE TABLE $TABLE (id text PRIMARY KEY, note text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp())"
pg_exec "$DB" "INSERT INTO $TABLE (id, note) VALUES ('$MARKER_ID', '事故前写入，必须由 WAL 恢复回来')"
prev_wal="$(last_archived_wal "$DB")"
pg_scalar "$DB" "SELECT pg_switch_wal()" >/dev/null
wait_wal_archived "$DB" "$prev_wal"

sleep 1
TARGET_TIME="$(pg_scalar "$DB" "SELECT to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US') || '+00'")"
log "3/5 恢复目标时间（事故前）：$TARGET_TIME"
sleep 1

log "4/5 模拟事故：删除事故前记录，并写入事故后记录"
pg_exec "$DB" "DELETE FROM $TABLE WHERE id = '$MARKER_ID'"
pg_exec "$DB" "INSERT INTO $TABLE (id, note) VALUES ('$AFTER_ID', '事故后写入，恢复后不应存在')"
prev_wal="$(last_archived_wal "$DB")"
pg_scalar "$DB" "SELECT pg_switch_wal()" >/dev/null
wait_wal_archived "$DB" "$prev_wal"

log "当前库状态（事故后）："
pg_exec "$DB" "SELECT id, note, created_at FROM $TABLE ORDER BY created_at"

log "5/5 按 WAL 恢复到事故前时间点：$TARGET_TIME"
"$BACKUP_LIB_DIR/restore-to-time.sh" \
  --time "$TARGET_TIME" \
  --base "$BASE_NAME" \
  --db "$DB" \
  --check "SELECT id, note, created_at FROM $TABLE ORDER BY created_at" \
  --assert "SELECT (SELECT count(*) FROM $TABLE WHERE id = '$MARKER_ID') = 1 AND (SELECT count(*) FROM $TABLE WHERE id = '$AFTER_ID') = 0"

if [ "$KEEP_DEMO" != "1" ]; then
  log "清理演示表 $TABLE（保留基础备份与 WAL 归档）"
  pg_exec "$DB" "DROP TABLE IF EXISTS $TABLE" >/dev/null
fi

log "演示通过：事故前记录已通过 WAL 重放恢复，事故后记录被回退。"
log "WAL 归档目录：$ROOT/backups/pg-wal（$(find "$ROOT/backups/pg-wal" -maxdepth 1 -type f | wc -l | tr -d ' ') 个段文件）"
log "基础备份目录：$ROOT/backups/base/$BASE_NAME"
