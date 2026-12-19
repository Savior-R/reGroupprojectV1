#!/usr/bin/env bash
# =============================================================================
# 三尺讲台本地验收栈：Docker Compose + Vite
#
# 常用：
#   ./scripts/dev.sh up              # 启动数据库 / AI / app / eval-worker + Vite（开发）
#   ./scripts/dev.sh up --build      # 源码改动后重建后端 / AI 镜像再启动
#   ./scripts/dev.sh up --nginx      # 打包模式：构建 Vue 进 Nginx 镜像并经网关访问（8081）
#   ./scripts/dev.sh up --nginx --build  # 重新打包前端 + 重建 Nginx 镜像
#   ./scripts/dev.sh up --search-lite    # 叠加 M10 search-lite：ES + app 定时重建
#   ./scripts/dev.sh up --search         # 叠加 M10 search：ES + Kafka + Connect + indexer
#   ./scripts/dev.sh up --search-embedded# 叠加 M10 search-embedded：ES + 内嵌 Debezium
#   ./scripts/dev.sh up --no-search      # 不启动搜索服务（默认）
#   ./scripts/dev.sh status          # 查看容器、后端健康、前端地址
#   ./scripts/dev.sh logs app        # 跟踪某个容器日志（可加 --profile 对应服务）
#   ./scripts/dev.sh down            # 停止并删除容器（保留 postgres/minio 数据卷）
#   ./scripts/dev.sh reset-demo --yes# 重建 demo 数据库（会清空 demo 数据）
#   ./scripts/dev.sh backup          # 创建 PostgreSQL 物理基础备份（WAL PITR 用）
#   ./scripts/dev.sh restore-time --time '<UTC 时间>'   # 按 WAL 恢复到指定时间点
#   ./scripts/dev.sh demo-recovery   # 误删 → WAL 日志重放恢复 演示
#
# 说明：
#   - 自动从 server/.env.example 生成 server/.env，并补齐随机密钥；
#   - demo 数据来自 db/demo V900/V901，演示账号密码统一 Demo1234!；
#   - 搜索模式保存在 .run/search-mode；切换模式时自动清理旧模式容器；
#   - WAL 归档在 backups/pg-wal，基础备份在 backups/base（均不提交 git）；
#   - 前端日志在 .run/frontend.log，PID 在 .run/frontend.pid；
#   - 录制页必须用 http://localhost:5173（安全上下文），LAN IP 不能调用摄像头/屏幕共享。
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN_DIR="$ROOT/.run"
FRONTEND_LOG="$RUN_DIR/frontend.log"
FRONTEND_PID="$RUN_DIR/frontend.pid"
COMPOSE_BASE="$ROOT/docker-compose.yml"
COMPOSE_DEMO="$ROOT/scripts/compose.demo.yml"
COMPOSE_SEARCH_LITE="$ROOT/scripts/compose.search-lite.yml"
COMPOSE_LOCAL="$ROOT/docker-compose.override.yml"
ENV_FILE="$ROOT/server/.env"
ENV_EXAMPLE="$ROOT/server/.env.example"
SEARCH_MODE_FILE="$RUN_DIR/search-mode"

export AI_SERVICE_TOKEN="${AI_SERVICE_TOKEN:-dev-service-token}"
export POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-shijiangtai_dev}"
export NGINX_PORT="${NGINX_PORT:-8081}"
# 1 = 打包模式（gateway profile：Nginx 提供打包后的 Vue 静态资源与反向代理）；
# 0 = 开发模式（默认，Vite 5173 提供前端）。
NGINX_MODE="${NGINX_MODE:-0}"

# M10 搜索模式：search（CDC 全链路）/ search-lite（仅 ES + app 定时重建）/
# search-embedded（ES + 内嵌 Debezium）/ 空（不启动搜索服务，默认）。
SEARCH_MODE="${SEARCH_MODE:-}"
if [ -z "$SEARCH_MODE" ] && [ -f "$SEARCH_MODE_FILE" ]; then
  SEARCH_MODE="$(tr -d '[:space:]' < "$SEARCH_MODE_FILE" 2>/dev/null || true)"
fi
case "$SEARCH_MODE" in
  ""|search|search-lite|search-embedded) ;;
  *)
    printf '警告：忽略未知搜索模式 %s，按默认模式启动\n' "$SEARCH_MODE" >&2
    SEARCH_MODE=""
    ;;
esac

compose() {
  local files=(-f "$COMPOSE_BASE" -f "$COMPOSE_DEMO")
  local profiles=()
  if [ "$NGINX_MODE" = "1" ]; then
    profiles+=(--profile gateway)
  fi
  case "$SEARCH_MODE" in
    search)
      profiles+=(--profile search)
      ;;
    search-lite)
      profiles+=(--profile search-lite)
      files+=(-f "$COMPOSE_SEARCH_LITE")
      ;;
    search-embedded)
      profiles+=(--profile search-embedded)
      ;;
  esac
  # 本地验收可保留未提交的 docker-compose.override.yml（例如启用 AI 真实 provider）。
  if [ -f "$COMPOSE_LOCAL" ]; then
    files+=(-f "$COMPOSE_LOCAL")
  fi
  docker compose "${profiles[@]}" "${files[@]}" "$@"
}

log() { printf '\n[%s] %s\n' "$(date +%H:%M:%S)" "$*"; }
die() { printf '\n错误：%s\n' "$*" >&2; exit 1; }

gen_secret() {
  local bytes="${1:-48}"
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -base64 "$bytes" | tr -d '\n'
  elif command -v python3 >/dev/null 2>&1; then
    python3 - "$bytes" <<'PY'
import secrets, sys
print(secrets.token_urlsafe(int(sys.argv[1])))
PY
  else
    die "需要 openssl 或 python3 生成密钥"
  fi
}

env_value() {
  local key="$1"
  grep -E "^${key}=" "$ENV_FILE" 2>/dev/null | head -1 | cut -d= -f2- || true
}

set_env() {
  local key="$1"
  local value="$2"
  local tmp
  tmp="$(mktemp)"
  if grep -qE "^${key}=" "$ENV_FILE" 2>/dev/null; then
    awk -v k="$key" -v v="$value" 'BEGIN{FS=OFS="="} $1==k {print k"="v; next} {print}' \
      "$ENV_FILE" > "$tmp"
  else
    cat "$ENV_FILE" > "$tmp"
    printf '%s=%s\n' "$key" "$value" >> "$tmp"
  fi
  mv "$tmp" "$ENV_FILE"
  chmod 600 "$ENV_FILE" 2>/dev/null || true
}

ensure_env() {
  if [ ! -f "$ENV_FILE" ]; then
    [ -f "$ENV_EXAMPLE" ] || die "缺少 $ENV_EXAMPLE"
    cp "$ENV_EXAMPLE" "$ENV_FILE"
    log "已从 .env.example 生成 server/.env"
  fi

  [ -n "$(env_value M1_JWT_SECRET)" ] || set_env M1_JWT_SECRET "$(gen_secret 48)"
  [ -n "$(env_value M1_EMAIL_CODE_SECRET)" ] || set_env M1_EMAIL_CODE_SECRET "$(gen_secret 32)"
  [ -n "$(env_value M1_INTERNAL_TOKEN)" ] || set_env M1_INTERNAL_TOKEN "$(gen_secret 32)"

  # 本地验收默认走 Mock，避免没有 SMTP / 微信资质时登录、健康检查失败。
  if [ "$(env_value M1_MAIL_MOCK)" = "false" ] && [ -z "$(env_value M1_MAIL_PASSWORD)" ]; then
    set_env M1_MAIL_MOCK true
  fi
  if [ "$(env_value M1_WECHAT_MOCK)" = "false" ] && [ -z "$(env_value M1_WECHAT_APP_ID)" ]; then
    set_env M1_WECHAT_MOCK true
  fi
  chmod 600 "$ENV_FILE" 2>/dev/null || true
}

ensure_backup_dirs() {
  mkdir -p "$ROOT/backups/pg-wal" "$ROOT/backups/base" "$ROOT/backups/restore"
  # postgres 容器内 uid 999 需要通过 archive_command / pg_basebackup 写入这两个目录。
  chmod 0777 "$ROOT/backups/pg-wal" "$ROOT/backups/base" 2>/dev/null || true
}

ensure_docker() {
  command -v docker >/dev/null 2>&1 || die "未找到 docker 命令"
  if docker info >/dev/null 2>&1; then
    return
  fi
  if [ -n "${DOCKER_DESKTOP_EXE:-}" ] && [ -x "${DOCKER_DESKTOP_EXE}" ]; then
    log "Docker 未运行，尝试启动 Docker Desktop：$DOCKER_DESKTOP_EXE"
    "$DOCKER_DESKTOP_EXE" >/dev/null 2>&1 &
    for _ in $(seq 1 45); do
      if docker info >/dev/null 2>&1; then
        log "Docker 已就绪"
        return
      fi
      sleep 2
    done
  fi
  die "Docker 未运行。请先启动 Windows 上的 Docker Desktop，再重试；或设置 DOCKER_DESKTOP_EXE 指向 Docker Desktop.exe"
}

wait_url() {
  local url="$1"
  local seconds="$2"
  local name="$3"
  local deadline=$((SECONDS + seconds))
  while [ "$SECONDS" -lt "$deadline" ]; do
    if curl --noproxy '*' -fsS "$url" >/dev/null 2>&1; then
      log "$name 已就绪"
      return 0
    fi
    sleep 2
  done
  return 1
}

ensure_frontend_deps() {
  command -v node >/dev/null 2>&1 || die "未找到 node；需要 Node.js 22+"
  if [ ! -x "$ROOT/frontend/node_modules/.bin/vite" ]; then
    log "安装前端依赖（首次启动可能需要几分钟）"
    if [ -f "$ROOT/frontend/package-lock.json" ]; then
      npm --prefix "$ROOT/frontend" ci
    else
      npm --prefix "$ROOT/frontend" install
    fi
  fi
}

frontend_pid() {
  if [ -f "$FRONTEND_PID" ]; then
    cat "$FRONTEND_PID"
  fi
}

stop_frontend() {
  local pid
  pid="$(frontend_pid)"
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
    log "停止 Vite（PID $pid）"
    kill "$pid" 2>/dev/null || true
    for _ in $(seq 1 20); do
      kill -0 "$pid" 2>/dev/null || break
      sleep 0.2
    done
    kill -9 "$pid" 2>/dev/null || true
  fi
  rm -f "$FRONTEND_PID"
}

start_frontend() {
  ensure_frontend_deps
  local pid
  pid="$(frontend_pid)"
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
    log "Vite 已在运行（PID $pid）"
    return
  fi
  if curl --noproxy '*' -fsS http://127.0.0.1:5173/login >/dev/null 2>&1; then
    log "检测到 5173 已有前端服务，复用现有进程"
    return
  fi

  mkdir -p "$RUN_DIR"
  log "启动 Vite（日志：$FRONTEND_LOG）"
  (
    cd "$ROOT/frontend"
    nohup ./node_modules/.bin/vite --host 0.0.0.0 > "$FRONTEND_LOG" 2>&1 &
    echo $! > "$FRONTEND_PID"
  )
  wait_url http://127.0.0.1:5173/login 90 "Vite" \
    || die "Vite 启动失败，请查看 $FRONTEND_LOG"
}

print_summary() {
  local wsl_ip=""
  wsl_ip="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
  local search_summary=""
  case "$SEARCH_MODE" in
    search)
      search_summary=$'  搜索模式：  search（ES + Kafka + Connect + search-indexer；ES http://localhost:9200）\n'
      ;;
    search-lite)
      search_summary=$'  搜索模式：  search-lite（ES + app 内定时重建；ES http://localhost:9200）\n'
      ;;
    search-embedded)
      search_summary=$'  搜索模式：  search-embedded（ES + 内嵌 Debezium indexer；ES http://localhost:9200）\n'
      ;;
  esac
  local frontend_lines
  if [ "$NGINX_MODE" = "1" ]; then
    frontend_lines="  前端（Nginx 打包）： http://localhost:${NGINX_PORT}/login
  备用：      ${wsl_ip:+http://$wsl_ip:${NGINX_PORT}/login}"
  else
    frontend_lines="  前端（Vite 开发）： http://localhost:5173/login
  备用：      ${wsl_ip:+http://$wsl_ip:5173/login}"
  fi
  cat <<EOF

============================================================
  三尺讲台 · 本地验收环境
============================================================
${frontend_lines}
  后端健康：  http://localhost:8090/actuator/health
${search_summary}
  账号（密码统一 Demo1234!）：
    student.a01   学生
    teacher.a1    教师
    admin.a       学校管理员
    sysadmin      系统管理员

  录制页（课堂 / 面试 / 训练）必须用 localhost 打开；
  LAN IP 不是安全上下文，浏览器会拒绝摄像头 / 屏幕共享。

  常用命令：
    ./scripts/dev.sh status
    ./scripts/dev.sh logs app
    ./scripts/dev.sh down
============================================================
EOF
}

cmd_up() {
  local do_build=0
  local do_frontend=1
  local requested_search="$SEARCH_MODE"
  local search_flag_seen=0
  NGINX_MODE=0
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --build) do_build=1 ;;
      --nginx) NGINX_MODE=1; do_frontend=0 ;;
      --no-frontend) do_frontend=0 ;;
      --search|--search-lite|--search-embedded|--no-search)
        local candidate="$1"
        if [ "$search_flag_seen" = "1" ] && [ "$candidate" != "$requested_search" ]; then
          die "搜索模式选项只能指定一个（--search / --search-lite / --search-embedded / --no-search）"
        fi
        search_flag_seen=1
        case "$1" in
          --search) requested_search="search" ;;
          --search-lite) requested_search="search-lite" ;;
          --search-embedded) requested_search="search-embedded" ;;
          --no-search) requested_search="" ;;
        esac
        ;;
      *) die "未知参数：$1（可用：--build / --nginx / --no-frontend / --search / --search-lite / --search-embedded / --no-search）" ;;
    esac
    shift
  done

  ensure_env
  ensure_docker
  ensure_backup_dirs
  mkdir -p "$RUN_DIR"

  # 前端运行方式互斥：--nginx 停止 Vite；默认开发模式停止打包 Nginx，避免旧静态产物继续占用端口。
  if [ "$NGINX_MODE" = "1" ]; then
    stop_frontend
  else
    (NGINX_MODE=1; compose stop nginx) >/dev/null 2>&1 || true
  fi

  if [ "$requested_search" != "$SEARCH_MODE" ]; then
    if [ -n "$SEARCH_MODE" ]; then
      log "搜索模式切换：$SEARCH_MODE → ${requested_search:-关闭}；先停止旧模式容器"
      compose down --remove-orphans
    fi
    SEARCH_MODE="$requested_search"
    if [ -n "$SEARCH_MODE" ]; then
      printf '%s\n' "$SEARCH_MODE" > "$SEARCH_MODE_FILE"
    else
      rm -f "$SEARCH_MODE_FILE"
    fi
  elif [ -n "$SEARCH_MODE" ]; then
    printf '%s\n' "$SEARCH_MODE" > "$SEARCH_MODE_FILE"
  fi

  local build_flag=()
  if [ "$do_build" = "1" ]; then
    build_flag=(--build)
    log "构建并启动 Docker 服务（源码改动后使用）"
  else
    log "启动 Docker 服务（镜像不存在时会自动构建；源码改动请用 up --build）"
  fi
  if [ -n "$SEARCH_MODE" ]; then
    log "搜索模式：$SEARCH_MODE"
  fi

  if [ "$NGINX_MODE" = "1" ] && [ "$do_build" = "0" ] \
      && ! docker image inspect shijiangtai-nginx:latest >/dev/null 2>&1; then
    log "首次构建 Nginx 打包镜像（Vue → frontend/dist → Nginx）"
    compose build nginx || die "Nginx 镜像构建失败（请检查前端依赖 / 构建日志）"
  fi
  if ! compose up -d "${build_flag[@]}"; then
    die "Compose 启动 / 构建失败。若为 Maven Central TLS 握手问题，请先执行：
  docker build --network=host -t shijiangtai-app:latest ./server
然后重新运行：./scripts/dev.sh up"
  fi
  wait_url http://127.0.0.1:8090/actuator/health 180 "后端" \
    || die "后端未就绪，请执行：./scripts/dev.sh logs app"

  if [ "$NGINX_MODE" = "1" ]; then
    wait_url "http://127.0.0.1:${NGINX_PORT}/login" 60 "Nginx 打包前端" \
      || die "Nginx 前端未就绪，请执行：./scripts/dev.sh logs nginx"
  fi
  if [ "$do_frontend" = "1" ]; then
    start_frontend
  fi

  compose ps
  print_summary
}

cmd_build() {
  ensure_docker
  local services=(app ai eval-worker)
  local include_nginx=0
  for arg in "$@"; do
    case "$arg" in
      --nginx) services+=(nginx); include_nginx=1 ;;
      *) die "未知参数：$arg（可用：--nginx）" ;;
    esac
  done
  if [ "$include_nginx" = "1" ]; then
    NGINX_MODE=1
    log "构建 app / ai / eval-worker / nginx（Vue 打包）镜像"
  else
    log "构建 app / ai / eval-worker 镜像"
  fi
  if ! compose build "${services[@]}"; then
    die "Compose 构建失败。若为 Maven Central TLS 握手问题，可改用：docker build --network=host -t shijiangtai-app:latest ./server"
  fi
}

cmd_status() {
  ensure_docker
  log "容器状态"
  if [ -n "$SEARCH_MODE" ]; then
    printf '搜索模式：%s\n' "$SEARCH_MODE"
  fi
  (NGINX_MODE=1; compose ps) || true
  printf '\n后端健康：'
  if curl --noproxy '*' -fsS http://127.0.0.1:8090/actuator/health 2>/dev/null; then
    printf '\n'
  else
    printf '未就绪\n'
  fi
  printf '前端（Vite 开发）：'
  if curl --noproxy '*' -fsS -o /dev/null http://127.0.0.1:5173/login 2>/dev/null; then
    printf 'http://localhost:5173/login\n'
  else
    printf '未就绪\n'
  fi
  printf '前端（Nginx 打包）：'
  if curl --noproxy '*' -fsS -o /dev/null "http://127.0.0.1:${NGINX_PORT}/login" 2>/dev/null; then
    printf 'http://localhost:%s/login\n' "$NGINX_PORT"
  else
    printf '未就绪\n'
  fi
  local pid
  pid="$(frontend_pid)"
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
    printf 'Vite PID：%s（日志 %s）\n' "$pid" "$FRONTEND_LOG"
  fi
}

cmd_logs() {
  ensure_docker
  if [ "$#" -eq 0 ]; then
    printf '前端日志：%s\n' "$FRONTEND_LOG"
    printf '按 Ctrl+C 退出；查看单个服务：./scripts/dev.sh logs app\n\n'
    compose logs -f --tail=60 app eval-worker
    return
  fi
  if [ "$1" = "frontend" ]; then
    mkdir -p "$RUN_DIR"
    touch "$FRONTEND_LOG"
    tail -n 100 -f "$FRONTEND_LOG"
    return
  fi
  if [ "$1" = "nginx" ]; then
    (NGINX_MODE=1; compose logs -f --tail=100 "$@")
    return
  fi
  compose logs -f --tail=100 "$@"
}

cmd_down() {
  stop_frontend
  ensure_docker
  log "停止并删除容器（数据卷保留）"
  (NGINX_MODE=1; compose down)
  rm -f "$SEARCH_MODE_FILE"
}

cmd_stop() {
  stop_frontend
  ensure_docker
  log "停止容器（保留容器与数据卷）"
  (NGINX_MODE=1; compose stop)
}

cmd_restart() {
  stop_frontend
  ensure_docker
  (NGINX_MODE=1; compose down)
  cmd_up "$@"
}

cmd_reset_demo() {
  local assume_yes=0
  if [ "${1:-}" = "--yes" ]; then
    assume_yes=1
  fi
  if [ "$assume_yes" != "1" ]; then
    printf '将删除并重建 shijiangtai_demo 数据库，所有 demo 数据会丢失。\n'
    read -r -p '继续？输入 yes：' answer
    [ "$answer" = "yes" ] || die "已取消"
  fi

  ensure_env
  ensure_docker
  ensure_backup_dirs
  log "重建 demo 数据库"
  "$ROOT/server/docker/reset-test-db.sh" demo
  log "执行 V0—V901 + demo seed"
  compose --profile demo run --rm flyway-demo
  if [ -x "$ROOT/server/docker/seed-demo-assets.sh" ]; then
    log "上传 demo 媒体资源（无 ffmpeg 时自动跳过）"
    "$ROOT/server/docker/seed-demo-assets.sh" || true
  fi
  log "重建 app 容器并等待健康"
  compose up -d --force-recreate app
  wait_url http://127.0.0.1:8090/actuator/health 180 "后端" \
    || die "后端未就绪，请执行：./scripts/dev.sh logs app"
  print_summary
}

usage() {
  cat <<'EOF'
用法：./scripts/dev.sh <命令> [参数]

命令：
  up [--build] [--nginx] [--no-frontend] [搜索选项]
                                启动 Docker 栈；--build 重建镜像后再启动
    --nginx                     打包模式：构建 Vue 到 Nginx 镜像并经网关访问（默认端口 8081，不启动 Vite）
    搜索选项（互斥；不带时沿用 .run/search-mode 中保存的模式，默认不启动搜索）：
      --search                   M10 全链路 CDC：ES + Kafka + Connect + Debezium indexer
      --search-lite              仅 ES，app 内定时全量重建索引（单机推荐）
      --search-embedded          ES + 内嵌 Debezium indexer（无 Kafka / Connect）
      --no-search                不启动搜索服务并清除已保存的搜索模式
  build [--nginx]               构建 app / ai / eval-worker 镜像；--nginx 同时打包前端进 Nginx 镜像
  status                        查看容器、搜索模式、后端健康、前端地址
  logs [service|frontend]       跟踪日志；service 例如 app / ai / eval-worker / elasticsearch
  stop                          停止容器（保留容器与数据卷）
  down                          停止并删除容器（保留数据卷）
  restart [--build] [搜索选项]  重建容器并启动
  reset-demo [--yes]            重建 demo 数据库并重跑 demo seed
  backup [--tag <名称>]         创建 PostgreSQL 物理基础备份（WAL PITR 用）
  restore-time [选项]           按 WAL 归档恢复到指定时间点（默认临时实例 5433）
  verify-recovery [选项]        校验保留中的临时恢复实例
  demo-recovery [--db <库>]     演示：误删数据 → WAL 日志重放恢复
  frontend                      只启动 Vite（不启动 Docker）
  help                          显示本帮助
EOF
}

cmd_backup() {
  ensure_docker
  "$ROOT/infra/backup/backup-base.sh" "$@"
}

cmd_restore_time() {
  ensure_docker
  "$ROOT/infra/backup/restore-to-time.sh" "$@"
}

cmd_verify_recovery() {
  ensure_docker
  "$ROOT/infra/backup/verify-recovery.sh" "$@"
}

cmd_demo_recovery() {
  ensure_docker
  "$ROOT/infra/backup/demo-log-recovery.sh" "$@"
}

cmd_frontend() {
  start_frontend
  print_summary
}

cmd="${1:-up}"
shift || true
case "$cmd" in
  up) cmd_up "$@" ;;
  build) cmd_build ;;
  status) cmd_status ;;
  logs) cmd_logs "$@" ;;
  stop) cmd_stop ;;
  down) cmd_down ;;
  restart) cmd_restart "$@" ;;
  reset-demo) cmd_reset_demo "$@" ;;
  backup) cmd_backup "$@" ;;
  restore-time) cmd_restore_time "$@" ;;
  verify-recovery) cmd_verify_recovery "$@" ;;
  demo-recovery) cmd_demo_recovery "$@" ;;
  frontend) cmd_frontend ;;
  help|-h|--help) usage ;;
  *) usage; die "未知命令：$cmd" ;;
esac
