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

it('renders fetched log entries', async () => {
  mockedQuery.mockResolvedValue({
    entries: [{
      timestamp: '2026-12-14T10:00:00Z',
      service: 'app',
      stream: 'stdout',
      level: 'INFO',
      trace_id: 'abc123',
      message: 'http_request status=200',
    }],
    has_more: false,
    next_to: null,
  })

  const wrapper = mountPage()
  await flushPromises()

  expect(mockedQuery).toHaveBeenCalled()
  expect(wrapper.text()).toContain('http_request status=200')
  expect(wrapper.text()).toContain('abc123')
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
