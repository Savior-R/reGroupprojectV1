import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createMemoryHistory, createRouter } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import TeacherTaskEditorPage from './TeacherTaskEditorPage.vue'
import { getCourse } from '../../api/courses'
import { createTask, getTeacherTask, updateTask, closeTask } from '../../api/tasks'
import { listCategories, listQuestions } from '../question/api'
import { getTaskTemplateConfig, listMyTemplates } from '../training/api'
import { ApiError } from '../../types/api'

vi.mock('../../api/courses', () => ({
  getCourse: vi.fn(),
}))

vi.mock('../../api/tasks', () => ({
  createTask: vi.fn(),
  getTeacherTask: vi.fn(),
  updateTask: vi.fn(),
  closeTask: vi.fn(),
}))

vi.mock('../question/api', () => ({
  listCategories: vi.fn(),
  listQuestions: vi.fn(),
}))

vi.mock('../training/api', () => ({
  getTaskTemplateConfig: vi.fn(),
  listMyTemplates: vi.fn(),
}))

const COURSE_ID = 'course-empty'

const routes: RouteRecordRaw[] = [
  {
    path: '/teacher/courses/:courseId/tasks',
    name: 'teacher-tasks',
    component: { template: '<div />' },
  },
  {
    path: '/teacher/courses/:courseId/tasks/new',
    name: 'teacher-task-new',
    component: TeacherTaskEditorPage,
  },
]

async function mountPage() {
  const router = createRouter({ history: createMemoryHistory(), routes })
  await router.push(`/teacher/courses/${COURSE_ID}/tasks/new`)
  await router.isReady()
  const wrapper = mount(TeacherTaskEditorPage, {
    global: { plugins: [router] },
    attachTo: document.body,
  })
  await flushPromises()
  return { wrapper, router }
}

function fillMaterial(wrapper: Awaited<ReturnType<typeof mountPage>>['wrapper']): void {
  const input = wrapper.find('input[type="file"]')
  const file = new File(['荷塘月色课文内容'], '荷塘月色.txt', { type: 'text/plain' })
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  void input.trigger('change')
}

beforeEach(() => {
  vi.clearAllMocks()
  document.body.innerHTML = ''
  vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
  vi.spyOn(ElMessage, 'success').mockImplementation(() => undefined as never)
  vi.spyOn(ElMessage, 'warning').mockImplementation(() => undefined as never)
  vi.spyOn(ElMessage, 'error').mockImplementation(() => undefined as never)
  vi.mocked(getCourse).mockResolvedValue({
    id: COURSE_ID,
    name: '空的课程',
    student_count: 0,
  } as never)
  vi.mocked(listCategories).mockResolvedValue([])
  vi.mocked(listQuestions).mockResolvedValue({ items: [], total: 0, page: 1, size: 200 })
  vi.mocked(listMyTemplates).mockResolvedValue({ items: [], total: 0, page: 1, size: 100 })
  vi.mocked(getTaskTemplateConfig).mockResolvedValue({} as never)
  vi.mocked(getTeacherTask).mockResolvedValue({} as never)
  vi.mocked(updateTask).mockResolvedValue({} as never)
  vi.mocked(closeTask).mockResolvedValue({} as never)
  vi.mocked(createTask).mockResolvedValue({
    task_id: 'task-new',
    course_id: COURSE_ID,
    status: 'published',
  } as never)
})

describe('TeacherTaskEditorPage', () => {
  it('任务模式使用可键盘切换的 tab，并同步切换表单内容', async () => {
    const { wrapper } = await mountPage()
    const tabs = wrapper.findAll('[role="tab"]')

    expect(tabs).toHaveLength(3)
    expect(tabs[0]?.attributes('aria-selected')).toBe('true')
    expect(tabs[0]?.attributes('tabindex')).toBe('0')
    expect(wrapper.find('#mode-tab-free .mode-tab__indicator').exists()).toBe(true)

    await tabs[1]?.trigger('click')
    expect(wrapper.find('#mode-tab-scenario').attributes('aria-selected')).toBe('true')
    expect(wrapper.find('#mode-tab-free').attributes('tabindex')).toBe('-1')
    expect(wrapper.text()).toContain('情境')

    await wrapper.find('#mode-tab-scenario').trigger('keydown', { key: 'ArrowRight' })
    expect(wrapper.find('#mode-tab-interview').attributes('aria-selected')).toBe('true')
    expect(document.activeElement?.id).toBe('mode-tab-interview')
  })

  it('填写不完整时展示字段内联错误与顶部定位列表，不打开确认框', async () => {
    const { wrapper } = await mountPage()

    const publish = wrapper.findAll('button').find((item) => item.text().includes('发布任务'))
    await publish?.trigger('click')
    await flushPromises()

    expect(wrapper.find('#task-form-errors').exists()).toBe(true)
    expect(wrapper.text()).toContain('请填写课题名称')
    expect(wrapper.text()).toContain('请填写教材版本，例如「部编版」')
    expect(wrapper.text()).toContain('请上传参考材料（支持 .txt / .md，发布前必须提供）')
    expect(wrapper.find('#task-topic').classes()).toContain('is-invalid')
    expect(wrapper.find('#task-topic').attributes('aria-invalid')).toBe('true')
    expect(ElMessageBox.confirm).not.toHaveBeenCalled()

    await wrapper.find('#task-topic').setValue('荷塘月色')
    expect(wrapper.text()).not.toContain('请填写课题名称')
  })

  it('课程无在课学生时仍可发布，确认框说明分配名单为空', async () => {
    const { wrapper } = await mountPage()

    expect(wrapper.text()).toContain('暂无在课学生')
    expect(wrapper.text()).toContain('后续学生加入课程时会自动获得该任务')
    expect(wrapper.text()).toContain('0 名在课学生')

    await wrapper.find('#task-topic').setValue('荷塘月色')
    await wrapper.find('#task-textbook').setValue('部编版')
    fillMaterial(wrapper)
    await flushPromises()

    const publish = wrapper.findAll('button').find((item) => item.text().includes('发布任务'))
    await publish?.trigger('click')
    await flushPromises()

    expect(ElMessageBox.confirm).toHaveBeenCalledWith(
      expect.stringContaining('当前课程暂无在课学生'),
      '发布任务',
      expect.any(Object),
    )
    expect(createTask).toHaveBeenCalledWith(
      COURSE_ID,
      expect.objectContaining({ topic: '荷塘月色', textbook_version: '部编版' }),
      expect.any(File),
    )
  })

  it('后端字段错误映射为可读文案并定位到权重区域', async () => {
    vi.mocked(createTask).mockRejectedValue(new ApiError({
      code: 'WEIGHT_SUM_INVALID',
      message: '评分权重合计必须为 100',
      details: { sum: 95 },
      status: 422,
    }))
    const { wrapper } = await mountPage()

    await wrapper.find('#task-topic').setValue('荷塘月色')
    await wrapper.find('#task-textbook').setValue('部编版')
    fillMaterial(wrapper)
    await flushPromises()
    const publish = wrapper.findAll('button').find((item) => item.text().includes('发布任务'))
    await publish?.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('评分权重合计需为 100，当前为 95，还差 5')
    expect(wrapper.text()).not.toContain('TASK_CONFIG_INVALID')
    expect(wrapper.text()).not.toContain('WEIGHT_SUM_INVALID')
  })
})
