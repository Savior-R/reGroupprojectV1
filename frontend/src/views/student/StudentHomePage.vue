<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import AppIcon from '../../components/common/AppIcon.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { me } from '../../api/auth'
import type { AccountView } from '../../api/auth'
import type { StudentTaskView, TaskMode } from '../../api/tasks'
import { listTrainingRecords } from '../training/api'
import type { TrainingRecordView } from '../training/types'
import {
  aggregateDimensions,
  fetchAllStudentResults,
  fetchAllStudentTasks,
  loadResultDetails,
  summarizeRows,
} from '../grading/studentResults'
import type { StudentResultDetail, StudentResultRow } from '../grading/api'
import { formatScore, statusLabel } from '../grading/ui'
import { ApiError } from '../../types/api'
import { useChatStore } from '../../stores/chat'

/**
 * Student workbench (prototype `student-home.html`, FD-03).
 *
 * The page is a read-only composition of existing APIs: assigned tasks decide
 * "next up" / course progress, student results provide scores and the ability
 * profile, and training records provide this week's training cadence. No new
 * backend endpoint is introduced.
 */

const chatStore = useChatStore()
const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')
const account = ref<AccountView | null>(null)
const tasks = ref<StudentTaskView[]>([])
const results = ref<StudentResultRow[]>([])
const details = ref<Map<string, StudentResultDetail>>(new Map())
const trainingRecords = ref<TrainingRecordView[]>([])

const MODE_LABELS: Record<TaskMode, string> = {
  free: '自由试讲',
  scenario: '情景试讲',
  interview: '结构化面试',
}

const DIMENSION_DEFS = [
  { key: 'content', label: '教学内容' },
  { key: 'expression', label: '教学表达' },
  { key: 'interaction', label: '课堂互动' },
  { key: 'board', label: '板书 / PPT' },
  { key: 'time', label: '时间管理' },
] as const

const DIMENSION_LABELS: Record<string, string> = {
  content: '内容',
  expression: '表达',
  interaction: '互动',
  board: '板书',
  time: '时间',
}

const greeting = computed(() => {
  const hour = new Date().getHours()
  if (hour < 6) {
    return '夜深了'
  }
  if (hour < 12) {
    return '上午好'
  }
  if (hour < 18) {
    return '下午好'
  }
  return '晚上好'
})

const studentName = computed(() => account.value?.username ?? '同学')

const summary = computed(() => summarizeRows(results.value, details.value))
const pendingTasks = computed(() =>
  tasks.value.filter((task) => task.assignment_status === 'assigned' && task.status === 'published'),
)
const submittedTasks = computed(() =>
  tasks.value.filter((task) => task.assignment_status === 'submitted'),
)
const nextTask = computed(() => pendingTasks.value[0] ?? null)
const dimensions = computed(() => aggregateDimensions(details.value))

const dimensionRows = computed(() =>
  DIMENSION_DEFS.map((dimension) => ({
    ...dimension,
    value: dimensions.value[dimension.key] ?? null,
  })),
)

const weakestDimensions = computed(() =>
  [...dimensionRows.value]
    .filter((dimension) => typeof dimension.value === 'number')
    .sort((left, right) => (left.value ?? 0) - (right.value ?? 0)),
)

const weekStart = computed(() => {
  const now = new Date()
  const day = now.getDay() || 7
  const start = new Date(now)
  start.setHours(0, 0, 0, 0)
  start.setDate(now.getDate() - day + 1)
  return start
})

const weeklyTraining = computed(
  () =>
    trainingRecords.value.filter(
      (record) => new Date(record.selected_at).getTime() >= weekStart.value.getTime(),
    ).length,
)

const weekDays = computed(() => {
  const labels = ['一', '二', '三', '四', '五', '六', '日']
  const today = new Date()
  return labels.map((label, index) => {
    const date = new Date(weekStart.value)
    date.setDate(weekStart.value.getDate() + index)
    const isToday = date.toDateString() === today.toDateString()
    const hasTraining = trainingRecords.value.some(
      (record) => new Date(record.selected_at).toDateString() === date.toDateString(),
    )
    return {
      label,
      num: date.getDate(),
      isToday,
      dotClass: hasTraining
        ? 'week-day__dot week-day__dot--gold'
        : 'week-day__dot week-day__dot--empty',
    }
  })
})

const weekRangeLabel = computed(() => {
  const end = new Date(weekStart.value)
  end.setDate(weekStart.value.getDate() + 6)
  const format = (date: Date) => `${date.getMonth() + 1}.${date.getDate()}`
  return `${format(weekStart.value)} — ${format(end)}`
})

const weekItems = computed(() => {
  const items: Array<{ date: string; title: string; sub: string }> = []
  for (const task of pendingTasks.value.slice(0, 2)) {
    items.push({
      date: '待办',
      title: task.topic,
      sub: `${task.course_name} · ${modeLabel(task.mode)} · 建议今天完成课前检查`,
    })
  }
  for (const record of trainingRecords.value.slice(0, 2)) {
    items.push({
      date: new Date(record.selected_at).toLocaleDateString('zh-CN', {
        month: '2-digit',
        day: '2-digit',
      }),
      title: `训练 · ${record.topic}`,
      sub: `${record.status === 'evaluated' ? '已评测' : '已选记录'} · ${record.training_level}`,
    })
  }
  return items.slice(0, 4)
})

const courseProgress = computed(() => {
  const byCourse = new Map<
    string,
    {
      courseId: string
      courseName: string
      total: number
      submitted: number
      nextTopic: string
    }
  >()
  for (const task of tasks.value) {
    const key = task.course_id || task.course_name
    const current = byCourse.get(key) ?? {
      courseId: task.course_id,
      courseName: task.course_name,
      total: 0,
      submitted: 0,
      nextTopic: '',
    }
    current.total += 1
    if (task.assignment_status === 'submitted') {
      current.submitted += 1
    } else if (!current.nextTopic && task.status === 'published') {
      current.nextTopic = task.topic
    }
    byCourse.set(key, current)
  }
  return [...byCourse.values()]
    .map((course) => ({
      ...course,
      percent: course.total > 0 ? Math.round((course.submitted / course.total) * 100) : 0,
    }))
    .slice(0, 3)
})

const recentFeedbacks = computed(() =>
  [...results.value]
    .sort((left, right) => (right.submitted_at ?? '').localeCompare(left.submitted_at ?? ''))
    .slice(0, 2)
    .map((row) => ({
      row,
      detail: details.value.get(row.submission_id) ?? null,
    })),
)

const radarPoints = computed(() => {
  const center = 80
  const radius = 58
  return dimensionRows.value
    .map((dimension, index) => {
      const angle = -Math.PI / 2 + (index * Math.PI * 2) / dimensionRows.value.length
      const ratio = Math.max(0, Math.min(100, dimension.value ?? 0)) / 100
      const x = center + Math.cos(angle) * radius * ratio
      const y = center + Math.sin(angle) * radius * ratio
      return `${x.toFixed(1)},${y.toFixed(1)}`
    })
    .join(' ')
})

const radarLabels = computed(() => {
  const center = 80
  const radius = 70
  return dimensionRows.value.map((dimension, index) => {
    const angle = -Math.PI / 2 + (index * Math.PI * 2) / dimensionRows.value.length
    return {
      label: DIMENSION_LABELS[dimension.key] ?? dimension.label,
      x: center + Math.cos(angle) * radius,
      y: center + Math.sin(angle) * radius,
    }
  })
})

const radarHasData = computed(() =>
  dimensionRows.value.some((dimension) => typeof dimension.value === 'number'),
)

const trainingSuggestions = computed(() => {
  if (weakestDimensions.value.length === 0) {
    return [
      {
        title: '完成一次评测后生成建议',
        text: '系统会根据最近评测的最低维度，给出可执行的训练方向。',
        link: '/student/training',
        label: '去训练',
      },
    ]
  }
  const first = weakestDimensions.value[0]
  const second = weakestDimensions.value[1]
  const suggestions = [
    {
      title: `${first.label} · 高优先级`,
      text: `当前平均 ${formatScore(first.value)} 分，是最近评测中的最低维度。建议用 15 分钟自由训练，专门练习这一维度的关键动作。`,
      link: '/student/training/config?mode=free',
      label: '开始 15 分钟自由训练',
    },
  ]
  if (second) {
    suggestions.push({
      title: `${second.label} · 中优先级`,
      text: `当前平均 ${formatScore(second.value)} 分。完成主项后，可再安排一次短训练巩固。`,
      link: '/student/training',
      label: '查看训练模板',
    })
  }
  return suggestions
})

function modeLabel(mode: TaskMode): string {
  return MODE_LABELS[mode] ?? mode
}

function courseTone(index: number): string {
  return ['', 'course-mark--gold', 'course-mark--blue'][index] ?? ''
}

function formatDate(value: string): string {
  return new Date(value).toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })
}

function feedbackTitle(row: StudentResultRow): string {
  return row.status === 'completed' ? `${row.task_title} · AI 评测报告` : `${row.task_title} · ${statusLabel(row.status)}`
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  errorCode.value = ''
  try {
    const [accountValue, taskList, resultList, recordPage] = await Promise.all([
      me().catch(() => null),
      fetchAllStudentTasks(),
      fetchAllStudentResults(),
      listTrainingRecords(1, 50).catch(() => ({ items: [], total: 0, page: 1, size: 50 })),
    ])
    account.value = accountValue
    tasks.value = taskList
    results.value = resultList
    trainingRecords.value = recordPage.items
    details.value = await loadResultDetails(resultList)
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '工作台加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">STUDENT WORKBENCH / 学习工作台</p>
        <h1 class="page-title">{{ greeting }}，{{ studentName }}。</h1>
        <p class="page-lead">
          {{ pendingTasks.length > 0
            ? `今天有 ${pendingTasks.length} 个任务待开始，${trainingSuggestions.length} 条训练建议。先把「${nextTask?.topic}」的课前检查做完，再决定要不要加练。`
            : '当前没有待开始的任务。可以查看最近反馈，或进入训练继续加练。' }}
        </p>
      </div>
      <div class="head-actions">
        <router-link to="/student/training" class="btn btn--secondary">
          <AppIcon name="sparkles" />去训练
        </router-link>
        <router-link to="/student/tasks" class="btn btn--secondary">
          <AppIcon name="clipboard" />全部任务
        </router-link>
      </div>
    </header>

    <ErrorState
      v-if="errorMessage"
      title="工作台加载失败"
      :message="errorMessage"
      :code="errorCode"
      @retry="load"
    />
    <LoadingState v-else-if="loading" text="正在加载学习工作台…" />

    <div v-else class="home-grid">
      <div class="home-main">
        <article v-if="nextTask" class="next-card">
          <div class="next-card__copy">
            <p class="eyebrow">NEXT UP / 下一件事</p>
            <h2>{{ nextTask.topic }} · {{ modeLabel(nextTask.mode) }}</h2>
            <div class="next-card__meta">
              <span class="chip">
                <AppIcon name="clock" />{{ Math.round(nextTask.duration_seconds / 60) }} 分钟
              </span>
              <span class="chip">
                <AppIcon name="users" />{{ nextTask.virtual_students.length }} 名虚拟学生
              </span>
              <span class="chip">
                <AppIcon name="camera" />三路录制
              </span>
              <span class="chip">
                <AppIcon name="book" />{{ nextTask.course_name }}
              </span>
            </div>
            <p class="next-card__note">
              <AppIcon name="alert-triangle" />提交后不可重做 · 开始前请完成设备与共享窗口检查
            </p>
            <div class="next-card__actions">
              <router-link :to="`/student/tasks/${nextTask.task_id}`" class="btn btn--primary">
                <AppIcon name="play" />进入课前检查
              </router-link>
              <router-link to="/student/tasks" class="btn btn--ghost">查看任务说明</router-link>
            </div>
          </div>
          <div class="ticket" aria-hidden="true">
            <div class="ticket__head"><span>TEACHING TASK</span><span>NO. {{ nextTask.task_id.slice(-3).toUpperCase() }}</span></div>
            <div class="ticket__title">{{ nextTask.topic }}</div>
            <div class="ticket__sub">{{ nextTask.course_name }} · {{ modeLabel(nextTask.mode) }}</div>
            <dl class="ticket__grid">
              <div><dt>MODE</dt><dd>{{ modeLabel(nextTask.mode) }}</dd></div>
              <div><dt>DURATION</dt><dd>{{ Math.round(nextTask.duration_seconds / 60) }}:00</dd></div>
              <div><dt>STUDENTS</dt><dd>{{ nextTask.virtual_students.slice(0, 2).map((student) => student.name).join(' / ') || '—' }}</dd></div>
              <div><dt>RECORDING</dt><dd>三路录制</dd></div>
            </dl>
            <span class="ticket__stamp">待<br>开始</span>
          </div>
        </article>

        <section v-else class="card">
          <div class="empty">
            <span class="empty__icon"><AppIcon name="check-circle" /></span>
            <div class="empty__title">所有任务都已完成</div>
            <p class="empty__text">暂时没有待开始的任务。可以查看最近反馈，或进入训练继续加练。</p>
            <router-link to="/student/training" class="btn btn--primary btn--sm">去训练</router-link>
          </div>
        </section>

        <div class="stat-strip">
          <div class="stat">
            <div class="stat__label">待开始</div>
            <div class="stat__value stat__value--accent">{{ pendingTasks.length }}</div>
            <div class="stat__meta">需要先完成课前检查</div>
          </div>
          <div class="stat">
            <div class="stat__label">已提交</div>
            <div class="stat__value">{{ submittedTasks.length }}</div>
            <div class="stat__meta">本学期</div>
          </div>
          <div class="stat">
            <div class="stat__label">训练次数</div>
            <div class="stat__value">{{ weeklyTraining }}</div>
            <div class="stat__meta">本周</div>
          </div>
          <div class="stat">
            <div class="stat__label">平均分</div>
            <div class="stat__value stat__value--brand">{{ formatScore(summary.averageFinal) }}</div>
            <div class="stat__meta">已完成任务</div>
          </div>
        </div>

        <section class="card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">课程进度</h2>
              <p class="card-sub">本学期在学课程 · 按课程名称排序</p>
            </div>
            <router-link to="/courses" class="btn btn--ghost btn--sm">
              全部课程 <AppIcon name="arrow-right" />
            </router-link>
          </div>
          <div class="card-body course-progress-body">
            <EmptyState v-if="courseProgress.length === 0" description="暂无在学课程任务" icon="book" />
            <template v-else>
              <div
                v-for="(course, index) in courseProgress"
                :key="course.courseId || course.courseName"
                class="course-row"
              >
              <span class="course-mark" :class="courseTone(index)">
                {{ course.courseName.slice(0, 1) }}
              </span>
              <div class="course-row__main">
                <strong>
                  <router-link :to="`/courses/${course.courseId}`">{{ course.courseName }}</router-link>
                </strong>
                <span>{{ course.total }} 个任务 · 已完成 {{ course.submitted }}</span>
              </div>
              <div class="course-row__progress">
                <div class="course-row__progress-head">
                  <span>完成 {{ course.submitted }} / {{ course.total }}</span>
                  <span>{{ course.percent }}%</span>
                </div>
              </div>
                <span class="course-row__next">
                  {{ course.nextTopic || '全部完成' }}<br>
                  <span class="faint">{{ course.nextTopic ? '待开始' : '待评分' }}</span>
                </span>
              </div>
            </template>
          </div>
        </section>

        <section class="card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">最近反馈</h2>
              <p class="card-sub">AI 报告与教师评分 · 只显示本人</p>
            </div>
            <router-link to="/student/results" class="btn btn--ghost btn--sm">
              我的成绩 <AppIcon name="arrow-right" />
            </router-link>
          </div>
          <div class="card-body feedback-body">
            <EmptyState v-if="recentFeedbacks.length === 0" description="暂无成绩记录" icon="chart" />
            <template v-else>
              <div v-for="item in recentFeedbacks" :key="item.row.submission_id" class="feedback-item">
              <span class="feedback-score" :class="{ 'feedback-score--gold': item.row.status !== 'completed' }">
                {{ formatScore(item.row.final_total) }}
              </span>
              <div class="feedback-item__main">
                <strong>{{ feedbackTitle(item.row) }}</strong>
                <span>{{ formatDate(item.row.submitted_at) }} 完成 · {{ item.row.course_name }}</span>
                <div class="feedback-item__tags">
                  <span v-if="item.detail?.ai_total != null" class="chip chip--muted">AI {{ formatScore(item.detail.ai_total) }}</span>
                  <span v-if="item.detail?.teacher_total != null" class="chip chip--muted">教师 {{ formatScore(item.detail.teacher_total) }}</span>
                  <span v-if="item.detail?.ai_total == null && item.detail?.teacher_total == null" class="chip chip--muted">
                    {{ statusLabel(item.row.status) }}
                  </span>
                </div>
              </div>
                <router-link :to="`/student/results/${item.row.submission_id}`" class="btn btn--secondary btn--sm">
                  查看详情
                </router-link>
              </div>
            </template>
          </div>
        </section>
      </div>

      <aside class="home-aside">
        <section class="aside-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">本周节奏</h2>
              <p class="card-sub">{{ weekRangeLabel }}</p>
            </div>
            <span class="badge" :class="pendingTasks.length > 0 ? 'badge--warning' : 'badge--success'">
              {{ pendingTasks.length > 0 ? `${pendingTasks.length} 个待办` : '本周无待办' }}
            </span>
          </div>
          <div class="card-body">
            <div class="week-grid">
              <div
                v-for="day in weekDays"
                :key="day.label"
                class="week-day"
                :class="{ 'is-today': day.isToday }"
              >
                <span class="week-day__name">{{ day.label }}</span>
                <span class="week-day__num">{{ day.num }}</span>
                <span :class="day.dotClass"></span>
              </div>
            </div>
            <div class="week-list">
              <div v-for="item in weekItems" :key="`${item.date}-${item.title}`" class="week-item">
                <span class="week-item__date">{{ item.date }}</span>
                <div>
                  <strong>{{ item.title }}</strong>
                  <span>{{ item.sub }}</span>
                </div>
              </div>
              <div v-if="weekItems.length === 0" class="week-item">
                <span class="week-item__date">—</span>
                <div>
                  <strong>本周暂无安排</strong>
                  <span>可以进入训练，或查看课程任务。</span>
                </div>
              </div>
            </div>
          </div>
        </section>

        <section class="aside-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">能力画像</h2>
              <p class="card-sub">已完成任务平均 · 五维</p>
            </div>
            <router-link to="/student/results" class="chip">详情</router-link>
          </div>
          <div class="card-body">
            <EmptyState v-if="!radarHasData" description="完成一次评测后生成能力画像" icon="target" />
            <template v-else>
              <div class="radar-mini">
                <svg viewBox="0 0 160 160" role="img" aria-label="五维能力雷达图">
                  <polygon points="80,20 137,62 115,129 45,129 23,62" fill="none" stroke="var(--line)" stroke-width="1" />
                  <polygon points="80,40 118,68 103,112 57,112 42,68" fill="none" stroke="var(--line)" stroke-width="1" />
                  <polygon points="80,60 99,74 92,96 68,96 61,74" fill="none" stroke="var(--line)" stroke-width="1" />
                  <line v-for="(label, index) in radarLabels" :key="`axis-${label.label}`" x1="80" y1="80" :x2="index === 0 ? 80 : index === 1 ? 137 : index === 2 ? 115 : index === 3 ? 45 : 23" :y2="index === 0 ? 20 : index === 1 ? 62 : index === 2 ? 129 : index === 3 ? 129 : 62" stroke="var(--line)" stroke-width="1" />
                  <polygon :points="radarPoints" fill="rgba(42,103,88,.16)" stroke="var(--brand)" stroke-width="1.6" />
                  <text
                    v-for="label in radarLabels"
                    :key="`label-${label.label}`"
                    :x="label.x"
                    :y="label.y"
                    text-anchor="middle"
                    dominant-baseline="middle"
                    font-size="8"
                    fill="var(--ink-500)"
                  >
                    {{ label.label }}
                  </text>
                </svg>
                <div class="radar-mini__list">
                  <div v-for="dimension in dimensionRows" :key="dimension.key" class="radar-mini__item">
                    <span>{{ dimension.label }}</span>
                    <strong :class="{ 'is-weak': dimension.key === weakestDimensions[0]?.key }">
                      {{ dimension.value == null ? '—' : formatScore(dimension.value) }}
                    </strong>
                  </div>
                </div>
              </div>
              <div v-if="weakestDimensions.length > 0" class="alert alert--note radar-note">
                <AppIcon name="target" />
                <div>
                  <span>薄弱项：<strong>{{ weakestDimensions[0].label }}</strong>。建议优先练习对应的关键动作。</span>
                </div>
              </div>
            </template>
          </div>
        </section>

        <section class="aside-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">训练建议</h2>
              <p class="card-sub">来自最近一次评测</p>
            </div>
          </div>
          <div class="card-body">
            <div v-for="suggestion in trainingSuggestions" :key="suggestion.title" class="suggestion">
              <div class="suggestion__head">
                <AppIcon name="sparkles" />{{ suggestion.title }}
              </div>
              <p>{{ suggestion.text }}</p>
              <router-link :to="suggestion.link">
                {{ suggestion.label }} <AppIcon name="arrow-right" />
              </router-link>
            </div>
          </div>
        </section>

        <section class="aside-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">快捷入口</h2>
            </div>
          </div>
          <div class="card-body">
            <div class="quick-links">
              <router-link class="quick-link" to="/student/tasks"><AppIcon name="clipboard" />我的任务</router-link>
              <router-link class="quick-link" to="/student/training"><AppIcon name="sparkles" />训练</router-link>
              <router-link class="quick-link" to="/messages">
                <AppIcon name="message" />消息
                <span v-if="chatStore.messageUnread > 0" class="count-badge">
                  {{ chatStore.messageUnread }}
                </span>
              </router-link>
              <router-link class="quick-link" to="/student/results"><AppIcon name="chart" />我的成绩</router-link>
              <router-link class="quick-link" to="/courses"><AppIcon name="book" />课程</router-link>
            </div>
          </div>
        </section>
      </aside>
    </div>
  </div>
</template>

<style scoped src="../../styles/pages/student-home.css"></style>

<style scoped>
.course-progress-body,
.feedback-body {
  padding-top: 6px;
  padding-bottom: 6px;
}

.radar-mini__item strong.is-weak {
  color: var(--accent);
}

.radar-note {
  margin-top: 14px;
  padding: 10px 12px;
}
</style>
