import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import { querySystemAudit } from '../../api/systemAudit'
import AuditView from './AuditView.vue'

vi.mock('../../api/systemAudit', () => ({ querySystemAudit: vi.fn() }))

const mockedQuery = vi.mocked(querySystemAudit)

const AppDrawerStub = {
  props: ['modelValue', 'title', 'subtitle'],
  template: '<div v-if="modelValue" class="drawer-stub"><slot /></div>',
}

function mountPage() {
  return mount(AuditView, {
    global: {
      stubs: {
        AppDrawer: AppDrawerStub,
      },
    },
  })
}

function result(category: 'login' | 'course' | 'classroom', entries: unknown[]) {
  return {
    generated_at: '2026-12-19T08:00:00Z',
    category,
    limit: 100,
    entries,
  }
}

beforeEach(() => {
  vi.clearAllMocks()
})

it('renders login audit entries and opens the detail drawer', async () => {
  mockedQuery.mockResolvedValue(result('login', [{
    id: 'e1',
    category: 'login',
    occurred_at: '2026-12-19T08:00:00Z',
    actor: 'sysadmin',
    action: 'login',
    summary: '登录成功（密码）',
    detail: {
      success: true,
      ip: '172.20.0.1',
      user_agent: 'Mozilla/5.0',
      account_id: '20000000-0000-0000-0000-000000000999',
    },
  }]) as never)

  const wrapper = mountPage()
  await flushPromises()

  expect(mockedQuery).toHaveBeenCalledWith(expect.objectContaining({ category: 'login', limit: 100 }))
  expect(wrapper.text()).toContain('审计日志')
  expect(wrapper.text()).toContain('sysadmin')
  expect(wrapper.text()).toContain('登录成功（密码）')
  expect(wrapper.text()).toContain('IP 172.20.0.1')

  const detailButton = wrapper.findAll('button').find((button) => button.text() === '详情')
  await detailButton!.trigger('click')
  expect(wrapper.find('.drawer-stub').exists()).toBe(true)
  expect(wrapper.text()).toContain('User-Agent')
  expect(wrapper.text()).toContain('Mozilla/5.0')
  wrapper.unmount()
})

it('switches to course audit and renders course-specific fields', async () => {
  mockedQuery.mockImplementation(async (params) => {
    if (params.category === 'course') {
      return result('course', [{
        id: 'c1',
        category: 'course',
        occurred_at: '2026-12-18T08:00:00Z',
        actor: 'teacher.a1',
        action: 'COURSE_UPDATED',
        summary: '修改课程结束日期',
        detail: { course_name: '语文教学论', course_id: 'course-1' },
      }]) as never
    }
    return result('login', []) as never
  })

  const wrapper = mountPage()
  await flushPromises()
  expect(wrapper.text()).toContain('暂无审计记录')

  const courseTab = wrapper.findAll('[role="tab"]').find((tab) => tab.text().includes('课程审计'))
  await courseTab!.trigger('click')
  await flushPromises()

  expect(mockedQuery).toHaveBeenLastCalledWith(expect.objectContaining({ category: 'course' }))
  expect(wrapper.text()).toContain('修改课程结束日期')
  expect(wrapper.text()).toContain('语文教学论')
  wrapper.unmount()
})

it('renders classroom payload detail and shows an error state on failure', async () => {
  mockedQuery.mockRejectedValueOnce(new Error('审计服务暂不可用'))
  const wrapper = mountPage()
  await flushPromises()
  expect(wrapper.text()).toContain('审计服务暂不可用')
  wrapper.unmount()

  mockedQuery.mockResolvedValue(result('classroom', [{
    id: 'cl1',
    category: 'classroom',
    occurred_at: '2026-12-18T08:00:00Z',
    actor: 'teacher',
    action: 'classroom.state_changed',
    summary: '课堂阶段切换（lecturing → qa）',
    detail: {
      session_id: '01a28e36-a424-7fbe-9450-83632ef29753',
      seq: 8,
      payload: { from: 'lecturing', to: 'qa' },
    },
  }]) as never)

  const wrapper2 = mountPage()
  await flushPromises()
  const classroomTab = wrapper2.findAll('[role="tab"]').find((tab) => tab.text().includes('课堂事件'))
  await classroomTab!.trigger('click')
  await flushPromises()

  expect(wrapper2.text()).toContain('课堂阶段切换（lecturing → qa）')
  const detailButton = wrapper2.findAll('button').find((button) => button.text() === '详情')
  await detailButton!.trigger('click')
  expect(wrapper2.text()).toContain('"from": "lecturing"')
  expect(wrapper2.text()).toContain('"to": "qa"')
  wrapper2.unmount()
})
