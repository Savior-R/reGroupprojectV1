import type { LogEntryView, LogLevel } from '../../api/logs'

/**
 * 日志中心展示层：把 Java / Python / Nginx / PostgreSQL 等原始日志行
 * 转成中文可读摘要。原始日志仍保留在 LogEntryView.message 中，详情抽屉展示。
 */

export interface FormattedLogEntry {
  serviceLabel: string
  level: LogLevel | null
  levelLabel: string
  summary: string
  isHealthCheck: boolean
}

const SERVICE_LABELS: Record<string, string> = {
  app: '应用',
  ai: 'AI',
  'eval-worker': '评测',
  nginx: '网关',
  postgres: '数据库',
  redis: '缓存',
  minio: '对象存储',
  elasticsearch: '搜索引擎',
  kafka: '消息队列',
  connect: '数据同步',
  'search-indexer': '搜索索引',
}

const LEVEL_LABELS: Record<LogLevel, string> = {
  DEBUG: '调试',
  INFO: '信息',
  WARN: '警告',
  ERROR: '错误',
}

const KEY_LABELS: Record<string, string> = {
  account_id: '账号',
  user_id: '用户',
  student_id: '学生',
  teacher_id: '教师',
  course_id: '课程',
  task_id: '任务',
  session_id: '会话',
  evaluation_id: '评测',
  template_id: '模板',
  school_id: '学校',
  session: '会话',
  task: '任务',
  student: '学生',
  course: '课程',
  method: '方式',
  reason: '原因',
  purpose: '用途',
  role: '角色',
  status: '状态',
  count: '数量',
  total: '总数',
  page: '页码',
  name: '名称',
  type: '类型',
  path: '路径',
  provider: '提供方',
  model: '模型',
  bucket: '存储桶',
  endpoint: '地址',
  port: '端口',
  profiles: '环境',
  duration_ms: '耗时',
  took_ms: '耗时',
  step: '步骤',
  temporarydeleted: '临时录像删除',
  submitteddeleted: '已提交录像删除',
  failed: '失败',
}

const VALUE_LABELS: Record<string, string> = {
  password: '密码',
  email: '邮箱',
  wechat: '微信',
  bad_password: '密码错误',
  account_not_found: '账号不存在',
  code_missing: '未输入验证码',
  code_unusable: '验证码不可用',
  code_mismatch: '验证码不匹配',
  email_taken: '邮箱已绑定',
  not_bound: '未绑定',
  resend_interval: '重发间隔过短',
  email_hourly: '邮箱验证码次数超限',
  ip_hourly: 'IP 验证码次数超限',
  state_invalid: '登录状态无效',
  provider_unavailable: '外部服务不可用',
  admin: '管理员',
  teacher: '教师',
  student: '学生',
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const CJK = /[一-鿿]/
const HEALTH_CHECK = /\/healthz\b|\/actuator\/health\b/

const JAVA_LINE =
  /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}[.,]\d+\s+(TRACE|DEBUG|INFO|WARN|ERROR)\s+\[[^\]]*\]\s+(?:\[trace_id=[^\]]*\]\s+)?(\S+)\s+-\s+([\s\S]*)$/
const PY_LINE =
  /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}[.,]\d+\s+(DEBUG|INFO|WARNING|WARN|ERROR|CRITICAL)\s+(\S+)\s+request_id=(\S*)\s+([\s\S]*)$/
const UVICORN_LINE =
  /^(INFO|WARNING|ERROR):\s+\S+\s+-\s+"(\S+)\s+(\S+)\s+HTTP\/[\d.]+"\s+(\d{3})\b/
const NGINX_LINE =
  /^\S+ - \S+ \[[^\]]+\] "(\S+) (\S+) HTTP\/[\d.]+" (\d{3}) \d+ "[^"]*" "[^"]*"(?: trace_id=\S+)? request_time=(\S+)/
const POSTGRES_LINE =
  /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d+ UTC \[\d+\] (LOG|WARNING|ERROR|FATAL|PANIC|DETAIL|STATEMENT):\s*([\s\S]*)$/
const HTTP_REQUEST =
  /^http_request method=(\S+) path=(\S+) status=(\d+) duration_ms=([\d.]+)/
const HTTP_FAILED =
  /^http_request_failed method=(\S+) path=(\S+) duration_ms=([\d.]+)/

export function serviceLabel(service: string): string {
  return SERVICE_LABELS[service] ?? service
}

export function levelLabel(level: LogLevel | null): string {
  return level ? LEVEL_LABELS[level] : '—'
}

export function isHealthCheckEntry(entry: LogEntryView): boolean {
  return HEALTH_CHECK.test(entry.message)
}

function normalizeLevel(raw: string | null | undefined): LogLevel | null {
  switch (raw?.toUpperCase()) {
    case 'DEBUG':
    case 'TRACE':
      return 'DEBUG'
    case 'INFO':
    case 'LOG':
      return 'INFO'
    case 'WARN':
    case 'WARNING':
      return 'WARN'
    case 'ERROR':
    case 'CRITICAL':
    case 'FATAL':
    case 'PANIC':
      return 'ERROR'
    default:
      return null
  }
}

function formatNumber(value: string): string {
  return value.replace(/\.0+$/, '').replace(/(\.\d*?)0+$/, '$1')
}

function httpSummary(method: string, path: string, status: number, duration?: string): string {
  const result = status >= 400 ? '失败' : '成功'
  const suffix = duration
    ? `（${status}，耗时 ${formatNumber(duration)}ms）`
    : `（${status}）`
  return `请求 ${method} ${path} ${result}${suffix}`
}

function shortenId(value: string): string {
  if (UUID.test(value)) {
    return `${value.slice(0, 8)}…${value.slice(-4)}`
  }
  return value
}

function translateKeyValuePayload(payload: string): string {
  const first = /(?:^|\s)([A-Za-z_][\w]*)=/.exec(payload)
  if (!first) {
    return CJK.test(payload) ? payload : translateKnownEnglish(payload)
  }
  const base = payload.slice(0, first.index).trim()
  const rest = payload.slice(first.index).trim()
  const pairs: string[] = []
  for (const match of rest.matchAll(/([A-Za-z_][\w]*)=([^\s]+)/g)) {
    const key = match[1]!
    const rawValue = match[2]!
    const label = KEY_LABELS[key] ?? KEY_LABELS[key.toLowerCase()] ?? key
    let value = VALUE_LABELS[rawValue] ?? rawValue
    if (key.endsWith('_id')) {
      value = shortenId(value)
    }
    if (key === 'duration_ms' || key === 'took_ms') {
      value = `${formatNumber(value)}ms`
    }
    pairs.push(`${label} ${value}`)
  }
  const detail = pairs.join('，')
  if (base && CJK.test(base)) {
    return detail ? `${base}（${detail}）` : base
  }
  if (detail) {
    return detail
  }
  return translateKnownEnglish(payload)
}

function isoDurationLabel(value: string): string {
  const match = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$/.exec(value)
  if (!match) {
    return value
  }
  const parts: string[] = []
  if (match[1]) parts.push(`${match[1]} 小时`)
  if (match[2]) parts.push(`${match[2]} 分钟`)
  if (match[3]) parts.push(`${match[3]} 秒`)
  return parts.join(' ') || value
}

function translateKnownEnglish(text: string): string {
  const trimmed = text.trim()
  const rules: Array<[RegExp, (...groups: string[]) => string]> = [
    [/^Started \S+ in ([\d.]+) seconds.*$/, (s) => `应用启动完成（耗时 ${s} 秒）`],
    [/^Tomcat started on port (\d+) \((\w+)\) with context path '([^']*)'$/, (port, proto, path) =>
      `Web 服务已启动（端口 ${port}，${proto}，路径 ${path || '/'}）`],
    [/^Tomcat initialized with port (\d+) \((\w+)\)$/, (port, proto) => `Web 服务初始化（端口 ${port}，${proto}）`],
    [/^Completed initialization in (\d+) ms$/, (ms) => `请求分发组件初始化完成（耗时 ${ms}ms）`],
    [/^Initializing Spring DispatcherServlet\b.*$/, () => '正在初始化请求分发组件'],
    [/^Successfully validated (\d+) migrations.*$/, (n) => `数据库迁移校验通过（共 ${n} 个）`],
    [/^Current version of schema "([^"]+)": (\d+)$/, (_schema, version) => `当前数据库结构版本：${version}`],
    [/^Schema "([^"]+)" is up to date\. No migration necessary\.$/, () => '数据库结构已是最新，无需迁移'],
    [/^Database: jdbc:(\w+):\/\/[^/\s]+\/(\w+).*$/, (driver, db) => `已连接数据库：${db}（${driver}）`],
    [/^HikariPool-\d+ - Start completed\.$/, () => '数据库连接池启动完成'],
    [/^HikariPool-\d+ - Shutdown completed\.$/, () => '数据库连接池已关闭'],
    [/^Exposing (\d+) endpoint.*$/, (n) => `已暴露 ${n} 个监控端点`],
    [/^outOfOrder mode is active\..*$/, () => '已启用乱序迁移模式（仅用于演示环境）'],
    [
      /^Retention cleanup run: temporaryDeleted=(\d+), submittedDeleted=(\d+), failed=(\d+)$/,
      (a, b, c) => `录像保留清理完成（临时录像删除 ${a}，已提交录像删除 ${b}，失败 ${c}）`,
    ],
    [
      /^Session startup reconciliation marked (\d+) task session\(s\) failed$/,
      (n) => `启动会话对账完成（${n} 个任务会话标记为失败）`,
    ],
    [
      /^Recording retention scheduler started: initialDelay=(PT\S+), interval=(PT\S+)$/,
      (delay, interval) => `录像保留清理任务已启动（首次延迟 ${isoDurationLabel(delay)}，间隔 ${isoDurationLabel(interval)}）`,
    ],
    [
      /^Training maintenance scheduler started: auto_end=(.+?) template_reconcile=(.+?) cleanup=(.+)$/,
      (a, b, c) => `训练维护任务已启动（自动结束 ${a}，模板对账 ${b}，清理 ${c}）`,
    ],
    [/^Hibernate ORM core version .*$/, () => `数据访问框架 Hibernate 已加载`],
    [/^checkpoint starting: time$/, () => '数据库检查点开始（定时）'],
    [/^checkpoint complete: .*$/, () => '数据库检查点完成'],
    [/^database system was shut down at .*$/, () => '数据库服务已关闭'],
    [/^database system is ready to accept connections$/, () => '数据库已就绪，可接受连接'],
    [/^Ready to accept connections tcp$/, () => '缓存服务已就绪，可接受连接'],
  ]
  for (const [pattern, render] of rules) {
    const match = pattern.exec(trimmed)
    if (match) {
      return render(...match.slice(1).map((item) => item ?? ''))
    }
  }
  return trimmed
}

function translatePayload(payload: string): string {
  const trimmed = payload.trim()
  if (!trimmed) {
    return ''
  }
  const http = HTTP_REQUEST.exec(trimmed)
  if (http) {
    return httpSummary(http[1]!, http[2]!, Number(http[3]), http[4]!)
  }
  const failed = HTTP_FAILED.exec(trimmed)
  if (failed) {
    return `请求 ${failed[1]} ${failed[2]} 处理异常（耗时 ${formatNumber(failed[3]!)}ms）`
  }
  if (CJK.test(trimmed) || /(?:^|\s)[A-Za-z_][\w]*=/.test(trimmed)) {
    return translateKeyValuePayload(trimmed)
  }
  return translateKnownEnglish(trimmed)
}

export function formatLogEntry(entry: LogEntryView): FormattedLogEntry {
  const message = entry.message ?? ''
  let parsedLevel: LogLevel | null = null
  let payload = message

  const java = JAVA_LINE.exec(message)
  if (java) {
    parsedLevel = normalizeLevel(java[1])
    payload = java[3]!
  } else {
    const python = PY_LINE.exec(message)
    if (python) {
      parsedLevel = normalizeLevel(python[1])
      payload = python[4]!
    } else {
      const uvicorn = UVICORN_LINE.exec(message)
      if (uvicorn) {
        parsedLevel = normalizeLevel(uvicorn[1])
        const status = Number(uvicorn[4])
        payload = httpSummary(uvicorn[2]!, uvicorn[3]!, status)
      } else {
        const nginx = NGINX_LINE.exec(message)
        if (nginx) {
          const seconds = Number(nginx[4])
          const durationMs = Number.isFinite(seconds) ? `${Math.round(seconds * 1000)}` : undefined
          payload = httpSummary(nginx[1]!, nginx[2]!, Number(nginx[3]), durationMs)
        } else {
          const postgres = POSTGRES_LINE.exec(message)
          if (postgres) {
            parsedLevel = normalizeLevel(postgres[1])
            payload = postgres[2]!
          }
        }
      }
    }
  }

  const level = entry.level ?? parsedLevel
  const summary = translatePayload(payload) || message
  return {
    serviceLabel: serviceLabel(entry.service),
    level,
    levelLabel: levelLabel(level),
    summary,
    isHealthCheck: HEALTH_CHECK.test(message),
  }
}
