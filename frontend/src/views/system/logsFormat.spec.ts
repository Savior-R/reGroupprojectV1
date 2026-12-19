import { expect, it } from 'vitest'
import type { LogEntryView } from '../../api/logs'
import { formatLogEntry, isHealthCheckEntry, levelLabel, serviceLabel } from './logsFormat'

function entry(overrides: Partial<LogEntryView> = {}): LogEntryView {
  return {
    timestamp: '2026-12-15T06:20:00Z',
    service: 'app',
    stream: 'stdout',
    level: 'INFO',
    trace_id: 'abc123',
    message: 'hello',
    ...overrides,
  }
}

it('formats Java HTTP access logs into a Chinese summary', () => {
  const view = formatLogEntry(entry({
    message:
      '2026-12-15 06:20:22.600 INFO  [http-nio-8080-exec-3] [trace_id=abc] '
      + 'c.s.s.infrastructure.web.TraceIdFilter - http_request method=GET '
      + 'path=/api/v1/notifications/unread-count status=200 duration_ms=4.0',
  }))

  expect(view.serviceLabel).toBe('应用')
  expect(view.levelLabel).toBe('信息')
  expect(view.summary).toBe('请求 GET /api/v1/notifications/unread-count 成功（200，耗时 4ms）')
  expect(view.isHealthCheck).toBe(false)
})

it('formats business logs with Chinese labels and shortened ids', () => {
  const view = formatLogEntry(entry({
    message:
      '2026-12-15 06:21:14.736 INFO  [http-nio-8080-exec-2] [trace_id=abc] '
      + 'c.s.m.application.AuthApplicationService - 密码登录成功 '
      + 'account_id=20000000-0000-0000-0000-000000000001 method=password',
  }))

  expect(view.summary).toBe('密码登录成功（账号 20000000…0001，方式 密码）')
})

it('formats Python uvicorn access logs and infers level', () => {
  const view = formatLogEntry(entry({
    service: 'ai',
    level: null,
    message: 'INFO:     127.0.0.1:44088 - "GET /healthz HTTP/1.1" 200 OK',
  }))

  expect(view.serviceLabel).toBe('AI')
  expect(view.level).toBe('INFO')
  expect(view.summary).toBe('请求 GET /healthz 成功（200）')
  expect(view.isHealthCheck).toBe(true)
})

it('formats Python application access logs', () => {
  const view = formatLogEntry(entry({
    service: 'ai',
    level: null,
    message:
      '2026-12-15 06:20:22,600 INFO app.request request_id=trace-1 '
      + 'http_request method=POST path=/internal/v1/ocr status=503 duration_ms=412.3',
  }))

  expect(view.level).toBe('INFO')
  expect(view.summary).toBe('请求 POST /internal/v1/ocr 失败（503，耗时 412.3ms）')
})

it('keeps unknown raw lines readable and exposes service / level labels', () => {
  const raw = 'HHH000489: No JTA platform available'
  const view = formatLogEntry(entry({ message: raw, level: 'WARN' }))

  expect(view.summary).toBe(raw)
  expect(view.levelLabel).toBe('警告')
  expect(serviceLabel('eval-worker')).toBe('评测')
  expect(levelLabel(null)).toBe('—')
})

it('detects health check lines across services', () => {
  expect(isHealthCheckEntry(entry({ message: 'GET /actuator/health 200' }))).toBe(true)
  expect(isHealthCheckEntry(entry({ message: 'GET /api/v1/courses 200' }))).toBe(false)
})

it('formats Hikari pool shutdown into a Chinese summary', () => {
  const view = formatLogEntry(entry({
    message: '2026-12-19 10:01:51.000 INFO  [SpringApplicationShutdownHook] com.zaxxer.hikari.HikariDataSource - HikariPool-1 - Shutdown completed.',
  }))

  expect(view.summary).toBe('数据库连接池已关闭')
})
