<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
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
const errorMessage = ref('')
const fieldErrors = ref<string[]>([])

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
    {
      label: '时长配置有效',
      ok: form.duration_recommended_seconds >= 1
        && form.duration_max_seconds >= form.duration_recommended_seconds,
    },
  )
  return checks
})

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

function errorText(error: unknown, fallback: string): string {
  if (!(error instanceof ApiError)) {
    return fallback
  }
  const fields = error.details?.fields
  if (Array.isArray(fields)) {
    const parts = fields
      .map((item) => {
        if (item && typeof item === 'object' && 'message' in item) {
          return String((item as { message?: unknown }).message ?? '')
        }
        return ''
      })
      .filter(Boolean)
    if (parts.length > 0) {
      return `${error.message}（${parts.join('；')}）`
    }
  }
  return `${error.message}（${error.code}）`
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
    ElMessage.success(`已选择 ${file.name}，保存后上传`)
  }
  input.value = ''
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
  form.mode = mode
  onModeChange(mode)
}

function syncInterviewDuration(): void {
  if (isInterview.value) {
    form.duration_recommended_seconds = form.question_total_duration
    form.duration_max_seconds = form.question_total_duration
  }
}

function validate(): boolean {
  fieldErrors.value = []
  if (!form.topic.trim()) {
    fieldErrors.value.push('课题不能为空')
  }
  if (!isInterview.value && !form.textbook_version.trim()) {
    fieldErrors.value.push('教材版本不能为空')
  }
  if (!isInterview.value && students.value.length === 0) {
    fieldErrors.value.push('至少添加 1 名虚拟学生')
  }
  if (
    !isInterview.value
    && !material.value
    && !materialFile.value
    && !(sourceTemplateId.value && templateMaterialName.value)
  ) {
    fieldErrors.value.push('发布前必须上传参考材料')
  }
  if (weightSum.value !== 100) {
    fieldErrors.value.push(`权重和必须为 100，当前 ${weightSum.value}`)
  }
  if (isInterview.value && (form.question_ids.length < 1 || form.question_ids.length > 10)) {
    fieldErrors.value.push('面试题目数量必须为 1—10')
  }
  if (form.duration_recommended_seconds < 1 || form.duration_max_seconds < form.duration_recommended_seconds) {
    fieldErrors.value.push('时长配置非法')
  }
  return fieldErrors.value.length === 0
}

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
  if (!validate()) {
    errorMessage.value = '请先修正表单中的问题'
    return
  }
  try {
    await ElMessageBox.confirm(
      isNew.value
        ? '创建后任务会立即发布给课程内全部在课学生。确认发布？'
        : '保存后会重新生成配置快照与分配名单；已有试讲 / 提交时不能修改。确认保存？',
      isNew.value ? '发布任务' : '保存任务修改',
      { confirmButtonText: isNew.value ? '发布' : '保存', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  saving.value = true
  errorMessage.value = ''
  try {
    if (task.value) {
      task.value = await updateTask(task.value.task_id, buildPayload(), materialFile.value)
      material.value = task.value.reference_material
      materialFile.value = null
      ElMessage.success('任务已更新')
      await loadTask()
    } else {
      const saved = await createTask(courseId.value, buildPayload(), materialFile.value)
      task.value = saved
      ElMessage.success('任务已发布')
      await router.push(`/teacher/courses/${courseId.value}/tasks`)
    }
  } catch (error) {
    errorMessage.value = errorText(error, isNew.value ? '发布失败' : '保存失败')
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
    errorMessage.value = errorText(error, '关闭失败')
  }
}

async function loadTask(): Promise<void> {
  if (isNew.value) {
    return
  }
  try {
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
  } catch (error) {
    errorMessage.value = errorText(error, '任务加载失败')
  }
}

async function loadCourse(): Promise<void> {
  try {
    course.value = await getCourse(courseId.value)
  } catch (error) {
    errorMessage.value = errorText(error, '课程加载失败')
  }
}

async function loadQuestionBank(): Promise<void> {
  try {
    const [categoryList, questionPage] = await Promise.all([
      listCategories('active'),
      listQuestions({ status: 'active', page: 1, size: 200 }),
    ])
    categories.value = categoryList
    questions.value = questionPage.items
  } catch (error) {
    // 题库加载失败不阻塞自由 / 情景任务；面试模式发布前会由后端校验。
    if (isInterview.value) {
      errorMessage.value = errorText(error, '题库加载失败')
    }
  }
}

onMounted(async () => {
  loading.value = true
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
  } finally {
    loading.value = false
  }
})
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
      v-if="errorMessage"
      title="任务保存失败"
      :message="errorMessage"
      @retry="saveTask"
    />

    <LoadingState v-if="loading" text="正在加载任务配置…" />

    <div v-else class="editor-layout">
      <div class="editor-form">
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
            <div class="mode-cards" role="tablist" aria-label="任务模式">
              <button
                type="button"
                class="mode-card"
                role="tab"
                :aria-selected="form.mode === 'free'"
                :disabled="readOnly"
                @click="selectMode('free')"
              >
                <span class="mode-card__icon"><AppIcon name="podium" /></span>
                <strong>自由试讲</strong>
                <span>自选课题、材料与虚拟学生，完整试讲。</span>
              </button>
              <button
                type="button"
                class="mode-card"
                role="tab"
                :aria-selected="form.mode === 'scenario'"
                :disabled="readOnly"
                @click="selectMode('scenario')"
              >
                <span class="mode-card__icon"><AppIcon name="book-open" /></span>
                <strong>情景试讲</strong>
                <span>设置角色与情境，模拟突发课堂。</span>
              </button>
              <button
                type="button"
                class="mode-card"
                role="tab"
                :aria-selected="form.mode === 'interview'"
                :disabled="readOnly"
                @click="selectMode('interview')"
              >
                <span class="mode-card__icon"><AppIcon name="message" /></span>
                <strong>结构化面试</strong>
                <span>从 M5 题库选题，逐题作答。</span>
              </button>
            </div>

            <div class="form-grid editor-basic-grid">
              <label class="field">
                <span class="label">课题 <span class="req">*</span></span>
                <input
                  v-model="form.topic"
                  class="input"
                  maxlength="100"
                  :disabled="readOnly"
                  placeholder="例如：荷塘月色"
                >
              </label>
              <label class="field">
                <span class="label">教材版本</span>
                <input
                  v-model="form.textbook_version"
                  class="input"
                  maxlength="100"
                  :disabled="readOnly || isInterview"
                  placeholder="例如：部编版"
                >
              </label>
              <template v-if="!isInterview">
                <label class="field">
                  <span class="label">建议时长（秒）</span>
                  <input
                    v-model.number="form.duration_recommended_seconds"
                    class="input"
                    type="number"
                    min="1"
                    max="3600"
                    :disabled="readOnly"
                  >
                </label>
                <label class="field">
                  <span class="label">最长时长（秒）</span>
                  <input
                    v-model.number="form.duration_max_seconds"
                    class="input"
                    type="number"
                    min="1"
                    max="3600"
                    :disabled="readOnly"
                  >
                </label>
              </template>
              <template v-else>
                <label class="field">
                  <span class="label">面试总时长（秒）</span>
                  <input
                    v-model.number="form.question_total_duration"
                    class="input"
                    type="number"
                    min="60"
                    max="3600"
                    step="30"
                    :disabled="readOnly"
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
            </div>

            <div v-if="form.mode === 'scenario'" class="form-grid editor-scenario-grid">
              <label class="field">
                <span class="label">角色</span>
                <input v-model="form.scenario_role" class="input" :disabled="readOnly" placeholder="例如：班主任">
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
                <div class="question-filters">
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
              <div class="material-block">
                <div v-if="material" class="upload-file">
                  <AppIcon name="file" />
                  <div class="upload-file__main">
                    <strong>{{ material.filename }}</strong>
                    <span>{{ material.char_count }} 字 · {{ material.mime }}</span>
                    <span class="material-preview">{{ material.preview }}</span>
                  </div>
                  <button v-if="!readOnly" type="button" class="btn btn--ghost btn--xs" @click="material = null">移除</button>
                </div>
                <div v-else-if="materialFile" class="upload-file">
                  <AppIcon name="file" />
                  <div class="upload-file__main">
                    <strong>{{ materialFile.name }}</strong>
                    <span>保存时上传并解析</span>
                  </div>
                  <button v-if="!readOnly" type="button" class="btn btn--ghost btn--xs" @click="materialFile = null">取消</button>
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
              </div>

              <h3 class="editor-subtitle">虚拟学生</h3>
              <VirtualStudentEditor v-if="!readOnly" v-model="students" />
              <div v-else class="student-compact">
                <div v-for="student in students" :key="student.key" class="student-row">
                  <span class="avatar avatar--sm">{{ student.name.slice(0, 1) }}</span>
                  <div class="student-row__main">
                    <strong>{{ student.name }}</strong>
                    <span>活跃 {{ Math.round(student.activity * 100) }}% · 提问 {{ Math.round(student.question_rate * 100) }}%</span>
                  </div>
                  <span class="field-hint">{{ Math.round(student.attention_baseline * 100) }}%</span>
                </div>
              </div>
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
              >
              <output>{{ form.rubric_weights[dimension] ?? 0 }}</output>
            </div>
            <div class="weight-total" :class="weightSum === 100 ? 'is-good' : 'is-bad'">
              <span>权重合计</span>
              <strong>{{ weightSum }} / 100</strong>
            </div>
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
                  <span>{{ course?.name ?? '课程' }} · {{ course?.student_count ?? '—' }} 名在课学生</span>
                </div>
                <span class="badge badge--success">全部在课学生</span>
              </div>
              <div class="publish-row">
                <div class="publish-row__main">
                  <strong>发布方式</strong>
                  <span>任务无草稿；保存后立即发布，发布后配置锁定。</span>
                </div>
                <span class="badge badge--warning">保存即发布</span>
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
            <div v-if="isInterview" class="summary-row"><dt>题目</dt><dd>{{ selectedCount }} 道</dd></div>
            <div v-else class="summary-row"><dt>虚拟学生</dt><dd>{{ students.length }} 名</dd></div>
            <div class="summary-row"><dt>权重</dt><dd>{{ weightSum }} / 100</dd></div>
            <div class="summary-row"><dt>参考材料</dt><dd>{{ isInterview ? '不适用' : (material || materialFile || (sourceTemplateId && templateMaterialName) ? '已就绪' : '未上传') }}</dd></div>
            <div v-if="task" class="summary-row"><dt>状态</dt><dd>{{ STATUS_LABELS[task.status] }}</dd></div>
          </dl>
          <div class="checklist">
            <div
              v-for="check in publishChecks"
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
