#!/usr/bin/env bash
# 根据基础备份 + WAL 归档，把 PostgreSQL 恢复到指定时间点（PITR）。
# 默认恢复到独立临时容器（127.0.0.1:5433），不会覆盖当前运行中的 postgres。
set -euo pipefail

# shellcheck source=infra/backup/lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

TARGET=""
BASE_NAME=""
PORT="${RECOVERY_PORT:-5433}"
DB="shijiangtai"
KEEP=0
ASSERT_SQL=""
CHECKS=()

usage() {
  cat <<'EOF'
用法：infra/backup/restore-to-time.sh --time '<时间戳>' [选项]

选项：
  --time <时间戳>   恢复目标时间，建议带时区，如 '2026-12-15 07:30:00+00'（UTC）
                    或 '2026-12-15 15:30:00+08'
  --base <目录名>   基础备份目录名（backups/base/ 下的名称）；缺省取最新一份
  --db <数据库>     恢复后校验查询使用的数据库，默认 shijiangtai
  --port <端口>     临时恢复实例映射到宿主机的端口，默认 5433
  --check <SQL>     在恢复实例上执行并打印结果的校验 SQL，可重复
  --assert <SQL>    断言 SQL（必须返回 t）；返回非 t 视为恢复校验失败
  --keep            保留恢复容器与临时数据卷（打印名称/卷名），便于手工检查
  -h, --help        显示本帮助

原理：解压基础备份 → 写入 recovery.signal 与 restore_command →
PostgreSQL 重放 backups/pg-wal 中的 WAL 到目标时间 → promote 后校验。
恢复的是整个 PostgreSQL 集群（所有库 / schema / 表 / 序列 / 角色）。
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --time)
      [ "$#" -ge 2 ] || die "--time 需要参数"
      TARGET="$2"
      shift 2
      ;;
    --base)
      [ "$#" -ge 2 ] || die "--base 需要参数"
      BASE_NAME="$2"
      shift 2
      ;;
    --port)
      [ "$#" -ge 2 ] || die "--port 需要参数"
      PORT="$2"
      shift 2
      ;;
    --db)
      [ "$#" -ge 2 ] || die "--db 需要参数"
      DB="$2"
      shift 2
      ;;
    --check)
      [ "$#" -ge 2 ] || die "--check 需要参数"
      CHECKS+=("$2")
      shift 2
      ;;
    --assert)
      [ "$#" -ge 2 ] || die "--assert 需要参数"
      ASSERT_SQL="$2"
      shift 2
      ;;
    --keep)
      KEEP=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      die "未知参数：$1（--help 查看用法）"
      ;;
  esac
done

[ -n "$TARGET" ] || die "必须通过 --time 指定恢复目标时间"
# 防止注入 postgresql.auto.conf（值用单引号包裹）。
printf '%s' "$TARGET" | grep -Eq '^[0-9A-Za-z:+._ -]+$' || die "--time 含非法字符（允许数字、字母、空格、: + . _ -）"
case "$PORT" in
  ''|*[!0-9]*) die "--port 必须是数字" ;;
esac
case "$DB" in
  *[!A-Za-z0-9_]*) die "--db 仅允许字母数字下划线" ;;
esac

ensure_backup_dirs
PG_ID="$(require_postgres)"

if [ -z "$BASE_NAME" ]; then
  BASE_NAME="$(find "$ROOT/backups/base" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' 2>/dev/null | sort | tail -n 1 || true)"
  [ -n "$BASE_NAME" ] || die "没有基础备份。请先执行：./scripts/dev.sh backup"
else
  BASE_NAME="$(basename "$BASE_NAME")"
fi
BASE_DIR="$ROOT/backups/base/$BASE_NAME"
[ -f "$BASE_DIR/base.tar.gz" ] || die "找不到基础备份：$BASE_DIR/base.tar.gz"
[ -d "$ROOT/backups/pg-wal" ] || die "找不到 WAL 归档目录：$ROOT/backups/pg-wal"

NETWORK="$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' "$PG_ID" | awk '{print $1}')"
[ -n "$NETWORK" ] || die "无法解析 postgres 所在 Docker 网络"

Suffix="$(date -u +%Y%m%d_%H%M%S)_$$"
NAME="${RECOVERY_CONTAINER:-shijiangtai-recovery-$Suffix}"
VOLUME="${RECOVERY_VOLUME:-shijiangtai-recovery-$Suffix}"

cleanup() {
  if [ "$KEEP" = "1" ]; then
    log "已保留恢复实例：container=$NAME volume=$VOLUME port=$PORT db=$DB"
    return
  fi
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  docker volume rm "$VOLUME" >/dev/null 2>&1 || true
}
trap cleanup EXIT

log "准备恢复数据目录：base=$BASE_NAME target=$TARGET"
docker volume create "$VOLUME" >/dev/null

PREP_SCRIPT=$(cat <<'EOS'
set -eu
base="$1"
target="$2"
rm -rf /restore/data
mkdir -p /restore/data
tar -xzf "/backups/base/$base/base.tar.gz" -C /restore/data
if [ -f "/backups/base/$base/pg_wal.tar.gz" ]; then
  mkdir -p /restore/data/pg_wal
  chmod 700 /restore/data/pg_wal
  tar -xzf "/backups/base/$base/pg_wal.tar.gz" -C /restore/data/pg_wal
fi
AUTO=/restore/data/postgresql.auto.conf
if [ -f "$AUTO" ]; then
  grep -Ev '^[[:space:]]*(archive_mode|archive_command|restore_command|recovery_target_time|recovery_target_action)[[:space:]]*=' "$AUTO" > "$AUTO.tmp" || true
  mv "$AUTO.tmp" "$AUTO"
fi
cat >> "$AUTO" <<EOF
archive_mode = off
restore_command = 'cp /wal-archive/%f %p'
recovery_target_time = '$target'
recovery_target_action = 'promote'
EOF
touch /restore/data/recovery.signal
chown -R postgres:postgres /restore/data
chmod 700 /restore/data
EOS
)

docker run --rm --user 0:0 --entrypoint /bin/sh \
  -v "$ROOT/backups:/backups:ro" \
  -v "$VOLUME:/restore" \
  postgres:18-alpine -c "$PREP_SCRIPT" sh "$BASE_NAME" "$TARGET"

log "启动临时恢复实例 $NAME（127.0.0.1:$PORT，数据库 $DB）"
docker run -d --name "$NAME" --network "$NETWORK" \
  -p "127.0.0.1:${PORT}:5432" \
  -v "$VOLUME:/restore" \
  -v "$ROOT/backups/pg-wal:/wal-archive:ro" \
  -e PGDATA=/restore/data \
  postgres:18-alpine postgres >/dev/null

deadline=$((SECONDS + ${RECOVERY_TIMEOUT:-120}))
ready=0
while [ "$SECONDS" -lt "$deadline" ]; do
  if [ "$(docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null || true)" != "true" ]; then
    printf '恢复容器已退出，日志如下：\n' >&2
    docker logs "$NAME" 2>&1 | tail -n 80 >&2 || true
    die "恢复实例启动失败"
  fi
  in_recovery="$(docker exec -e PGPASSWORD="$PGPASSWORD" "$NAME" \
    psql -h 127.0.0.1 -U shijiangtai -d postgres -Atc 'SELECT pg_is_in_recovery()' 2>/dev/null || true)"
  if [ "$in_recovery" = "f" ]; then
    ready=1
    break
  fi
  sleep 1
done
if [ "$ready" != "1" ]; then
  printf '恢复超时日志如下：\n' >&2
  docker logs "$NAME" 2>&1 | tail -n 80 >&2 || true
  die "等待恢复实例 promote 超时（${RECOVERY_TIMEOUT:-120}s）"
fi

log "WAL 重放完成，关键日志："
docker logs "$NAME" 2>&1 \
  | grep -E 'redo starts|recovery stopping|consistent recovery|archive recovery complete|selected new timeline|database system is ready' \
  | tail -n 20 || true

for sql in "${CHECKS[@]}"; do
  log "校验：$sql"
  docker exec -e PGPASSWORD="$PGPASSWORD" "$NAME" \
    psql -h 127.0.0.1 -U shijiangtai -d "$DB" -v ON_ERROR_STOP=1 -c "$sql"
done

if [ -n "$ASSERT_SQL" ]; then
  result="$(docker exec -e PGPASSWORD="$PGPASSWORD" "$NAME" \
    psql -h 127.0.0.1 -U shijiangtai -d "$DB" -v ON_ERROR_STOP=1 -Atc "$ASSERT_SQL" | tr -d '[:space:]')"
  if [ "$result" != "t" ]; then
    die "恢复断言失败（期望 t，实际：${result:-空}）：$ASSERT_SQL"
  fi
  log "恢复断言通过"
fi

log "恢复完成：数据库 $DB 已回到 $TARGET"
