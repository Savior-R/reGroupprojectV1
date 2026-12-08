/** 前后端统一链路头；浏览器生成后由 Nginx / Java / Python 沿用。 */
export const TRACE_HEADER = 'X-Trace-Id'

export function createTraceId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `web-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}
