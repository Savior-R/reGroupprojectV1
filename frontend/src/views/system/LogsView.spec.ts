import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElSelect } from 'element-plus'
import { beforeEach, expect, it, vi } from 'vitest'
import { queryLogs } from '../../api/logs'
import LogsView from './LogsView.vue'

vi.mock('../../api/logs', () => ({ queryLogs: vi.fn() }))

const mockedQuery = vi.mocked(queryLogs)

function mountPage() {
  return mount(LogsView, { global: { plugins: [ElementPlus] } })
}

beforeEach(() => {
  vi.clearAllMocks()
})

it('renders fetched log entries as Chinese summaries', async () => {
  mockedQuery.mockResolvedValue({
    entries: [{
      timestamp: '2026-12-14T10:00:00Z',
      service: 'app',
      stream: 'stdout',
      level: 'INFO',
      trace_id: 'abc123',
      message:
        '2026-12-14 10:00:00.000 INFO  [http-nio-8080-exec-1] [trace_id=abc123] '
        + 'c.s.s.infrastructure.web.TraceIdFilter - http_request method=GET '
        + 'path=/api/v1/courses status=200 duration_ms=4',
    }],
    has_more: false,
    next_to: null,
  })

  const wrapper = mountPage()
  await flushPromises()

  expect(mockedQuery).toHaveBeenCalled()
  expect(wrapper.text()).toContain('请求 GET /api/v1/courses 成功（200，耗时 4ms）')
  expect(wrapper.text()).toContain('应用')
  expect(wrapper.text()).toContain('abc123')
  wrapper.unmount()
})

it('hides health checks by default and shows them when toggled', async () => {
  mockedQuery.mockResolvedValue({
    entries: [
      {
        timestamp: '2026-12-14T10:00:00Z',
        service: 'app',
        stream: 'stdout',
        level: 'INFO',
        trace_id: 'abc123',
        message: '2026-12-14 10:00:00.000 INFO [main] [trace_id=] c.s.X - GET /actuator/health status=200',
      },
      {
        timestamp: '2026-12-14T09:59:00Z',
        service: 'ai',
        stream: 'stdout',
        level: null,
        trace_id: null,
        message: 'INFO:     127.0.0.1:44088 - "GET /healthz HTTP/1.1" 200 OK',
      },
    ],
    has_more: false,
    next_to: null,
  })

  const wrapper = mountPage()
  await flushPromises()

  expect(wrapper.text()).not.toContain('GET /healthz 成功')
  expect(wrapper.text()).toContain('已隐藏 2 条健康检查')

  const showHealth = wrapper.findAll('input[type="checkbox"]')[1]!
  await showHealth.setValue(false)
  await flushPromises()

  expect(wrapper.text()).toContain('请求 GET /healthz 成功（200）')
  wrapper.unmount()
})

it('shows an error state when the query fails', async () => {
  mockedQuery.mockRejectedValue(new Error('日志服务暂不可用'))

  const wrapper = mountPage()
  await flushPromises()

  expect(wrapper.text()).toContain('日志服务暂不可用')
  wrapper.unmount()
})

it('reloads when the service filter changes', async () => {
  mockedQuery.mockResolvedValue({ entries: [], has_more: false, next_to: null })

  const wrapper = mountPage()
  await flushPromises()
  expect(mockedQuery).toHaveBeenCalledTimes(1)

  const serviceSelect = wrapper.findAllComponents(ElSelect)[0]!
  serviceSelect.vm.$emit('update:modelValue', ['ai'])
  await flushPromises()

  expect(mockedQuery).toHaveBeenCalledTimes(2)
  wrapper.unmount()
})

function javaEntry(timestamp: string, path: string, traceId = 'abc123') {
  return {
    timestamp,
    service: 'app',
    stream: 'stdout',
    level: 'INFO' as const,
    trace_id: traceId,
    message:
      `2026-12-14 10:00:00.000 INFO  [http-nio-8080-exec-1] [trace_id=${traceId}] `
      + `c.s.s.infrastructure.web.TraceIdFilter - http_request method=GET path=${path} `
      + 'status=200 duration_ms=4',
  }
}

it('keeps the older cursor across auto-refresh and uses has_more', async () => {
  vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
  try {
    const newest = javaEntry('2026-12-14T10:00:00Z', '/api/v1/courses')
    mockedQuery
      .mockResolvedValueOnce({
        entries: [newest],
        has_more: true,
        next_to: '2026-12-14T09:00:00Z',
      })
      .mockResolvedValueOnce({
        entries: [javaEntry('2026-12-14T09:00:00Z', '/api/v1/older')],
        has_more: true,
        next_to: '2026-12-14T08:00:00Z',
      })
      .mockResolvedValueOnce({
        entries: [newest],
        has_more: false,
        next_to: '2026-12-14T10:30:00Z',
      })
      .mockResolvedValueOnce({
        entries: [javaEntry('2026-12-14T08:00:00Z', '/api/v1/oldest')],
        has_more: false,
        next_to: null,
      })

    const wrapper = mountPage()
    await flushPromises()

    const olderButton = () =>
      wrapper.findAll('button').find((button) => button.text().includes('加载更早'))!
    expect(olderButton().attributes('disabled')).toBeUndefined()

    await olderButton().trigger('click')
    await flushPromises()
    expect(mockedQuery.mock.calls[1]![0]).toEqual(
      expect.objectContaining({ to: '2026-12-14T09:00:00Z' }),
    )

    vi.advanceTimersByTime(5000)
    await flushPromises()
    expect(mockedQuery).toHaveBeenCalledTimes(3)
    expect(olderButton().attributes('disabled')).toBeUndefined()

    await olderButton().trigger('click')
    await flushPromises()
    expect(mockedQuery.mock.calls[3]![0]).toEqual(
      expect.objectContaining({ to: '2026-12-14T08:00:00Z' }),
    )
    expect(olderButton().attributes('disabled')).toBeDefined()
    wrapper.unmount()
  } finally {
    vi.useRealTimers()
  }
})

it('keeps rendered entries when a refresh fails', async () => {
  mockedQuery
    .mockResolvedValueOnce({
      entries: [javaEntry('2026-12-14T10:00:00Z', '/api/v1/courses')],
      has_more: false,
      next_to: null,
    })
    .mockRejectedValueOnce(new Error('日志服务暂不可用'))

  const wrapper = mountPage()
  await flushPromises()
  expect(wrapper.text()).toContain('请求 GET /api/v1/courses 成功（200，耗时 4ms）')

  const refreshButton = wrapper.findAll('button').find((button) => button.text().trim() === '刷新')!
  await refreshButton.trigger('click')
  await flushPromises()

  expect(wrapper.text()).toContain('请求 GET /api/v1/courses 成功（200，耗时 4ms）')
  expect(wrapper.text()).toContain('日志服务暂不可用')
  wrapper.unmount()
})
