import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import CourseJoinPage from './CourseJoinPage.vue'
import { getCourse, joinCourse } from '../../api/courses'
import type { CourseDetailView } from '../../api/courses'

vi.mock('../../api/courses', () => ({
  getCourse: vi.fn(),
  joinCourse: vi.fn(),
}))

const routes: RouteRecordRaw[] = [
  { path: '/courses', name: 'courses', component: { template: '<div />' } },
  { path: '/courses/:courseId', name: 'course-detail', component: { template: '<div />' } },
  { path: '/courses/:courseId/join', name: 'course-join', component: { template: '<div />' } },
]

const course: CourseDetailView = {
  id: 'course-1',
  name: '语文教学论',
  code: 'CN-101',
  description: '面向师范生的语文教学法课程。',
  status: 'active',
  ended: false,
  end_at: '2027-01-15T00:00:00',
  majors: [{ id: 'major-1', name: '汉语言文学' }],
  teachers: [{ account_id: 'teacher-1', username: '王宁' }],
  student_count: 32,
  joined: false,
  can_manage: false,
  school_id: 'school-1',
  created_by: 'teacher-1',
  archived_at: null,
  created_at: '2026-08-20T10:14:00',
  can_join: true,
  can_leave: false,
  can_archive: false,
  can_restore: false,
}

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes })
  const pinia = createPinia()
  await router.push('/courses/course-1/join')
  await router.isReady()

  const wrapper = mount(CourseJoinPage, {
    global: { plugins: [router, pinia] },
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(getCourse).mockResolvedValue(course)
  vi.mocked(joinCourse).mockResolvedValue(undefined)
})

describe('CourseJoinPage', () => {
  it('展示课程概览并通过加入按钮进入课程', async () => {
    const { wrapper, router } = await mountPage()

    expect(wrapper.text()).toContain('语文教学论')
    expect(wrapper.text()).toContain('汉语言文学')
    expect(wrapper.text()).toContain('王宁')
    expect(wrapper.text()).toContain('加入课程')

    const button = wrapper.findAll('button').find((item) => item.text().includes('加入课程'))
    expect(button).toBeTruthy()
    await button?.trigger('click')
    await flushPromises()

    expect(joinCourse).toHaveBeenCalledWith('course-1')
    expect(router.currentRoute.value.name).toBe('course-detail')
  })

  it('已加入课程直接回到详情，不展示加入操作', async () => {
    vi.mocked(getCourse).mockResolvedValue({ ...course, joined: true, can_join: false })
    const { router } = await mountPage()

    expect(router.currentRoute.value.name).toBe('course-detail')
  })
})
