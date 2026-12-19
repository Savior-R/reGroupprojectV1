import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import { getDashboardOverview } from '../../api/systemDashboard'
import DashboardView from './DashboardView.vue'

const chartMock = {
  setOption: vi.fn(),
  resize: vi.fn(),
  dispose: vi.fn(),
}

vi.mock('echarts/core', () => ({
  use: vi.fn(),
  init: vi.fn(() => chartMock),
}))
vi.mock('echarts/charts', () => ({ LineChart: {}, BarChart: {}, PieChart: {} }))
vi.mock('echarts/components', () => ({ GridComponent: {}, LegendComponent: {}, TooltipComponent: {} }))
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {} }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('../../api/systemDashboard', () => ({ getDashboardOverview: vi.fn() }))

const mockedOverview = vi.mocked(getDashboardOverview)

function payload(days = 7) {
  return {
    generated_at: '2026-12-15T08:00:00Z',
    days,
    counts: {
      schools: 2,
      accounts: 19,
      students: 12,
      teachers: 3,
      school_admins: 2,
      system_admins: 1,
      courses: 4,
      active_courses: 4,
      archived_courses: 0,
      tasks: 3,
      published_tasks: 2,
      closed_tasks: 1,
      sessions: 8,
      submissions: 5,
      evaluations: 4,
      evaluations_completed: 2,
      evaluations_partial: 1,
      evaluations_failed: 0,
      evaluations_pending: 1,
      training_records: 6,
      questions: 10,
    },
    trends: {
      labels: ['2026-12-09', '2026-12-10', '2026-12-11', '2026-12-12', '2026-12-13', '2026-12-14', '2026-12-15'],
      accounts: [0, 1, 0, 2, 0, 0, 1],
      courses: [0, 0, 1, 0, 0, 0, 1],
      submissions: [0, 0, 0, 1, 1, 0, 2],
      evaluations: [0, 0, 0, 0, 1, 0, 3],
    },
    accounts_by_role: [
      { key: 'student', value: 12 },
      { key: 'teacher', value: 3 },
      { key: 'admin', value: 2 },
      { key: 'system_admin', value: 1 },
    ],
    tasks_by_mode: [
      { key: 'free', value: 2 },
      { key: 'scenario', value: 1 },
    ],
    evaluations_by_status: [
      { key: 'completed', value: 2 },
      { key: 'pending', value: 1 },
    ],
    top_schools: [
      { school_id: 's1', school_name: '示范师范大学', accounts: 10, courses: 3, submissions: 5 },
    ],
  }
}

function mountPage() {
  return mount(DashboardView, {
    global: {
      stubs: {
        RouterLink: { template: '<a><slot /></a>' },
      },
    },
  })
}

beforeEach(() => {
  vi.clearAllMocks()
})

it('renders overview metrics, charts and top schools', async () => {
  mockedOverview.mockResolvedValue(payload())
  const wrapper = mountPage()
  await flushPromises()

  expect(mockedOverview).toHaveBeenCalledWith(7)
  expect(wrapper.text()).toContain('教学运行数据大屏')
  expect(wrapper.text()).toContain('学校总数')
  expect(wrapper.text()).toContain('示范师范大学')
  expect(wrapper.text()).toContain('AI 评测')
  expect(chartMock.setOption).toHaveBeenCalledTimes(4)
  wrapper.unmount()
})

it('reloads with 30 days when range changes', async () => {
  mockedOverview.mockResolvedValue(payload())
  const wrapper = mountPage()
  await flushPromises()
  mockedOverview.mockReset()
  mockedOverview.mockResolvedValue(payload(30))

  const rangeButton = wrapper.findAll('button').find((button) => button.text() === '近 30 天')
  expect(rangeButton).toBeTruthy()
  await rangeButton!.trigger('click')
  await flushPromises()

  expect(mockedOverview).toHaveBeenCalledWith(30)
  wrapper.unmount()
})

it('shows an error banner when the overview request fails', async () => {
  mockedOverview.mockRejectedValue(new Error('数据服务暂不可用'))
  const wrapper = mountPage()
  await flushPromises()

  expect(wrapper.text()).toContain('数据服务暂不可用')
  expect(wrapper.find('[role="alert"]').exists()).toBe(true)
  wrapper.unmount()
})
