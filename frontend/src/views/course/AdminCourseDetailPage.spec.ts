import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import ElementPlus from 'element-plus'
import AdminCourseDetailPage from './AdminCourseDetailPage.vue'
import {
  archiveCourse,
  getCourse,
  listStudents,
  listTeachers,
  restoreCourse,
  updateCourse,
} from '../../api/courses'
import type { CourseDetailView } from '../../api/courses'
import { useAuthStore } from '../../stores/auth'

vi.mock('../../api/courses', () => ({
  getCourse: vi.fn(),
  listTeachers: vi.fn(),
  listStudents: vi.fn(),
  updateCourse: vi.fn(),
  archiveCourse: vi.fn(),
  restoreCourse: vi.fn(),
}))

const routes: RouteRecordRaw[] = [
  {
    path: '/admin/courses/:courseId',
    name: 'admin-course-detail',
    component: { template: '<div />' },
  },
]

const course: CourseDetailView = {
  id: 'course-1',
  name: '语文教学论',
  code: 'CN-101',
  description: null,
  status: 'active',
  ended: false,
  end_at: '2027-01-15T00:00:00',
  majors: [{ id: 'major-1', name: '汉语言文学（师范）' }],
  teachers: [{ account_id: 'teacher-1', username: '王宁' }],
  student_count: 1,
  joined: false,
  can_manage: true,
  school_id: 'school-1',
  created_by: 'teacher-1',
  archived_at: null,
  created_at: '2026-08-20T10:14:00',
  can_join: false,
  can_leave: false,
  can_archive: true,
  can_restore: false,
}

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes })
  const pinia = createPinia()
  await router.push('/admin/courses/course-1')
  await router.isReady()

  const auth = useAuthStore(pinia)
  auth.accountId = 'admin-1'
  auth.schoolId = 'school-1'
  auth.accountType = 'ADMIN'

  const wrapper = mount(AdminCourseDetailPage, {
    global: { plugins: [router, pinia, ElementPlus] },
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(getCourse).mockResolvedValue(course)
  vi.mocked(listTeachers).mockResolvedValue([
    {
      account_id: 'teacher-1',
      username: '王宁',
      status: 'active',
      joined_at: '2026-08-20T10:14:00',
      left_at: null,
    },
  ])
  vi.mocked(listStudents).mockResolvedValue({
    items: [
      {
        account_id: 'student-1',
        username: '林小雨',
        class_id: 'class-1',
        class_name: '语文2401',
        join_method: 'self',
        status: 'active',
        joined_at: '2026-09-01T08:00:00',
        left_at: null,
      },
    ],
    total: 1,
    page: 1,
    size: 20,
  })
  vi.mocked(updateCourse).mockResolvedValue(course)
  vi.mocked(archiveCourse).mockResolvedValue(undefined)
  vi.mocked(restoreCourse).mockResolvedValue(undefined)
})

describe('AdminCourseDetailPage', () => {
  it('加载课程、老师组与学生名单', async () => {
    const { wrapper } = await mountPage()

    expect(getCourse).toHaveBeenCalledWith('course-1')
    expect(listTeachers).toHaveBeenCalledWith('course-1')
    expect(listStudents).toHaveBeenCalledWith('course-1', { page: 1, size: 20 })

    expect(wrapper.text()).toContain('语文教学论')
    expect(wrapper.text()).toContain('汉语言文学（师范）')
  })

  it('切到学生页签后渲染名单', async () => {
    const { wrapper } = await mountPage()

    const tab = wrapper.findAll('[role="tab"]').find((item) => item.text().includes('学生'))
    await tab?.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('林小雨')
    expect(wrapper.text()).toContain('语文2401')
  })
})
