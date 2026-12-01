/**
 * 前端统一日志（09 §8.2、16-日志与可观测）。
 *
 * 约定：
 * - 页面不直接调用 `console.*`，统一 `createLogger('scope')`，事件名用 snake_case；
 * - 生产默认 info；开发默认 debug；`VITE_LOG_LEVEL` 可覆盖；
 * - 上下文里 token / password / secret / authorization / cookie 等键自动脱敏；
 * - 不记录完整响应体、表单内容或 URL query。
 */

const LEVEL_WEIGHT = {
  debug: 10,
  info: 20,
  warn: 30,
  error: 40,
} as const

export type LogLevel = keyof typeof LEVEL_WEIGHT
export type LogContext = Record<string, unknown>

const SENSITIVE_KEY = /(token|password|secret|authorization|cookie|credential)/i
const REDACTED = '[REDACTED]'

function configuredLevel(): LogLevel {
  const raw = import.meta.env.VITE_LOG_LEVEL?.toLowerCase()
  if (raw && raw in LEVEL_WEIGHT) {
    return raw as LogLevel
  }
  // 测试环境默认 warn，避免用例输出被访问日志淹没。
  if (import.meta.env.MODE === 'test') {
    return 'warn'
  }
  return import.meta.env.DEV ? 'debug' : 'info'
}

function sanitize(context: LogContext = {}): LogContext {
  const safe: LogContext = {}
  for (const [key, value] of Object.entries(context)) {
    safe[key] = SENSITIVE_KEY.test(key) ? REDACTED : value
  }
  return safe
}

function emit(level: LogLevel, scope: string, event: string, context?: LogContext): void {
  if (LEVEL_WEIGHT[level] < LEVEL_WEIGHT[configuredLevel()]) {
    return
  }
  const entry: LogContext = {
    ts: new Date().toISOString(),
    level,
    scope,
    event,
    ...sanitize(context),
  }
  const formatted = `[${scope}] ${event}`
  if (level === 'error') {
    console.error(formatted, entry)
  } else if (level === 'warn') {
    console.warn(formatted, entry)
  } else {
    console.log(formatted, entry)
  }
}

export interface Logger {
  debug(event: string, context?: LogContext): void
  info(event: string, context?: LogContext): void
  warn(event: string, context?: LogContext): void
  error(event: string, context?: LogContext): void
}

export function createLogger(scope: string): Logger {
  return {
    debug: (event, context) => emit('debug', scope, event, context),
    info: (event, context) => emit('info', scope, event, context),
    warn: (event, context) => emit('warn', scope, event, context),
    error: (event, context) => emit('error', scope, event, context),
  }
}

/** 应用级 logger（全局错误、启动信息）。 */
export const logger = createLogger('app')
