import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import CourseCreatePage from './CourseCreatePage.vue'
import { createCourse, listTeacherCandidates } from '../../api/courses'
import { listPublicMajors, me } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'

vi.mock('../../api/courses', () => ({
  createCourse: vi.fn(),
  listTeacherCandidates: vi.fn(),
}))

vi.mock('../../api/auth', () => ({
  listPublicMajors: vi.fn(),
  me: vi.fn(),
}))

const routes: RouteRecordRaw[] = [
  { path: '/', name: 'home', component: { template: '<div />' } },
  { path: '/courses/:courseId', name: 'course-detail', component: { template: '<div />' } },
]

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes })
  const pinia = createPinia()
  await router.push('/')
  await router.isReady()

  const auth = useAuthStore(pinia)
  auth.accountId = 'teacher-1'
  auth.schoolId = 'school-1'
  auth.accountType = 'TEACHER'

  const wrapper = mount(CourseCreatePage, {
    global: { plugins: [router, pinia] },
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.clearAllMocks()
  document.body.innerHTML = ''
  vi.mocked(listPublicMajors).mockResolvedValue([
    { id: 'major-1', name: '汉语言文学（师范）', active: true },
    { id: 'major-2', name: '学科教学（语文）', active: true },
  ])
  vi.mocked(me).mockResolvedValue({
    account_id: 'teacher-1',
    username: '王宁',
    account_type: 'TEACHER',
    school_id: 'school-1',
    school_name: '示例师范大学',
    student: null,
    teacher: { majors: [{ id: 'major-1', name: '汉语言文学（师范）' }] },
  } as never)
  vi.mocked(listTeacherCandidates).mockResolvedValue([
    { account_id: 'teacher-2', username: '李静' },
  ])
  vi.mocked(createCourse).mockResolvedValue({ id: 'course-1' } as never)
})

describe('CourseCreatePage', () => {
  it('按原型渲染创建页分节并加载本校专业', async () => {
    const { wrapper } = await mountPage()

    expect(wrapper.text()).toContain('创建学生课程')
    expect(wrapper.text()).toContain('基本信息')
    expect(wrapper.text()).toContain('学生范围')
    expect(wrapper.text()).toContain('老师组')
    expect(wrapper.text()).toContain('课程预览')
    expect(wrapper.text()).toContain('专业范围用于课程分类与教师校验，学生可跨专业加入')
    expect(wrapper.text()).toContain('汉语言文学（师范）')
    expect(wrapper.text()).not.toContain('学科教学（语文）')
    expect(listPublicMajors).toHaveBeenCalledWith('school-1')
  })

  it('填写名称并选择专业后确认创建，按后端契约提交', async () => {
    const { wrapper } = await mountPage()

    await wrapper.find('input[placeholder="例如：2026 级语文教学论"]').setValue('语文教学论')
    const majorButton = wrapper.findAll('button').find((item) => item.text().includes('汉语言文学（师范）'))
    await majorButton?.trigger('click')
    await flushPromises()

    const createButton = wrapper.findAll('button').find((item) => item.text().includes('创建课程'))
    expect(createButton?.attributes('disabled')).toBeUndefined()
    await createButton?.trigger('click')
    await flushPromises()

    const confirmButton = [...document.body.querySelectorAll('button')].find((item) =>
      item.textContent?.includes('确认创建'),
    )
    expect(confirmButton).toBeTruthy()
    confirmButton?.click()
    await flushPromises()

    expect(createCourse).toHaveBeenCalledWith({
      name: '语文教学论',
      code: null,
      description: null,
      major_ids: ['major-1'],
      teacher_ids: [],
      end_at: null,
    })
  })
})
