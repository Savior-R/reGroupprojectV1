<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import { getCourse } from '../../api/courses'
import type { CourseDetailView } from '../../api/courses'
import {
  closeTask as closeTaskApi,
  createTask,
  getTeacherTask,
  updateTask,
} from '../../api/tasks'
import type {
  TaskMode,
  TaskReferenceMaterial,
  TaskStatus,
  TeacherTaskView,
  TaskWritePayload,
} from '../../api/tasks'
import { listCategories, listQuestions } from '../question/api'
import type { CategoryView, QuestionView } from '../question/api'
import { getTaskTemplateConfig, listMyTemplates } from '../training/api'
import type { TaskTemplateConfigView, TrainingTemplateSummary } from '../training/types'
import VirtualStudentEditor from '../training/components/VirtualStudentEditor.vue'
import { defaultStudents, fromWireStudents } from '../training/students'
import type { EditableStudent } from '../training/types'
import { clientId } from '../../utils/id'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'

/**
 * 教师任务创建 / 编辑（05C §9.1—§9.6）。
 *
 * 创建即发布；已发布任务在无试讲 / 提交时仍可编辑；自由 / 情景必须带参考材料。
 * 面试模式的题目来自 M5 题库，时长由所选题目总时长决定。
 */

const route = useRoute()
const router = useRouter()

const courseId = computed(() => String(route.params.courseId ?? ''))
const taskId = computed(() => String(route.params.taskId ?? ''))
const isNew = computed(() => !taskId.value)

const course = ref<CourseDetailView | null>(null)
const task = ref<TeacherTaskView | null>(null)
const loading = ref(true)
const saving = ref(false)
const loadError = ref('')
const submitError = ref('')
const questionBankError = ref('')

type FieldKey =
  | 'topic'
  | 'textbook_version'
  | 'duration'
  | 'virtual_students'
  | 'reference_material'
  | 'rubric_weights'
  | 'questions'
  | 'scenario'

interface ServerFieldError {
  field: string
  message: string
}

const FIELD_ORDER: FieldKey[] = [
  'topic',
  'textbook_version',
  'duration',
  'questions',
  'virtual_students',
  'reference_material',
  'rubric_weights',
  'scenario',
]

const FIELD_ANCHORS: Record<FieldKey, string> = {
  topic: 'task-topic',
  textbook_version: 'task-textbook',
  duration: 'task-duration-recommended',
  virtual_students: 'task-virtual-students',
  reference_material: 'task-material',
  rubric_weights: 'task-weights',
  questions: 'task-questions',
  scenario: 'task-scenario-role',
}

const fieldErrors = reactive<Partial<Record<FieldKey, string>>>({})

const students = ref<EditableStudent[]>([])
const studentIds = new Map<string, string>()

const material = ref<TaskReferenceMaterial | null>(null)
const materialFile = ref<File | null>(null)
const materialInput = ref<HTMLInputElement | null>(null)

const templatePickerVisible = ref(false)
const templateList = ref<TrainingTemplateSummary[]>([])
const templateKeyword = ref('')
const templateLoading = ref(false)
const templatePrefilling = ref(false)
const templateError = ref('')
const sourceTemplateId = ref<string | null>(null)
const sourceTemplateName = ref('')
const templateMaterialName = ref('')

const categories = ref<CategoryView[]>([])
const questions = ref<QuestionView[]>([])
const categoryFilter = ref('')
const questionKeyword = ref('')

const form = reactive({
  mode: 'free' as TaskMode,
  topic: '',
  textbook_version: '',
  duration_recommended_seconds: 900,
  duration_max_seconds: 1200,
  rubric_weights: { content: 30, expression: 20, interaction: 20, board: 15, time: 15 } as Record<string, number>,
  scenario_role: '',
  scenario_situation: '',
  question_total_duration: 300,
  question_ids: [] as string[],
})

const STATUS_LABELS: Record<TaskStatus, string> = {
  published: '已发布',
  closed: '已关闭',
  deleted: '已删除',
}

const DIMENSION_LABELS: Record<string, string> = {
  content: '内容',
  expression: '表达',
  interaction: '互动',
  board: '板书',
  time: '时间',
}

const readOnly = computed(() => Boolean(task.value && task.value.status !== 'published'))
const isInterview = computed(() => form.mode === 'interview')
const dimensions = computed(() =>
  isInterview.value ? ['content', 'expression', 'time'] : ['content', 'expression', 'interaction', 'board', 'time'],
)
const weightSum = computed(() => dimensions.value.reduce((sum, key) => sum + (form.rubric_weights[key] ?? 0), 0))
const selectedCount = computed(() => form.question_ids.length)
const studentCount = computed(() => course.value?.student_count ?? 0)
const issueList = computed(() =>
  FIELD_ORDER.flatMap((field) =>
    fieldErrors[field] ? [{ field, message: fieldErrors[field] as string }] : [],
  ),
)
const hasFormIssues = computed(() => issueList.value.length > 0 || submitError.value.length > 0)
const formAlertTitle = computed(() =>
  submitError.value ? `${isNew.value ? '发布' : '保存'}失败` : '请修正以下填写问题',
)
const durationValid = computed(() => {
  if (isInterview.value) {
    const total = Number(form.question_total_duration)
    return Number.isInteger(total) && total >= 60 && total <= 3600
  }
  const recommended = Number(form.duration_recommended_seconds)
  const max = Number(form.duration_max_seconds)
  return Number.isInteger(recommended)
    && Number.isInteger(max)
    && recommended >= 1
    && recommended <= 3600
    && max >= 1
    && max <= 3600
    && max >= recommended
})

const MODE_LABELS: Record<TaskMode, string> = {
  free: '自由试讲',
  scenario: '情景试讲',
  interview: '结构化面试',
}

const durationLabel = computed(() => {
  if (isInterview.value) {
    return `${form.question_total_duration} 秒（总时长）`
  }
  return `${form.duration_recommended_seconds}—${form.duration_max_seconds} 秒`
})

const publishChecks = computed(() => {
  const checks = [{ label: '课题已填写', ok: form.topic.trim().length > 0 }]
  if (isInterview.value) {
    checks.push({
      label: '面试题目 1—10 道',
      ok: form.question_ids.length >= 1 && form.question_ids.length <= 10,
    })
  } else {
    checks.push(
      { label: '教材版本已填写', ok: form.textbook_version.trim().length > 0 },
      { label: '至少 1 名虚拟学生', ok: students.value.length > 0 },
      {
        label: '参考材料已就绪',
        ok: Boolean(
          material.value
          || materialFile.value
          || (sourceTemplateId.value && templateMaterialName.value),
        ),
      },
    )
  }
  checks.push(
    { label: '权重合计 100', ok: weightSum.value === 100 },
    { label: '时长配置有效', ok: durationValid.value },
  )
  return checks
})

// 已发布 / 已关闭任务的详情页只展示任务公开配置，不再展示虚拟学生。
const displayChecks = computed(() =>
  readOnly.value
    ? publishChecks.value.filter((check) => !check.label.includes('虚拟学生'))
    : publishChecks.value,
)

const filteredQuestions = computed(() =>
  questions.value.filter((question) => {
    if (categoryFilter.value && question.category_id !== categoryFilter.value) {
      return false
    }
    const keyword = questionKeyword.value.trim()
    return !keyword || question.stem.includes(keyword) || question.answer_points.includes(keyword)
  }),
)

const TRAINING_LEVEL_LABELS: Record<string, string> = {
  progressive: '进阶训练',
  mock_exam: '模拟考核',
}

const filteredTemplates = computed(() => {
  const keyword = templateKeyword.value.trim().toLowerCase()
  if (!keyword) {
    return templateList.value
  }
  return templateList.value.filter((template) =>
    [template.name, template.topic]
      .filter(Boolean)
      .some((field) => String(field).toLowerCase().includes(keyword)),
  )
})

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object'
}

function readServerFieldErrors(details?: Record<string, unknown>): ServerFieldError[] {
  if (!details) {
    return []
  }
  const fields = details.fields
  if (Array.isArray(fields)) {
    return fields.flatMap((item) => {
      if (!isRecord(item) || typeof item.field !== 'string') {
        return []
      }
      return [{
        field: item.field,
        message: typeof item.message === 'string' ? item.message : '',
      }]
    })
  }
  if (typeof details.field === 'string') {
    return [{ field: details.field, message: '' }]
  }
  return []
}

function mapServerField(field: string): FieldKey | null {
  if (field === 'topic') return 'topic'
  if (field === 'textbook_version') return 'textbook_version'
  if (field === 'duration') return 'duration'
  if (field.startsWith('virtual_students')) return 'virtual_students'
  if (field === 'rubric_weights' || field === 'weights') return 'rubric_weights'
  if (field === 'reference_material' || field === 'material') return 'reference_material'
  if (field === 'question_config' || field.startsWith('question')) return 'questions'
  if (field === 'scenario') return 'scenario'
  return null
}

function defaultFieldMessage(field: FieldKey): string {
  switch (field) {
    case 'topic':
      return '请填写课题名称（最多 100 字）'
    case 'textbook_version':
      return '请填写教材版本，例如「部编版」'
    case 'duration':
      return isInterview.value
        ? '面试总时长需为 60—3600 秒（1—60 分钟）的整数'
        : '建议时长和最长时长需为 1—3600 秒，且最长时长不能短于建议时长'
    case 'virtual_students':
      return '请检查虚拟学生配置（1—30 名，姓名与个性文本不能为空）'
    case 'reference_material':
      return '请上传参考材料（支持 .txt / .md）'
    case 'rubric_weights':
      return '评分权重合计需为 100'
    case 'questions':
      return '请选择 1—10 道可用的面试题目'
    case 'scenario':
      return '请检查情景设置'
  }
}

function friendlyFieldMessage(field: FieldKey, raw: string): string {
  if (!raw || raw === '任务配置非法' || raw === '任务配置不完整') {
    return defaultFieldMessage(field)
  }
  if (field === 'rubric_weights' && raw.includes('权重')) {
    return '评分权重合计需为 100'
  }
  return raw
}

function friendlyErrorMessage(error: ApiError): string {
  switch (error.code) {
    case 'COURSE_ARCHIVED':
      return '课程已归档，不能再创建或发布任务'
    case 'COURSE_ENDED':
      return '课程已结束，不能再创建或发布任务'
    case 'TEACHER_NOT_IN_GROUP':
      return '你不在该课程老师组，无法管理任务'
    case 'TASK_HAS_SESSIONS':
      return '已有学生开始试讲，任务配置不能再修改'
    case 'TASK_HAS_SUBMISSIONS':
      return '已有学生提交，任务配置不能再修改'
    case 'TASK_CLOSED':
      return '任务已关闭，不能再修改'
    case 'TASK_DELETED':
      return '任务已删除，不能再修改'
    case 'CROSS_SCHOOL_ACCESS':
      return '所选题目与课程不在同一学校，请重新选择'
    case 'QUESTION_BANK_EMPTY':
      return '本校题库暂无可用题目，请先添加并启用题目'
    case 'SERVICE_UNAVAILABLE':
      return '题库或依赖服务暂时不可用，请稍后重试'
    case 'MATERIAL_PARSE_FAILED':
      return '参考材料解析失败，请检查文件内容'
    case 'MATERIAL_TOO_LARGE':
      return '参考材料超过大小限制（20 MB 或解析文本超长）'
    case 'MATERIAL_TYPE_UNSUPPORTED':
      return '参考材料格式不支持，请上传 .txt 或 .md 文件'
    case 'MATERIAL_NOT_APPLICABLE':
      return '结构化面试不需要参考材料'
    case 'QUESTION_COUNT_INVALID':
      return '面试题目数量需为 1—10 道'
    case 'QUESTION_DUPLICATED':
      return '所选面试题目有重复，请移除重复项'
    case 'QUESTION_DISABLED':
      return '所选题目包含已停用或不可用的题目，请重新选择'
    case 'ANSWER_POINTS_MISSING':
      return '所选题目缺少答案要点，请更换题目'
    case 'WEIGHT_SUM_INVALID':
      return '评分权重合计需为 100'
    case 'REFERENCE_MATERIAL_MISSING':
      return '请上传参考材料'
    case 'TASK_CONFIG_INVALID':
      return '任务配置不完整，请检查填写内容'
    case 'VALIDATION_ERROR':
      return '提交的格式不正确，请检查后重试'
    case 'FORBIDDEN':
      return '没有权限执行此操作'
    default:
      return error.message || '请求失败，请稍后重试'
  }
}

function errorText(error: unknown, fallback: string): string {
  if (!(error instanceof ApiError)) {
    return fallback
  }
  return friendlyErrorMessage(error)
}

function clearFieldErrors(): void {
  for (const key of Object.keys(fieldErrors) as FieldKey[]) {
    delete fieldErrors[key]
  }
}

function clearFormIssues(): void {
  clearFieldErrors()
  submitError.value = ''
}

function clearFieldError(field: FieldKey): void {
  if (fieldErrors[field]) {
    delete fieldErrors[field]
  }
}

function anchorFor(field: FieldKey): string {
  if (field === 'duration' && isInterview.value) {
    return 'task-interview-duration'
  }
  return FIELD_ANCHORS[field]
}

function focusField(field: FieldKey): void {
  const target = document.getElementById(anchorFor(field))
  if (!target) {
    return
  }
  target.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
  const focusable = target as HTMLElement
  focusable.focus?.({ preventScroll: true })
}

function focusFirstIssue(): void {
  void nextTick(() => {
    const first = issueList.value[0]
    if (first) {
      focusField(first.field)
      return
    }
    const alert = document.getElementById('task-form-errors')
    alert?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
    ;(alert as HTMLElement | null)?.focus?.({ preventScroll: true })
  })
}

function applyServerError(error: unknown, fallback: string): void {
  clearFieldErrors()
  submitError.value = ''
  if (!(error instanceof ApiError)) {
    submitError.value = fallback
    return
  }
  const mapped: Partial<Record<FieldKey, string>> = {}
  const fields = readServerFieldErrors(error.details)
  const unmapped: string[] = []
  for (const item of fields) {
    const key = mapServerField(item.field)
    if (!key) {
      if (item.message) {
        unmapped.push(item.message)
      }
      continue
    }
    mapped[key] = friendlyFieldMessage(key, item.message)
  }
  let general = ''
  switch (error.code) {
    case 'WEIGHT_SUM_INVALID': {
      const rawSum = error.details?.sum
      const sum = typeof rawSum === 'number' ? rawSum : weightSum.value
      const diff = 100 - sum
      mapped.rubric_weights = diff > 0
        ? `评分权重合计需为 100，当前为 ${sum}，还差 ${diff}`
        : `评分权重合计需为 100，当前为 ${sum}，超出 ${Math.abs(diff)}`
      break
    }
    case 'REFERENCE_MATERIAL_MISSING':
      mapped.reference_material = '请上传参考材料后再发布'
      break
    case 'MATERIAL_PARSE_FAILED':
      mapped.reference_material = '参考材料解析失败，请检查文件内容（需为可读取的 .txt / .md）'
      break
    case 'MATERIAL_TOO_LARGE':
      mapped.reference_material = '参考材料超过大小限制（20 MB 或解析文本超长），请压缩后重试'
      break
    case 'MATERIAL_TYPE_UNSUPPORTED':
      mapped.reference_material = '参考材料格式不支持，请上传 .txt 或 .md 文件'
      break
    case 'MATERIAL_NOT_APPLICABLE':
      mapped.reference_material = '结构化面试不需要参考材料，请移除已选文件'
      break
    case 'QUESTION_COUNT_INVALID':
      mapped.questions = '面试题目数量需为 1—10 道，请调整已选题目'
      break
    case 'QUESTION_DUPLICATED':
      mapped.questions = '所选面试题目中有重复项，请移除重复题目'
      break
    case 'QUESTION_DISABLED':
      mapped.questions = '所选题目包含已停用或不可用的题目，请重新选择'
      break
    case 'ANSWER_POINTS_MISSING':
      mapped.questions = '所选题目缺少答案要点，请更换题目'
      break
    case 'QUESTION_BANK_EMPTY':
      mapped.questions = '本校题库暂无可用题目，请先添加并启用题目'
      break
    case 'CROSS_SCHOOL_ACCESS':
      if (isInterview.value) {
        mapped.questions = '所选题目与课程不在同一学校，请重新选择'
      } else {
        general = friendlyErrorMessage(error)
      }
      break
    case 'TASK_CONFIG_INVALID':
      if (fields.length === 0) {
        general = '任务配置不完整，请检查表单填写内容'
      }
      break
    case 'COURSE_ARCHIVED':
    case 'COURSE_ENDED':
    case 'TEACHER_NOT_IN_GROUP':
    case 'TASK_HAS_SESSIONS':
    case 'TASK_HAS_SUBMISSIONS':
    case 'TASK_CLOSED':
    case 'TASK_DELETED':
    case 'SERVICE_UNAVAILABLE':
      general = friendlyErrorMessage(error)
      break
    default:
      general = friendlyErrorMessage(error)
  }
  if (Object.keys(mapped).length === 0 && !general && unmapped.length === 0) {
    general = friendlyErrorMessage(error)
  }
  if (unmapped.length > 0) {
    general = general ? `${general}；${unmapped.join('；')}` : unmapped.join('；')
  }
  Object.assign(fieldErrors, mapped)
  submitError.value = general
}

async function openTemplatePicker(): Promise<void> {
  templatePickerVisible.value = true
  templateKeyword.value = ''
  templateError.value = ''
  templateLoading.value = true
  try {
    const page = await listMyTemplates({ role: 'teacher', status: 'active', page: 1, size: 100 })
    templateList.value = page.items.filter((template) => template.status === 'active')
  } catch (error) {
    templateError.value = errorText(error, '训练模板加载失败，请重试。')
  } finally {
    templateLoading.value = false
  }
}

async function chooseTemplate(template: TrainingTemplateSummary): Promise<void> {
  templatePrefilling.value = true
  templateError.value = ''
  try {
    const config: TaskTemplateConfigView = await getTaskTemplateConfig(template.template_id)
    form.mode = 'free'
    form.topic = config.topic
    form.textbook_version = config.textbook_version ?? ''
    form.duration_recommended_seconds = config.duration.recommended_seconds
    form.duration_max_seconds = config.duration.max_seconds
    form.rubric_weights = { ...config.weights }
    form.scenario_role = ''
    form.scenario_situation = ''
    students.value = fromWireStudents(config.virtual_students)
    studentIds.clear()
    sourceTemplateId.value = template.template_id
    sourceTemplateName.value = template.name
    templateMaterialName.value = config.reference_material?.filename ?? ''
    material.value = null
    materialFile.value = null
    clearFormIssues()
    templatePickerVisible.value = false
    ElMessage.success('已按训练模板预填，可继续修改')
  } catch (error) {
    templateError.value = errorText(error, '模板配置读取失败，请重试。')
  } finally {
    templatePrefilling.value = false
  }
}

function clearTemplateSource(): void {
  sourceTemplateId.value = null
  sourceTemplateName.value = ''
  templateMaterialName.value = ''
}

function pickMaterial(event: Event): void {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0] ?? null
  if (file) {
    materialFile.value = file
    clearFieldError('reference_material')
    ElMessage.success(`已选择 ${file.name}，保存后上传`)
  }
  input.value = ''
}

function removeMaterial(): void {
  material.value = null
  clearFieldError('reference_material')
}

function cancelMaterialFile(): void {
  materialFile.value = null
  clearFieldError('reference_material')
}

function onModeChange(mode: TaskMode): void {
  if (readOnly.value) {
    return
  }
  if (mode === 'interview') {
    form.rubric_weights = { content: 40, expression: 30, time: 30 }
    form.question_total_duration = form.question_total_duration || 300
    form.duration_recommended_seconds = form.question_total_duration
    form.duration_max_seconds = form.question_total_duration
    students.value = []
    materialFile.value = null
  } else {
    form.rubric_weights = { content: 30, expression: 20, interaction: 20, board: 15, time: 15 }
    if (students.value.length === 0) {
      students.value = defaultStudents()
    }
    if (form.duration_recommended_seconds < 1) {
      form.duration_recommended_seconds = 900
    }
    if (form.duration_max_seconds < form.duration_recommended_seconds) {
      form.duration_max_seconds = 1200
    }
  }
  if (mode !== 'scenario') {
    form.scenario_role = ''
    form.scenario_situation = ''
  }
  if (mode !== 'free') {
    // The backend accepts a template source only for free tasks; switching mode drops it.
    clearTemplateSource()
  }
}

function selectMode(mode: TaskMode): void {
  if (readOnly.value) {
    return
  }
  clearFormIssues()
  form.mode = mode
  onModeChange(mode)
}

function onModeKeydown(event: KeyboardEvent, mode: TaskMode): void {
  if (readOnly.value) {
    return
  }
  if (!['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(event.key)) {
    return
  }
  event.preventDefault()
  const modes: TaskMode[] = ['free', 'scenario', 'interview']
  const current = modes.indexOf(mode)
  const delta = event.key === 'ArrowLeft' || event.key === 'ArrowUp' ? -1 : 1
  const next = modes[(current + delta + modes.length) % modes.length]
  selectMode(next)
  void nextTick(() => document.getElementById(`mode-tab-${next}`)?.focus())
}

function syncInterviewDuration(): void {
  clearFieldError('duration')
  if (isInterview.value) {
    form.duration_recommended_seconds = form.question_total_duration
    form.duration_max_seconds = form.question_total_duration
  }
}

function validate(): boolean {
  clearFieldErrors()
  const errors: Partial<Record<FieldKey, string>> = {}
  const topic = form.topic.trim()
  if (!topic) {
    errors.topic = '请填写课题名称'
  } else if (topic.length > 100) {
    errors.topic = '课题名称不能超过 100 字'
  }
  if (!isInterview.value) {
    const textbook = form.textbook_version.trim()
    if (!textbook) {
      errors.textbook_version = '请填写教材版本，例如「部编版」'
    } else if (textbook.length > 100) {
      errors.textbook_version = '教材版本不能超过 100 字'
    }
    const count = students.value.length
    if (count === 0) {
      errors.virtual_students = '请至少添加 1 名虚拟学生'
    } else if (count > 30) {
      errors.virtual_students = `虚拟学生最多 30 名，当前为 ${count} 名`
    } else {
      const blankName = students.value.findIndex((student) => !student.name.trim())
      if (blankName >= 0) {
        errors.virtual_students = `第 ${blankName + 1} 名虚拟学生缺少姓名`
      } else {
        const longText = students.value.findIndex(
          (student) => student.personality_text.length > 500,
        )
        if (longText >= 0) {
          errors.virtual_students = `第 ${longText + 1} 名虚拟学生的个性文本超过 500 字`
        }
      }
    }
    const hasMaterial = Boolean(
      material.value
      || materialFile.value
      || (sourceTemplateId.value && templateMaterialName.value),
    )
    if (!hasMaterial) {
      errors.reference_material = '请上传参考材料（支持 .txt / .md，发布前必须提供）'
    }
  } else {
    const count = form.question_ids.length
    if (count < 1) {
      errors.questions = '请至少选择 1 道面试题目'
    } else if (count > 10) {
      errors.questions = `面试题目最多选择 10 道，当前已选 ${count} 道`
    }
  }
  const recommended = Number(form.duration_recommended_seconds)
  const max = Number(form.duration_max_seconds)
  if (isInterview.value) {
    const total = Number(form.question_total_duration)
    if (!Number.isInteger(total) || total < 60 || total > 3600) {
      errors.duration = '面试总时长需为 60—3600 秒（1—60 分钟）的整数'
    }
  } else if (!Number.isInteger(recommended) || recommended < 1 || recommended > 3600) {
    errors.duration = '建议时长需为 1—3600 秒的整数'
  } else if (!Number.isInteger(max) || max < 1 || max > 3600) {
    errors.duration = '最长时长需为 1—3600 秒的整数'
  } else if (max < recommended) {
    errors.duration = `最长时长不能短于建议时长（建议 ${recommended} 秒，最长 ${max} 秒）`
  }
  if (weightSum.value !== 100) {
    const diff = 100 - weightSum.value
    errors.rubric_weights = diff > 0
      ? `评分权重合计需为 100，当前为 ${weightSum.value}，还差 ${diff}`
      : `评分权重合计需为 100，当前为 ${weightSum.value}，超出 ${Math.abs(diff)}`
  }
  Object.assign(fieldErrors, errors)
  return Object.keys(errors).length === 0
}

watch(students, () => clearFieldError('virtual_students'), { deep: true })
watch(() => form.question_ids, () => clearFieldError('questions'), { deep: true })

function buildPayload(): TaskWritePayload {
  const payload: TaskWritePayload = {
    mode: form.mode,
    topic: form.topic.trim(),
    textbook_version: isInterview.value ? null : form.textbook_version.trim() || null,
    duration_recommended_seconds: form.duration_recommended_seconds,
    duration_max_seconds: form.duration_max_seconds,
    rubric_weights: { ...form.rubric_weights },
    scenario: form.mode === 'scenario'
      ? { role: form.scenario_role.trim() || null, situation: form.scenario_situation.trim() || null }
      : null,
    virtual_students: isInterview.value
      ? []
      : students.value.map((student) => ({
          virtual_student_id: studentIds.get(student.key),
          name: student.name,
          avatar: student.avatar,
          personality_text: student.personality_text,
          activity: student.activity,
          question_rate: student.question_rate,
          ability: student.ability,
          attention_baseline: student.attention_baseline,
          discipline_probability: student.discipline_probability,
          seat_no: student.seat_no,
          sort_order: student.sort_order,
        })),
    question_config: isInterview.value
      ? { question_ids: [...form.question_ids], total_duration_seconds: form.question_total_duration }
      : null,
    source_training_template_id: sourceTemplateId.value,
  }
  return payload
}

async function saveTask(): Promise<void> {
  submitError.value = ''
  if (!validate()) {
    focusFirstIssue()
    return
  }
  const hasStudents = studentCount.value > 0
  const confirmMessage = isNew.value
    ? (hasStudents
        ? `创建后任务会立即发布给课程内全部在课学生（${studentCount.value} 人）。确认发布？`
        : '当前课程暂无在课学生。任务仍可创建并发布，当前分配名单为空；后续学生加入课程时会自动获得该任务。确认发布？')
    : (hasStudents
        ? '保存后会重新生成配置快照与分配名单；已有试讲 / 提交时不能修改。确认保存？'
        : '保存后会重新生成配置快照；当前课程暂无在课学生，分配名单暂时为空，后续学生加入课程时会自动获得任务；已有试讲 / 提交时不能修改。确认保存？')
  try {
    await ElMessageBox.confirm(
      confirmMessage,
      isNew.value ? '发布任务' : '保存任务修改',
      { confirmButtonText: isNew.value ? '发布' : '保存', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  saving.value = true
  clearFormIssues()
  try {
    if (task.value) {
      task.value = await updateTask(task.value.task_id, buildPayload(), materialFile.value)
      material.value = task.value.reference_material
      materialFile.value = null
      ElMessage.success('任务已更新')
      try {
        await loadTask()
      } catch (error) {
        ElMessage.warning(errorText(error, '任务已更新，但重新加载失败，请刷新页面'))
      }
    } else {
      const saved = await createTask(courseId.value, buildPayload(), materialFile.value)
      task.value = saved
      ElMessage.success('任务已发布')
      await router.push(`/teacher/courses/${courseId.value}/tasks`)
    }
  } catch (error) {
    applyServerError(error, isNew.value ? '发布失败，请稍后重试' : '保存失败，请稍后重试')
    focusFirstIssue()
  } finally {
    saving.value = false
  }
}

async function closeTask(): Promise<void> {
  if (!task.value) {
    return
  }
  try {
    await ElMessageBox.confirm('关闭后学生不能开始新的作答，已有提交仍可评分。确认关闭？', '关闭任务', {
      confirmButtonText: '关闭',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    task.value = await closeTaskApi(task.value.task_id)
    ElMessage.success('任务已关闭')
  } catch (error) {
    ElMessage.error(errorText(error, '关闭失败'))
  }
}

async function loadTask(): Promise<void> {
  if (isNew.value) {
    return
  }
  const loaded = await getTeacherTask(taskId.value)
  task.value = loaded
  form.mode = loaded.mode
  form.topic = loaded.topic
  form.textbook_version = loaded.textbook_version ?? ''
  form.duration_recommended_seconds = loaded.duration_recommended_seconds
  form.duration_max_seconds = loaded.duration_max_seconds
  form.rubric_weights = { ...loaded.rubric_weights }
  form.scenario_role = loaded.scenario?.role ?? ''
  form.scenario_situation = loaded.scenario?.situation ?? ''
  form.question_total_duration = loaded.question_config?.total_duration_seconds ?? 300
  form.question_ids = [...(loaded.question_config?.question_ids ?? [])]
  material.value = loaded.reference_material
  materialFile.value = null

  studentIds.clear()
  students.value = loaded.virtual_students.map((student) => {
    const key = clientId()
    if (student.virtual_student_id) {
      studentIds.set(key, student.virtual_student_id)
    }
    return { ...student, personality_text: student.personality_text ?? '', key }
  })
}

async function loadCourse(): Promise<void> {
  course.value = await getCourse(courseId.value)
}

async function loadQuestionBank(): Promise<void> {
  questionBankError.value = ''
  try {
    const [categoryList, questionPage] = await Promise.all([
      listCategories('active'),
      listQuestions({ status: 'active', page: 1, size: 200 }),
    ])
    categories.value = categoryList
    questions.value = questionPage.items
  } catch (error) {
    // 题库加载失败不阻塞自由 / 情景任务；面试模式会显示重试入口，发布前仍由后端校验。
    questionBankError.value = errorText(error, '题库加载失败，请重试')
  }
}

async function loadInitial(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    await loadCourse()
    if (isNew.value) {
      students.value = defaultStudents()
    } else {
      await loadTask()
    }
    if (!readOnly.value) {
      await loadQuestionBank()
    }
  } catch (error) {
    loadError.value = errorText(error, '任务页面加载失败，请重试')
  } finally {
    loading.value = false
  }
}

onMounted(loadInitial)
</script>

<template>
  <div class="page page--form">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TASK EDITOR / {{ isNew ? '新建任务' : '任务详情' }}</p>
        <h1 class="page-title">{{ isNew ? '新建任务' : (task?.topic ?? '任务详情') }}</h1>
        <p class="page-lead">
          {{ course?.name ?? '课程' }} · 从训练模板填充，或从空白开始。发布后配置锁定，学生将在任务列表中看到。
        </p>
      </div>
      <div class="head-actions">
        <span v-if="task" class="badge" :class="task.status === 'published' ? 'badge--success' : ''">
          {{ STATUS_LABELS[task.status] }}
        </span>
        <router-link :to="`/teacher/courses/${courseId}/tasks`" class="btn btn--ghost">
          <AppIcon name="arrow-left" />返回任务
        </router-link>
        <button
          v-if="task"
          type="button"
          class="btn btn--secondary"
          @click="router.push(`/teacher/courses/${courseId}/tasks/${taskId}/grading`)"
        >
          <AppIcon name="edit" />评分
        </button>
        <button
          v-if="task"
          type="button"
          class="btn btn--secondary"
          @click="router.push(`/teacher/courses/${courseId}/tasks/${taskId}/stats`)"
        >
          <AppIcon name="chart" />统计
        </button>
        <button
          v-if="task && task.status === 'published'"
          type="button"
          class="btn btn--danger"
          @click="closeTask"
        >
          关闭任务
        </button>
      </div>
    </header>

    <ErrorState
      v-if="loadError && !loading"
      title="任务加载失败"
      :message="loadError"
      @retry="loadInitial"
    />

    <LoadingState v-if="loading" text="正在加载任务配置…" />

    <div v-else-if="!loadError" class="editor-layout">
      <div class="editor-form">
        <div
          v-if="hasFormIssues"
          id="task-form-errors"
          class="alert alert--danger form-alert"
          role="alert"
          aria-live="polite"
          tabindex="-1"
        >
          <AppIcon name="alert-triangle" />
          <div class="form-alert__body">
            <strong>{{ formAlertTitle }}</strong>
            <p v-if="submitError">{{ submitError }}</p>
            <ul v-if="issueList.length > 0">
              <li v-for="issue in issueList" :key="issue.field">
                <button type="button" class="form-alert__link" @click="focusField(issue.field)">
                  {{ issue.message }}
                </button>
              </li>
            </ul>
          </div>
        </div>

        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">01</span>
            <div>
              <h2>基本信息</h2>
              <p>课题、模式与时长；课题发布后不可修改。</p>
            </div>
          </div>
          <div class="editor-section__body">
            <div class="template-source">
              <AppIcon name="layers" />
              <div class="template-source__main">
                <strong>{{ sourceTemplateName || '从训练模板填充' }}</strong>
                <span>
                  {{ sourceTemplateName
                    ? `课题、时长、权重与虚拟学生已带入，可继续修改；创建后任务与模板解耦。`
                    : '未选择模板；可选教师模板预填课题、时长、权重与虚拟学生。' }}
                </span>
              </div>
              <button
                v-if="isNew && !readOnly"
                type="button"
                class="btn btn--secondary btn--sm"
                @click="openTemplatePicker"
              >
                <AppIcon name="search" />选择模板
              </button>
              <button
                v-if="sourceTemplateId && !readOnly"
                type="button"
                class="btn btn--ghost btn--xs"
                @click="clearTemplateSource"
              >
                清除来源
              </button>
            </div>

            <span class="label editor-mode-label">任务模式</span>
            <div class="mode-tabs" role="tablist" aria-label="任务模式">
              <button
                id="mode-tab-free"
                type="button"
                class="mode-tab"
                role="tab"
                :aria-selected="form.mode === 'free'"
                :tabindex="form.mode === 'free' ? 0 : -1"
                :disabled="readOnly"
                @click="selectMode('free')"
                @keydown="onModeKeydown($event, 'free')"
              >
                <span class="mode-tab__icon"><AppIcon name="podium" /></span>
                <span class="mode-tab__text">
                  <strong>自由试讲</strong>
                  <span>自选课题、材料与虚拟学生，完整试讲。</span>
                </span>
                <span v-if="form.mode === 'free'" class="mode-tab__indicator" aria-hidden="true">
                  <AppIcon name="check" />
                </span>
              </button>
              <button
                id="mode-tab-scenario"
                type="button"
                class="mode-tab"
                role="tab"
                :aria-selected="form.mode === 'scenario'"
                :tabindex="form.mode === 'scenario' ? 0 : -1"
                :disabled="readOnly"
                @click="selectMode('scenario')"
                @keydown="onModeKeydown($event, 'scenario')"
              >
                <span class="mode-tab__icon"><AppIcon name="book-open" /></span>
                <span class="mode-tab__text">
                  <strong>情景试讲</strong>
                  <span>设置角色与情境，模拟突发课堂。</span>
                </span>
                <span v-if="form.mode === 'scenario'" class="mode-tab__indicator" aria-hidden="true">
                  <AppIcon name="check" />
                </span>
              </button>
              <button
                id="mode-tab-interview"
                type="button"
                class="mode-tab"
                role="tab"
                :aria-selected="form.mode === 'interview'"
                :tabindex="form.mode === 'interview' ? 0 : -1"
                :disabled="readOnly"
                @click="selectMode('interview')"
                @keydown="onModeKeydown($event, 'interview')"
              >
                <span class="mode-tab__icon"><AppIcon name="message" /></span>
                <span class="mode-tab__text">
                  <strong>结构化面试</strong>
                  <span>从 M5 题库选题，逐题作答。</span>
                </span>
                <span v-if="form.mode === 'interview'" class="mode-tab__indicator" aria-hidden="true">
                  <AppIcon name="check" />
                </span>
              </button>
            </div>

            <div class="form-grid editor-basic-grid">
              <label class="field" :class="{ 'field--invalid': fieldErrors.topic }">
                <span class="label">课题 <span class="req">*</span></span>
                <input
                  id="task-topic"
                  v-model="form.topic"
                  class="input"
                  :class="{ 'is-invalid': fieldErrors.topic }"
                  maxlength="100"
                  :disabled="readOnly"
                  placeholder="例如：荷塘月色"
                  :aria-invalid="Boolean(fieldErrors.topic)"
                  :aria-describedby="fieldErrors.topic ? 'task-topic-error' : undefined"
                  @input="clearFieldError('topic')"
                >
                <span v-if="fieldErrors.topic" id="task-topic-error" class="field-error" role="alert">
                  {{ fieldErrors.topic }}
                </span>
              </label>
              <label class="field" :class="{ 'field--invalid': fieldErrors.textbook_version }">
                <span class="label">教材版本 <span v-if="!isInterview" class="req">*</span></span>
                <input
                  id="task-textbook"
                  v-model="form.textbook_version"
                  class="input"
                  :class="{ 'is-invalid': fieldErrors.textbook_version }"
                  maxlength="100"
                  :disabled="readOnly || isInterview"
                  placeholder="例如：部编版"
                  :aria-invalid="Boolean(fieldErrors.textbook_version)"
                  :aria-describedby="fieldErrors.textbook_version ? 'task-textbook-error' : undefined"
                  @input="clearFieldError('textbook_version')"
                >
                <span
                  v-if="fieldErrors.textbook_version"
                  id="task-textbook-error"
                  class="field-error"
                  role="alert"
                >
                  {{ fieldErrors.textbook_version }}
                </span>
              </label>
              <template v-if="!isInterview">
                <label class="field" :class="{ 'field--invalid': fieldErrors.duration }">
                  <span class="label">建议时长（秒）</span>
                  <input
                    id="task-duration-recommended"
                    v-model.number="form.duration_recommended_seconds"
                    class="input"
                    :class="{ 'is-invalid': fieldErrors.duration }"
                    type="number"
                    min="1"
                    max="3600"
                    :disabled="readOnly"
                    :aria-invalid="Boolean(fieldErrors.duration)"
                    :aria-describedby="fieldErrors.duration ? 'task-duration-error' : undefined"
                    @input="clearFieldError('duration')"
                  >
                </label>
                <label class="field" :class="{ 'field--invalid': fieldErrors.duration }">
                  <span class="label">最长时长（秒）</span>
                  <input
                    id="task-duration-max"
                    v-model.number="form.duration_max_seconds"
                    class="input"
                    :class="{ 'is-invalid': fieldErrors.duration }"
                    type="number"
                    min="1"
                    max="3600"
                    :disabled="readOnly"
                    :aria-invalid="Boolean(fieldErrors.duration)"
                    :aria-describedby="fieldErrors.duration ? 'task-duration-error' : undefined"
                    @input="clearFieldError('duration')"
                  >
                </label>
              </template>
              <template v-else>
                <label class="field" :class="{ 'field--invalid': fieldErrors.duration }">
                  <span class="label">面试总时长（秒）</span>
                  <input
                    id="task-interview-duration"
                    v-model.number="form.question_total_duration"
                    class="input"
                    :class="{ 'is-invalid': fieldErrors.duration }"
                    type="number"
                    min="60"
                    max="3600"
                    step="30"
                    :disabled="readOnly"
                    :aria-invalid="Boolean(fieldErrors.duration)"
                    :aria-describedby="fieldErrors.duration ? 'task-duration-error' : undefined"
                    @input="syncInterviewDuration"
                  >
                </label>
                <div class="field">
                  <span class="label">已选题目</span>
                  <div class="row">
                    <span class="badge" :class="selectedCount >= 1 && selectedCount <= 10 ? 'badge--success' : 'badge--danger'">
                      {{ selectedCount }} / 10
                    </span>
                    <span class="field-hint">发布时校验题目启用状态</span>
                  </div>
                </div>
              </template>
              <span
                v-if="fieldErrors.duration"
                id="task-duration-error"
                class="field-error field-error--block"
                role="alert"
              >
                {{ fieldErrors.duration }}
              </span>
            </div>

            <div v-if="form.mode === 'scenario'" class="form-grid editor-scenario-grid">
              <label class="field">
                <span class="label">角色</span>
                <input id="task-scenario-role" v-model="form.scenario_role" class="input" :disabled="readOnly" placeholder="例如：班主任">
              </label>
              <label class="field">
                <span class="label">情境</span>
                <input v-model="form.scenario_situation" class="input" :disabled="readOnly" placeholder="例如：开学第一课">
              </label>
            </div>
          </div>
        </section>

        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">02</span>
            <div>
              <h2>内容配置</h2>
              <p>结构化面试只显示题目；自由 / 情景试讲显示材料与虚拟学生。</p>
            </div>
          </div>
          <div class="editor-section__body">
            <template v-if="isInterview">
              <div v-if="readOnly" class="question-list">
                <EmptyState v-if="!task?.published_questions?.length" description="没有已发布题目" icon="message" />
                <div v-for="question in task?.published_questions ?? []" :key="question.question_id" class="question-item">
                  <span class="question-item__order">{{ question.order }}</span>
                  <div class="question-item__main">
                    <strong>{{ question.stem }}</strong>
                    <span>{{ question.category_name }} · 答案要点 {{ question.answer_points.length }} 条</span>
                  </div>
                </div>
              </div>
              <template v-else>
                <div
                  id="task-questions"
                  class="question-filters"
                  :class="{ 'is-invalid-block': fieldErrors.questions }"
                  tabindex="-1"
                >
                  <select v-model="categoryFilter" class="select question-category" aria-label="全部类别">
                    <option value="">全部类别</option>
                    <option v-for="category in categories" :key="category.category_id" :value="category.category_id">
                      {{ category.name }}
                    </option>
                  </select>
                  <label class="input-affix question-search">
                    <AppIcon name="search" />
                    <input v-model="questionKeyword" class="input" type="search" placeholder="搜索题干 / 答案要点">
                  </label>
                  <span class="field-hint">最多 10 道；已选 {{ selectedCount }} 道</span>
                </div>
                <div v-if="questionBankError" class="alert alert--warning question-bank-alert" role="alert">
                  <AppIcon name="alert-triangle" />
                  <div class="question-bank-alert__body">
                    <span>{{ questionBankError }}</span>
                    <button type="button" class="btn btn--ghost btn--xs" @click="loadQuestionBank">
                      重新加载题库
                    </button>
                  </div>
                </div>
                <p v-if="fieldErrors.questions" class="field-error field-error--block" role="alert">
                  {{ fieldErrors.questions }}
                </p>
                <div class="question-list question-picker-list">
                  <label
                    v-for="question in filteredQuestions"
                    :key="question.question_id"
                    class="question-item question-item--selectable"
                  >
                    <input
                      v-model="form.question_ids"
                      type="checkbox"
                      :value="question.question_id"
                      :disabled="!form.question_ids.includes(question.question_id) && form.question_ids.length >= 10"
                      hidden
                      @change="clearFieldError('questions')"
                    >
                    <span class="check-box"><AppIcon name="check" /></span>
                    <span class="question-item__main">
                      <strong>{{ question.stem }}</strong>
                      <span>{{ question.category_name }} · 答案要点 {{ question.answer_points.length }} 条</span>
                    </span>
                  </label>
                  <EmptyState v-if="filteredQuestions.length === 0" description="没有可用题目" icon="message" />
                </div>
              </template>
            </template>

            <template v-else>
              <div
                id="task-material"
                class="material-block"
                :class="{ 'is-invalid-block': fieldErrors.reference_material }"
                tabindex="-1"
              >
                <div v-if="material" class="upload-file">
                  <AppIcon name="file" />
                  <div class="upload-file__main">
                    <strong>{{ material.filename }}</strong>
                    <span>{{ material.char_count }} 字 · {{ material.mime }}</span>
                    <span class="material-preview">{{ material.preview }}</span>
                  </div>
                  <button v-if="!readOnly" type="button" class="btn btn--ghost btn--xs" @click="removeMaterial">移除</button>
                </div>
                <div v-else-if="materialFile" class="upload-file">
                  <AppIcon name="file" />
                  <div class="upload-file__main">
                    <strong>{{ materialFile.name }}</strong>
                    <span>保存时上传并解析</span>
                  </div>
                  <button v-if="!readOnly" type="button" class="btn btn--ghost btn--xs" @click="cancelMaterialFile">取消</button>
                </div>
                <div v-else-if="sourceTemplateId && templateMaterialName" class="upload-file">
                  <AppIcon name="file" />
                  <div class="upload-file__main">
                    <strong>{{ templateMaterialName }}</strong>
                    <span>创建任务时从训练模板复制到任务材料；也可选择新文件覆盖</span>
                  </div>
                </div>
                <div v-if="!readOnly" class="material-upload-row">
                  <button type="button" class="btn btn--secondary btn--sm" @click="materialInput?.click()">
                    <AppIcon name="upload" />选择参考材料
                  </button>
                  <span class="field-hint">支持 .txt / .md，上传后由后端解析文本；自由 / 情景任务发布前必须上传。</span>
                  <input ref="materialInput" type="file" accept=".txt,.md,text/plain" hidden @change="pickMaterial">
                </div>
                <p v-else-if="!material && !materialFile && !(sourceTemplateId && templateMaterialName)" class="field-hint">
                  尚未上传参考材料。
                </p>
                <p
                  v-if="fieldErrors.reference_material"
                  class="field-error field-error--block"
                  role="alert"
                >
                  {{ fieldErrors.reference_material }}
                </p>
              </div>

              <template v-if="!readOnly">
                <div
                  id="task-virtual-students"
                  class="virtual-students-block"
                  :class="{ 'is-invalid-block': fieldErrors.virtual_students }"
                  tabindex="-1"
                >
                  <h3 class="editor-subtitle">虚拟学生</h3>
                  <VirtualStudentEditor v-model="students" />
                  <p
                    v-if="fieldErrors.virtual_students"
                    class="field-error field-error--block"
                    role="alert"
                  >
                    {{ fieldErrors.virtual_students }}
                  </p>
                </div>
              </template>
            </template>
          </div>
        </section>

        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">03</span>
            <div>
              <h2>评分权重</h2>
              <p>合计必须为 100；发布后不可修改。权重只影响最终分计算。</p>
            </div>
          </div>
          <div class="editor-section__body">
            <div class="weight-stack" aria-hidden="true">
              <span
                v-for="dimension in dimensions"
                :key="`bar-${dimension}`"
                :style="{ width: `${form.rubric_weights[dimension] ?? 0}%` }"
              ></span>
            </div>
            <div v-for="dimension in dimensions" :key="dimension" class="weight-row">
              <label :for="`w-${dimension}`">{{ DIMENSION_LABELS[dimension] ?? dimension }}</label>
              <input
                :id="`w-${dimension}`"
                v-model.number="form.rubric_weights[dimension]"
                type="range"
                min="0"
                max="100"
                step="5"
                :disabled="readOnly"
                :aria-label="`${DIMENSION_LABELS[dimension] ?? dimension}权重`"
                :aria-invalid="Boolean(fieldErrors.rubric_weights)"
                @input="clearFieldError('rubric_weights')"
              >
              <output>{{ form.rubric_weights[dimension] ?? 0 }}</output>
            </div>
            <div
              id="task-weights"
              class="weight-total"
              :class="weightSum === 100 ? 'is-good' : 'is-bad'"
              tabindex="-1"
            >
              <span>权重合计</span>
              <strong>{{ weightSum }} / 100</strong>
            </div>
            <p
              v-if="fieldErrors.rubric_weights"
              class="field-error field-error--block"
              role="alert"
            >
              {{ fieldErrors.rubric_weights }}
            </p>
          </div>
        </section>

        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">04</span>
            <div>
              <h2>发布设置</h2>
              <p>发布后学生即可在任务列表看到；配置与题目快照锁定。</p>
            </div>
          </div>
          <div class="editor-section__body">
            <div class="publish-settings">
              <div class="publish-row">
                <div class="publish-row__main">
                  <strong>分配范围</strong>
                  <span>{{ course?.name ?? '课程' }} · {{ studentCount }} 名在课学生</span>
                </div>
                <span class="badge" :class="studentCount > 0 ? 'badge--success' : 'badge--warning'">
                  {{ studentCount > 0 ? '全部在课学生' : '暂无在课学生' }}
                </span>
              </div>
              <div class="publish-row">
                <div class="publish-row__main">
                  <strong>发布方式</strong>
                  <span>任务无草稿；保存后立即发布，发布后配置锁定。</span>
                </div>
                <span class="badge badge--warning">保存即发布</span>
              </div>
              <div v-if="studentCount === 0 && !readOnly" class="alert alert--note">
                <AppIcon name="info" />
                <div><span>当前课程暂无在课学生。任务仍可发布，当前分配名单为空；后续学生加入课程时会自动获得该任务。</span></div>
              </div>
              <div v-if="!readOnly" class="alert alert--note">
                <AppIcon name="info" />
                <div><span>若已有学生开始试讲或提交，任务配置将不能修改；请确认后再发布。</span></div>
              </div>
            </div>
          </div>
        </section>
      </div>

      <aside>
        <section class="summary-card">
          <div class="summary-card__head">
            <p class="eyebrow eyebrow--plain">TASK SUMMARY</p>
            <h2>任务摘要</h2>
            <p>{{ form.topic.trim() || '未填写课题' }}</p>
          </div>
          <dl class="summary-list">
            <div class="summary-row"><dt>来源模板</dt><dd>{{ sourceTemplateName || '未选择' }}</dd></div>
            <div class="summary-row"><dt>模式</dt><dd>{{ MODE_LABELS[form.mode] }}</dd></div>
            <div class="summary-row"><dt>时长</dt><dd>{{ durationLabel }}</dd></div>
            <div class="summary-row"><dt>在课学生</dt><dd>{{ studentCount }} 名</dd></div>
            <div v-if="isInterview" class="summary-row"><dt>题目</dt><dd>{{ selectedCount }} 道</dd></div>
            <div v-else-if="!readOnly" class="summary-row"><dt>虚拟学生</dt><dd>{{ students.length }} 名</dd></div>
            <div class="summary-row"><dt>权重</dt><dd>{{ weightSum }} / 100</dd></div>
            <div class="summary-row"><dt>参考材料</dt><dd>{{ isInterview ? '不适用' : (material || materialFile || (sourceTemplateId && templateMaterialName) ? '已就绪' : '未上传') }}</dd></div>
            <div v-if="task" class="summary-row"><dt>状态</dt><dd>{{ STATUS_LABELS[task.status] }}</dd></div>
          </dl>
          <div class="checklist">
            <div
              v-for="check in displayChecks"
              :key="check.label"
              class="check-item"
              :class="{ 'check-item--warn': !check.ok }"
            >
              <AppIcon :name="check.ok ? 'check-circle' : 'alert-triangle'" />
              <span>{{ check.label }}</span>
            </div>
            <div class="check-item check-item--warn">
              <AppIcon name="alert-triangle" />
              <span>发布后不可修改配置</span>
            </div>
          </div>
          <div class="summary-card__foot">
            <button
              v-if="!readOnly"
              type="button"
              class="btn btn--primary btn--block"
              :disabled="saving"
              @click="saveTask"
            >
              <AppIcon name="check-circle" />{{ saving ? '保存中…' : isNew ? '发布任务' : '保存修改' }}
            </button>
            <p>任务无草稿；发布后学生即可在任务列表开始作答。</p>
          </div>
        </section>
      </aside>
    </div>

    <AppModal
      v-model="templatePickerVisible"
      title="从训练模板填充"
      subtitle="搜索并选择一个模板；可预填课题、时长、权重与虚拟学生"
      wide
    >
      <div class="template-picker__search">
        <label class="input-affix">
          <AppIcon name="search" />
          <input
            v-model="templateKeyword"
            class="input"
            type="search"
            placeholder="搜索模板名称 / 课题"
            aria-label="搜索模板"
          >
        </label>
      </div>
      <ErrorState v-if="templateError" title="模板加载失败" :message="templateError" />
      <LoadingState v-if="templateLoading" text="正在加载训练模板…" inline />
      <EmptyState
        v-else-if="filteredTemplates.length === 0"
        description="没有可用的教师训练模板；可先在「训练模板」中创建。"
        icon="layers"
      />
      <div v-else class="template-picker__list" role="listbox" aria-label="训练模板列表">
        <button
          v-for="template in filteredTemplates"
          :key="template.template_id"
          type="button"
          class="template-pick"
          role="option"
          :aria-selected="false"
          :disabled="templatePrefilling"
          @click="chooseTemplate(template)"
        >
          <span class="radio-dot" aria-hidden="true"></span>
          <span class="template-pick__main">
            <strong>{{ template.name }}</strong>
            <span>{{ template.topic }} · {{ TRAINING_LEVEL_LABELS[template.training_level] ?? template.training_level }} · {{ template.duration_seconds }} 秒 · {{ template.virtual_student_count }} 名学生</span>
          </span>
          <span class="template-pick__side">
            <strong>{{ template.published_course_count }} 门课程</strong>
            <span>{{ template.updated_at ? new Date(template.updated_at).toLocaleDateString('zh-CN') : '—' }}</span>
          </span>
        </button>
      </div>
      <p class="field-hint template-picker-note">
        预填只读取本人 active 教师模板；创建后任务使用发布时快照，模板后续修改 / 删除不影响任务。
      </p>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="templatePickerVisible = false">取消</button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/task-editor.css"></style>

<style scoped>
.editor-mode-label {
  display: block;
  margin-bottom: 8px;
}

.editor-basic-grid {
  margin-top: 18px;
}

.editor-scenario-grid {
  margin-top: 18px;
}

.editor-subtitle {
  margin: 20px 0 10px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
}

.material-block {
  display: grid;
  gap: 10px;
}

.material-preview {
  display: block;
  max-height: 60px;
  margin-top: 3px;
  overflow: hidden;
  color: var(--text-3);
  font-size: 9.5px;
}

.material-upload-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.question-picker-list {
  max-height: 380px;
  overflow-y: auto;
}

.question-item--selectable {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  cursor: pointer;
}

.question-picker-list .check-box {
  margin-top: 1px;
}

.question-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.question-category {
  width: 150px;
}

.question-search {
  flex: 1;
  max-width: 260px;
}

.template-picker-note {
  margin-top: 12px;
}
</style>
