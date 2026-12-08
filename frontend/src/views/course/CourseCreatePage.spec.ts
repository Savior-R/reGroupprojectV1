import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import ElementPlus from 'element-plus'
import CourseCreatePage from './CourseCreatePage.vue'
import { addTeacher, createCourse } from '../../api/courses'
import { listPublicMajors } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'

vi.mock('../../api/courses', () => ({
  createCourse: vi.fn(),
  addTeacher: vi.fn(),
}))

vi.mock('../../api/auth', () => ({
  listPublicMajors: vi.fn(),
}))

const routes: RouteRecordRaw[] = [
  { path: '/', name: 'home', component: { template: '<div />' } },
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
    global: { plugins: [router, pinia, ElementPlus] },
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(listPublicMajors).mockResolvedValue([
    { id: 'major-1', name: '汉语言文学（师范）', active: true },
    { id: 'major-2', name: '学科教学（语文）', active: true },
  ])
  vi.mocked(createCourse).mockResolvedValue({ id: 'course-1' } as never)
  vi.mocked(addTeacher).mockResolvedValue(undefined)
})

describe('CourseCreatePage', () => {
  it('渲染创建页分节并加载本校专业', async () => {
    const { wrapper } = await mountPage()

    expect(wrapper.text()).toContain('创建学生课程')
    expect(wrapper.text()).toContain('学生范围')
    expect(wrapper.text()).toContain('老师组')
    expect(wrapper.text()).toContain('课程预览')
    expect(listPublicMajors).toHaveBeenCalledWith('school-1')
  })

  it('缺少课程名称时给出校验提示且不提交', async () => {
    const { wrapper } = await mountPage()

    const button = wrapper.findAll('button').find((item) => item.text() === '创建课程')
    expect(button).toBeTruthy()
    await button?.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('请填写课程名称')
    expect(createCourse).not.toHaveBeenCalled()
  })
})
