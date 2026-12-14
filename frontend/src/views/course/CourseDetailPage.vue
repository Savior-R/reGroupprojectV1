<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { useAuthStore } from '../../stores/auth'
import { getToken } from '../../api/auth'
import { decodeJwt, rolesOf } from '../../api/jwt'
import type { Role } from '../../api/jwt'
import { ApiError } from '../../types/api'
import {
  archiveCourse,
  getCourse,
  leaveCourse,
  restoreCourse,
  updateCourse,
} from '../../api/courses'
import type { CourseDetailView } from '../../api/courses'
import { listCourseTasks } from '../../api/tasks'
import type { StudentTaskView, TaskCardView, TaskMode } from '../../api/tasks'
import {
  fetchAllStudentResults,
  fetchAllStudentTasks,
  rowsForCourse,
} from '../grading/studentResults'
import type { StudentResultRow } from '../grading/api'
import { formatScore } from '../grading/ui'

/**
 * Course detail (prototype `course-detail.html`, 03 §4.7).
 *
 * Student view: hero cover, progress strip, current tasks, course info,
 * teacher group and my results. Teacher view replaces "my results" with task
 * management/statistics entries; admin keeps metadata + archive actions only.
 */

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const VIEW_ROLES: Role[] = ['student', 'teacher', 'admin']

const viewRole = computed<Role>(() => {
  const requested = route.query.role
  if (typeof requested === 'string' && VIEW_ROLES.includes(requested as Role)) {
    const owned = rolesOf(decodeJwt(getToken()))
    if (owned.includes(requested as Role)) {
      return requested as Role
    }
  }
  return auth.accountType.toLowerCase() as Role
})

const isAdmin = computed(() => viewRole.value === 'admin')
const isTeacher = computed(() => viewRole.value === 'teacher')
const isStudent = computed(() => viewRole.value === 'student')

const courseId = computed(() => String(route.params.courseId ?? ''))
const course = ref<CourseDetailView | null>(null)
const loading = ref(true)
const errorMessage = ref('')

const studentTasks = ref<StudentTaskView[]>([])
const studentResults = ref<StudentResultRow[]>([])
const teacherTasks = ref<TaskCardView[]>([])
const sectionLoading = ref(false)
const sectionError = ref('')

const taskTab = ref<'all' | 'assigned' | 'submitted'>('all')

const MODE_LABELS: Record<TaskMode, string> = {
  free: '自由试讲',
  scenario: '情景试讲',
  interview: '结构化面试',
}

const MODE_ICONS: Record<TaskMode, string> = {
  free: 'podium',
  scenario: 'book-open',
  interview: 'message',
}

const TASK_STATUS_LABELS: Record<string, string> = {
  published: '已发布',
  closed: '已关闭',
  deleted: '已删除',
}

interface DisplayTask {
  id: string
  topic: string
  mode: TaskMode
  status: string
  submitted: boolean
  duration: number
  questionCount: number
  virtualStudentCount: number
  score: number | null
  submissionId: string | null
  assigned: number
  submittedCount: number
}

const resultByTask = computed(() => {
  const map = new Map<string, StudentResultRow>()
  for (const result of studentResults.value) {
    map.set(result.task_id, result)
  }
  return map
})

const displayTasks = computed<DisplayTask[]>(() => {
  if (isStudent.value) {
    return studentTasks.value.map((task) => {
      const result = resultByTask.value.get(task.task_id)
      return {
        id: task.task_id,
        topic: task.topic,
        mode: task.mode,
        status: task.status,
        submitted: task.assignment_status === 'submitted',
        duration: task.duration_seconds,
        questionCount: task.question_count,
        virtualStudentCount: task.virtual_students.length,
        score: result?.final_total ?? null,
        submissionId: result?.submission_id ?? null,
        assigned: 1,
        submittedCount: task.assignment_status === 'submitted' ? 1 : 0,
      }
    })
  }
  return teacherTasks.value.map((task) => ({
    id: task.task_id,
    topic: task.topic,
    mode: task.mode,
    status: task.status,
    submitted: false,
    duration: task.duration_seconds,
    questionCount: task.question_count,
    virtualStudentCount: task.virtual_student_count,
    score: null,
    submissionId: null,
    assigned: task.assigned_count,
    submittedCount: task.submitted_count,
  }))
})

const visibleTasks = computed(() => {
  if (taskTab.value === 'assigned') {
    return displayTasks.value.filter((task) => !task.submitted && task.status === 'published')
  }
  if (taskTab.value === 'submitted') {
    return displayTasks.value.filter((task) => task.submitted)
  }
  return displayTasks.value
})

const taskCounts = computed(() => ({
  all: displayTasks.value.length,
  assigned: displayTasks.value.filter((task) => !task.submitted && task.status === 'published').length,
  submitted: displayTasks.value.filter((task) => task.submitted).length,
}))

const studentStats = computed(() => {
  const total = studentTasks.value.length
  const submitted = studentTasks.value.filter((task) => task.assignment_status === 'submitted').length
  const scores = studentResults.value
    .map((result) => result.final_total)
    .filter((value): value is number => typeof value === 'number')
  const average = scores.length
    ? Math.round((scores.reduce((sum, value) => sum + value, 0) / scores.length) * 10) / 10
    : null
  return {
    total,
    submitted,
    pending: Math.max(0, total - submitted),
    average,
    progress: total === 0 ? 0 : Math.round((submitted / total) * 100),
  }
})

const teacherPending = computed(() =>
  teacherTasks.value.reduce(
    (sum, task) => sum + Math.max(0, task.assigned_count - task.submitted_count),
    0,
  ),
)

const publishedTaskCount = computed(
  () => teacherTasks.value.filter((task) => task.status === 'published').length,
)

const teacherTodos = computed(() =>
  teacherTasks.value
    .filter((task) => task.status === 'published' && task.submitted_count < task.assigned_count)
    .map((task) => ({
      topic: task.topic,
      pending: Math.max(0, task.assigned_count - task.submitted_count),
      assigned: task.assigned_count,
      submitted: task.submitted_count,
    }))
    .slice(0, 3),
)

const courseTitle = computed(() => course.value?.name ?? '课程详情')
const courseCode = computed(() => course.value?.code || 'COURSE')
const courseDescription = computed(
  () => course.value?.description
    || '本课程以试讲任务为主线，结合 AI 评测与教师评分，把每一次练习变成可回看的证据。',
)
const courseWatermark = computed(() => courseTitle.value.slice(0, 1))

const courseStatusLabel = computed(() => {
  const value = course.value
  if (!value) {
    return ''
  }
  return value.status === 'archived' ? '已归档' : value.ended ? '已结束' : '启用中'
})

const courseStatusClass = computed(() => {
  const value = course.value
  if (!value || value.status === 'archived') {
    return 'badge badge--outline'
  }
  return value.ended ? 'badge badge--warning' : 'badge badge--success'
})

const editVisible = ref(false)
const editForm = ref<{
  name: string
  code: string
  description: string
  endAt: string
}>({ name: '', code: '', description: '', endAt: '' })

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleDateString('zh-CN') : '—'
}

function taskStatusClass(task: DisplayTask): string {
  if (task.submitted) {
    return 'badge badge--success'
  }
  if (task.status === 'published') {
    return isStudent.value ? 'badge badge--accent' : 'badge badge--success'
  }
  return 'badge badge--outline'
}

function openTask(task: DisplayTask): void {
  if (task.submitted && task.submissionId) {
    void router.push(`/submissions/${task.submissionId}/report`)
    return
  }
  if (isStudent.value) {
    void router.push(`/student/tasks/${task.id}`)
  } else {
    void router.push(`/teacher/courses/${courseId.value}/tasks/${task.id}`)
  }
}

function openGrading(task: DisplayTask): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks/${task.id}/grading`)
}

function openStats(task: DisplayTask): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks/${task.id}/stats`)
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    course.value = await getCourse(courseId.value)
    // 学生未加入课程时先进入独立加入页，避免直接看到任务 / 成绩等详情。
    if (isStudent.value && !course.value.joined) {
      course.value = null
      await router.replace({ name: 'course-join', params: { courseId: courseId.value } })
      return
    }
    await loadSections()
  } catch (error) {
    errorMessage.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '课程加载失败'
  } finally {
    loading.value = false
  }
}

async function loadSections(): Promise<void> {
  sectionError.value = ''
  sectionLoading.value = true
  try {
    if (isStudent.value) {
      const [tasks, results] = await Promise.all([
        fetchAllStudentTasks(),
        fetchAllStudentResults(),
      ])
      studentTasks.value = tasks.filter((task) => task.course_id === courseId.value)
      studentResults.value = rowsForCourse(results, tasks, courseId.value)
    } else if (isTeacher.value && course.value?.can_manage) {
      const taskPage = await listCourseTasks(courseId.value, { size: 50 })
      teacherTasks.value = taskPage.items
    }
  } catch (error) {
    sectionError.value = error instanceof ApiError ? error.message : '课程任务加载失败'
  } finally {
    sectionLoading.value = false
  }
}

function openEdit(): void {
  if (!course.value) {
    return
  }
  editForm.value = {
    name: course.value.name,
    code: course.value.code ?? '',
    description: course.value.description ?? '',
    endAt: course.value.end_at ? new Date(course.value.end_at).toISOString().slice(0, 16) : '',
  }
  editVisible.value = true
}

async function saveEdit(): Promise<void> {
  if (!editForm.value.name.trim()) {
    ElMessage.error('课程名称不能为空')
    return
  }
  try {
    await updateCourse(courseId.value, {
      name: editForm.value.name.trim(),
      code: editForm.value.code.trim(),
      description: editForm.value.description.trim(),
      end_at: editForm.value.endAt ? new Date(editForm.value.endAt).toISOString() : null,
    })
    ElMessage.success('课程已更新')
    editVisible.value = false
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '课程更新失败')
  }
}

async function toggleArchive(): Promise<void> {
  if (!course.value) {
    return
  }
  const archiving = course.value.status !== 'archived'
  if (!window.confirm(archiving ? '归档后学生不可见、不可加入，确认归档？' : '确认恢复该课程？')) {
    return
  }
  try {
    if (archiving) {
      await archiveCourse(courseId.value)
    } else {
      await restoreCourse(courseId.value)
    }
    ElMessage.success(archiving ? '课程已归档' : '课程已恢复')
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '操作失败')
  }
}

async function leave(): Promise<void> {
  if (!window.confirm('确认退出该课程？退出后可重新加入。')) {
    return
  }
  try {
    await leaveCourse(courseId.value)
    ElMessage.success('已退出课程')
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '退出课程失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <LoadingState v-if="loading" text="正在加载课程…" />
    <ErrorState
      v-else-if="errorMessage"
      title="课程加载失败"
      :message="errorMessage"
      @retry="load"
    />

    <template v-else-if="course">
      <div class="course-back">
        <router-link to="/courses"><AppIcon name="arrow-left" />课程</router-link>
        <span class="breadcrumb__sep">/</span>
        <span>{{ courseTitle }}</span>
      </div>

      <section class="course-hero">
        <div class="course-hero__main">
          <p class="eyebrow">{{ courseCode }} · {{ formatDate(course.end_at) }} 结课 · 课程详情</p>
          <h1>{{ courseTitle }}</h1>
          <p class="course-hero__lead">{{ courseDescription }}</p>
          <div class="course-hero__meta">
            <span class="chip"><AppIcon name="users" />{{ course.student_count }} 名学生</span>
            <span class="chip"><AppIcon name="clipboard" />{{ displayTasks.length }} 个任务</span>
            <span class="chip"><AppIcon name="podium" />{{ course.teachers.map((teacher) => teacher.username || teacher.account_id).join(' / ') || '未分配老师' }}</span>
            <span class="chip"><AppIcon name="calendar" />{{ formatDate(course.end_at) }} 结课</span>
            <span class="chip"><AppIcon name="check-circle" />{{ courseStatusLabel }}</span>
          </div>
        </div>
        <div class="course-hero__side">
          <span class="course-hero__watermark" aria-hidden="true">{{ courseWatermark }}</span>
          <div class="course-hero__actions">
            <template v-if="isStudent">
              <button type="button" class="btn btn--primary" @click="router.push(`/student/results/courses/${courseId}`)">
                <AppIcon name="chart" />我的成绩
              </button>
              <button type="button" class="btn btn--secondary" @click="router.push('/student/training')">
                <AppIcon name="sparkles" />去训练
              </button>
              <button v-if="course.can_leave" type="button" class="btn btn--secondary" @click="leave">退出课程</button>
            </template>
            <template v-else-if="isTeacher && course.can_manage">
              <button type="button" class="btn btn--primary" @click="router.push(`/teacher/courses/${courseId}/tasks`)">
                <AppIcon name="clipboard" />课程任务
              </button>
              <button type="button" class="btn btn--secondary" @click="router.push(`/courses/${courseId}/students`)">
                <AppIcon name="users" />学生管理
              </button>
              <button type="button" class="btn btn--secondary" @click="router.push(`/teacher/courses/${courseId}/stats`)">
                <AppIcon name="chart" />课程统计
              </button>
            </template>
            <template v-else-if="isAdmin">
              <button type="button" class="btn btn--primary" @click="openEdit">
                <AppIcon name="edit" />编辑课程信息
              </button>
              <button type="button" class="btn btn--secondary" @click="toggleArchive">
                <AppIcon name="archive" />{{ course.status === 'archived' ? '恢复课程' : '归档课程' }}
              </button>
            </template>
          </div>
        </div>
      </section>

      <div v-if="isStudent" class="stat-strip detail-stat-strip">
        <div class="stat"><div class="stat__label">我的进度</div><div class="stat__value stat__value--brand">{{ studentStats.progress }}%</div><div class="stat__meta">已完成 {{ studentStats.submitted }} / {{ studentStats.total }} 个任务</div></div>
        <div class="stat"><div class="stat__label">待完成</div><div class="stat__value stat__value--accent">{{ studentStats.pending }}</div><div class="stat__meta">进入任务查看课前检查</div></div>
        <div class="stat"><div class="stat__label">已提交</div><div class="stat__value">{{ studentStats.submitted }}</div><div class="stat__meta">含待教师评分</div></div>
        <div class="stat"><div class="stat__label">课程平均分</div><div class="stat__value">{{ formatScore(studentStats.average) }}</div><div class="stat__meta">已完成任务</div></div>
      </div>
      <div v-else class="stat-strip detail-stat-strip">
        <div class="stat"><div class="stat__label">在课学生</div><div class="stat__value">{{ course.student_count }}</div><div class="stat__meta">已绑定班级</div></div>
        <div class="stat"><div class="stat__label">课程任务</div><div class="stat__value">{{ displayTasks.length }}</div><div class="stat__meta">{{ publishedTaskCount }} 个已发布</div></div>
        <div class="stat"><div class="stat__label">待批提交</div><div class="stat__value stat__value--accent">{{ teacherPending }}</div><div class="stat__meta">需要教师评分</div></div>
        <div class="stat"><div class="stat__label">老师组</div><div class="stat__value">{{ course.teachers.length }}</div><div class="stat__meta">平权管理</div></div>
      </div>

      <div class="detail-grid">
        <div class="detail-main">
          <section class="course-task-card">
            <div class="course-task-card__head">
              <div>
                <h2>当前课程任务</h2>
                <p>{{ isStudent ? '按任务顺序 · 点击任务进入课前检查 / 回看 / 报告' : '发布 / 关闭状态一览 · 直接进入评分或统计' }}</p>
              </div>
              <div v-if="isStudent" class="segmented" role="tablist" aria-label="任务状态">
                <button type="button" role="tab" :aria-selected="taskTab === 'all'" @click="taskTab = 'all'">全部 <span class="count">{{ taskCounts.all }}</span></button>
                <button type="button" role="tab" :aria-selected="taskTab === 'assigned'" @click="taskTab = 'assigned'">待开始 <span class="count">{{ taskCounts.assigned }}</span></button>
                <button type="button" role="tab" :aria-selected="taskTab === 'submitted'" @click="taskTab = 'submitted'">已提交 <span class="count">{{ taskCounts.submitted }}</span></button>
              </div>
              <button
                v-else-if="isTeacher && course.can_manage"
                type="button"
                class="btn btn--primary btn--sm"
                @click="router.push(`/teacher/courses/${courseId}/tasks/new`)"
              >
                <AppIcon name="plus" />新建任务
              </button>
            </div>

            <div v-if="sectionError" class="alert alert--warning detail-alert">
              <AppIcon name="alert-triangle" /><span>{{ sectionError }}</span>
            </div>
            <LoadingState v-else-if="sectionLoading" text="课程任务加载中…" inline />
            <EmptyState v-else-if="visibleTasks.length === 0" description="该状态下暂无任务" icon="clipboard" />
            <div v-else class="course-task-list">
              <article
                v-for="task in visibleTasks"
                :key="task.id"
                class="course-task"
                :class="{ 'course-task--teacher': !isStudent }"
                :data-course-task-state="task.submitted ? 'submitted' : task.status === 'published' ? 'assigned' : 'closed'"
              >
                <span class="course-task__rail"></span>
                <div class="course-task__main">
                  <div class="course-task__top">
                    <span class="course-task__mode">
                      <AppIcon :name="MODE_ICONS[task.mode]" />{{ MODE_LABELS[task.mode] }}
                    </span>
                    <span :class="taskStatusClass(task)">{{ isStudent ? (task.submitted ? '已提交' : task.status === 'published' ? '待开始' : '已关闭') : TASK_STATUS_LABELS[task.status] }}</span>
                  </div>
                  <h3>{{ task.topic }}</h3>
                  <div class="course-task__meta">
                    <span><AppIcon name="clock" />{{ Math.round(task.duration / 60) }} 分钟</span>
                    <span v-if="task.mode === 'interview'"><AppIcon name="clipboard" />{{ task.questionCount }} 道题</span>
                    <span v-else><AppIcon name="users" />{{ task.virtualStudentCount }} 名虚拟学生</span>
                    <span><AppIcon name="camera" />{{ task.mode === 'interview' ? '两路录制' : '三路录制' }}</span>
                  </div>
                </div>

                <template v-if="isStudent">
                  <div class="course-task__side">
                    <span v-if="task.submitted" class="course-task__score">{{ formatScore(task.score) }} <small>/ 100</small></span>
                    <span v-else class="course-task__due">{{ task.status === 'published' ? '待完成' : '已关闭' }}</span>
                    <button type="button" class="btn btn--primary btn--sm" @click="openTask(task)">
                      {{ task.submitted ? '查看报告' : '课前检查' }} <AppIcon name="arrow-right" />
                    </button>
                  </div>
                </template>
                <template v-else>
                  <div class="course-task__progress">
                    <div class="course-task__progress-head">
                      <span>{{ task.submittedCount }} / {{ task.assigned }}</span>
                      <span>{{ task.assigned > 0 ? Math.round((task.submittedCount / task.assigned) * 100) : 0 }}%</span>
                    </div>
                  </div>
                  <span class="course-task__avg course-task__avg--muted" title="暂未提供任务平均分">—</span>
                  <div v-if="isTeacher && course.can_manage" class="course-task__actions">
                    <button type="button" class="btn btn--secondary btn--xs" @click="openGrading(task)">评分</button>
                    <button type="button" class="btn btn--ghost btn--xs" @click="openStats(task)">统计</button>
                    <button type="button" class="btn btn--ghost btn--xs" @click="openTask(task)">详情</button>
                  </div>
                </template>
              </article>
            </div>
            <div class="card-foot course-task-foot">
              <span class="field-hint">显示 {{ visibleTasks.length }} 个任务 · 共 {{ displayTasks.length }} 个</span>
              <button
                v-if="isStudent"
                type="button"
                class="btn btn--ghost btn--sm"
                @click="router.push('/student/tasks')"
              >
                查看全部任务 <AppIcon name="arrow-right" />
              </button>
              <button
                v-else-if="isTeacher && course.can_manage"
                type="button"
                class="btn btn--ghost btn--sm"
                @click="router.push(`/teacher/courses/${courseId}/tasks`)"
              >
                查看全部任务 <AppIcon name="arrow-right" />
              </button>
            </div>
          </section>

          <section class="course-note">
            <h2>{{ isStudent ? '课程说明' : '课程管理' }}</h2>
            <p>{{ isStudent
              ? '每个任务都需要完成课堂录制并在提交前检查设备；提交后回放只读，AI 报告通常 1—3 分钟生成。'
              : '课程任务发布后配置锁定；已关闭任务仍保留回放与报告。管理员不参与任务与评测，只维护课程元数据。' }}</p>
          </section>
        </div>

        <aside class="detail-aside">
          <section class="aside-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">课程信息</h2>
                <p class="card-sub">{{ courseCode }} · {{ formatDate(course.end_at) }}</p>
              </div>
              <span :class="courseStatusClass">{{ courseStatusLabel }}</span>
            </div>
            <div class="card-body">
              <dl class="course-info">
                <div class="course-info__row"><dt>专业范围</dt><dd>{{ course.majors.map((major) => major.name).join('、') || '—' }}</dd></div>
                <div class="course-info__row"><dt>老师组</dt><dd>{{ course.teachers.map((teacher) => teacher.username || teacher.account_id).join('、') || '—' }}</dd></div>
                <div class="course-info__row"><dt>学生</dt><dd>{{ course.student_count }} 人</dd></div>
                <div class="course-info__row"><dt>结束日期</dt><dd>{{ formatDate(course.end_at) }}</dd></div>
              </dl>
              <router-link to="/courses" class="btn btn--secondary btn--block btn--sm course-info-back">返回课程列表</router-link>
            </div>
          </section>

          <section class="aside-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">老师组</h2>
                <p class="card-sub">{{ course.teachers.length }} 名教师</p>
              </div>
            </div>
            <div class="card-body teacher-mini-list">
              <div v-for="teacher in course.teachers" :key="teacher.account_id" class="teacher-mini">
                <span class="avatar avatar--sm avatar--gold">{{ (teacher.username || '师').slice(0, 1) }}</span>
                <div class="teacher-mini__main">
                  <strong>{{ teacher.username || teacher.account_id }}</strong>
                  <span>课程老师组</span>
                </div>
                <button
                  v-if="teacher.account_id !== auth.accountId"
                  type="button"
                  class="btn btn--ghost btn--xs"
                  @click="router.push({ path: '/messages', query: { peer: teacher.account_id } })"
                >
                  消息
                </button>
              </div>
              <div v-if="course.teachers.length === 0" class="field-hint">暂无老师组信息</div>
            </div>
          </section>

          <section v-if="isStudent" class="aside-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">我的成绩</h2>
                <p class="card-sub">本课程已完成任务</p>
              </div>
              <router-link :to="`/student/results/courses/${courseId}`" class="chip">详情</router-link>
            </div>
            <div class="card-body">
              <div class="score-summary"><strong>{{ formatScore(studentStats.average) }} <small>/ 100</small></strong><span>已完成 {{ studentStats.submitted }} 个任务</span></div>
              <div class="data-inline course-info-inline"><strong>{{ studentStats.submitted }} / {{ studentStats.total }} 任务</strong><span>{{ studentStats.progress }}%</span></div>
              <p class="field-hint course-info-note">最终分 = AI 分 × 70% + 教师分 × 30%；待评分任务不计入平均。</p>
              <router-link :to="`/student/results/courses/${courseId}`" class="btn btn--secondary btn--block btn--sm course-info-back">
                查看课程成绩
              </router-link>
            </div>
          </section>

          <section v-else-if="isTeacher" class="aside-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">教师待办</h2>
                <p class="card-sub">按待批数量排序</p>
              </div>
              <span class="badge badge--accent">{{ teacherPending }}</span>
            </div>
            <div class="card-body teacher-todo-list">
              <div v-if="teacherTodos.length === 0" class="field-hint">当前没有待批提交。</div>
              <button
                v-for="todo in teacherTodos"
                :key="todo.topic"
                type="button"
                class="todo"
                @click="router.push(`/teacher/courses/${courseId}/tasks`)"
              >
                <span class="todo__dot"></span>
                <div><strong>{{ todo.topic }} · {{ todo.pending }} 份待批</strong><span>{{ todo.submitted }} / {{ todo.assigned }} 已提交</span></div>
              </button>
            </div>
          </section>

          <section v-else class="aside-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">管理员操作</h2>
              </div>
            </div>
            <div class="card-body admin-link-list">
              <button type="button" class="btn btn--secondary btn--block btn--sm" @click="router.push(`/courses/${courseId}/students`)">学生名单</button>
              <button type="button" class="btn btn--secondary btn--block btn--sm" @click="router.push(`/courses/${courseId}/teachers`)">老师组</button>
              <button type="button" class="btn btn--secondary btn--block btn--sm" @click="openEdit">编辑元数据</button>
            </div>
          </section>
        </aside>
      </div>

      <AppModal v-model="editVisible" title="编辑课程信息" subtitle="课程元数据仅管理员可维护">
        <div class="course-edit-form">
          <label class="field">
            <span class="label">课程名称 <span class="req">*</span></span>
            <input v-model="editForm.name" class="input" maxlength="150" placeholder="课程名称">
          </label>
          <label class="field">
            <span class="label">课程编码</span>
            <input v-model="editForm.code" class="input" maxlength="50" placeholder="留空表示不设置">
          </label>
          <label class="field">
            <span class="label">课程简介</span>
            <textarea v-model="editForm.description" class="textarea" rows="3" maxlength="500" placeholder="面向学生展示的课程说明"></textarea>
          </label>
          <label class="field">
            <span class="label">结束日期</span>
            <input v-model="editForm.endAt" class="input" type="datetime-local">
          </label>
        </div>
        <template #footer>
          <button type="button" class="btn btn--secondary" @click="editVisible = false">取消</button>
          <button type="button" class="btn btn--primary" @click="saveEdit">保存</button>
        </template>
      </AppModal>
    </template>
  </div>
</template>

<style scoped src="../../styles/pages/course-detail.css"></style>

<style scoped>
.detail-stat-strip {
  margin-bottom: 18px;
}

.detail-alert {
  margin: 12px 0;
}

.course-task-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.course-info-back {
  margin-top: 11px;
}

.course-info-inline {
  margin-top: 6px;
}

.course-info-note {
  margin-top: 10px;
  line-height: 1.6;
}

.teacher-mini-list {
  padding-top: 6px;
  padding-bottom: 6px;
}

.teacher-todo-list {
  padding-top: 6px;
  padding-bottom: 6px;
}

.todo {
  width: 100%;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.todo:hover {
  background: var(--brand-wash);
}

.admin-link-list {
  display: grid;
  gap: 8px;
}

.course-edit-form {
  display: grid;
  gap: 14px;
}

.course-edit-form .req {
  color: var(--accent);
}
</style>
