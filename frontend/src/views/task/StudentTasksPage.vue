<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { fetchAllStudentResults, fetchAllStudentTasks } from '../grading/studentResults'
import type { StudentResultRow } from '../grading/api'
import { formatScore } from '../grading/ui'
import type { StudentTaskView, TaskMode } from '../../api/tasks'
import { ApiError } from '../../types/api'

/**
 * Student task list (prototype `student-tasks.html`, 05C §9.7).
 *
 * Tabs mirror the assignment state exposed by `GET /student/tasks`; the
 * prototype's "in progress" state has no public task-list field yet, so it is
 * shown as an empty tab instead of inventing data. Scores are joined from the
 * existing student result list.
 */

const router = useRouter()

const tasks = ref<StudentTaskView[]>([])
const results = ref<StudentResultRow[]>([])
const page = ref(1)
const size = ref(8)
const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')

type TaskTab = 'all' | 'assigned' | 'submitted'
const activeTab = ref<TaskTab>('all')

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

const resultByTask = computed(() => {
  const map = new Map<string, StudentResultRow>()
  for (const result of results.value) {
    map.set(result.task_id, result)
  }
  return map
})

const counts = computed(() => ({
  all: tasks.value.length,
  assigned: tasks.value.filter((task) => task.assignment_status === 'assigned').length,
  submitted: tasks.value.filter((task) => task.assignment_status === 'submitted').length,
}))

const filteredTasks = computed(() => {
  if (activeTab.value === 'assigned') {
    return tasks.value.filter((task) => task.assignment_status === 'assigned')
  }
  if (activeTab.value === 'submitted') {
    return tasks.value.filter((task) => task.assignment_status === 'submitted')
  }
  return tasks.value
})

const visibleTasks = computed(() => {
  const start = (page.value - 1) * size.value
  return filteredTasks.value.slice(start, start + size.value)
})

const pendingTasks = computed(() =>
  tasks.value.filter((task) => task.assignment_status === 'assigned' && task.status === 'published'),
)

function modeLabel(mode: TaskMode): string {
  return MODE_LABELS[mode] ?? mode
}

function formatDuration(seconds: number): string {
  if (seconds % 60 === 0) {
    return `${seconds / 60} 分钟`
  }
  return `${Math.floor(seconds / 60)} 分 ${seconds % 60} 秒`
}

function formatDate(value: string | undefined): string {
  if (!value) {
    return '—'
  }
  return new Date(value).toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })
}

function resultFor(task: StudentTaskView): StudentResultRow | null {
  return resultByTask.value.get(task.task_id) ?? null
}

function openTask(task: StudentTaskView): void {
  void router.push(`/student/tasks/${task.task_id}`)
}

function openResult(result: StudentResultRow): void {
  void router.push(`/student/results/${result.submission_id}`)
}

function openReport(result: StudentResultRow): void {
  void router.push(`/submissions/${result.submission_id}/report`)
}

function changeTab(tab: TaskTab): void {
  activeTab.value = tab
  page.value = 1
}

function changePage(next: number): void {
  page.value = next
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

async function loadTasks(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  errorCode.value = ''
  try {
    const [taskList, resultRows] = await Promise.all([
      fetchAllStudentTasks(),
      fetchAllStudentResults(),
    ])
    tasks.value = taskList
    results.value = resultRows
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '任务列表加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

watch(activeTab, () => {
  page.value = 1
})

onMounted(loadTasks)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TASKS / 我的任务</p>
        <h1 class="page-title">我的任务</h1>
        <p class="page-lead">
          {{ counts.all }} 个任务，{{ counts.assigned }} 个待开始。
          先完成课前检查，再进入课堂或面试。
        </p>
      </div>
      <div class="head-actions">
        <router-link to="/student/training/records" class="btn btn--secondary">
          <AppIcon name="sparkles" />训练记录
        </router-link>
        <router-link to="/student/results" class="btn btn--secondary">
          <AppIcon name="chart" />我的成绩
        </router-link>
      </div>
    </header>

    <div class="tabs-line" role="tablist" aria-label="任务状态" style="margin-bottom: 20px">
      <button type="button" role="tab" :aria-selected="activeTab === 'all'" @click="changeTab('all')">
        全部 <span class="count">{{ counts.all }}</span>
      </button>
      <button type="button" role="tab" :aria-selected="activeTab === 'assigned'" @click="changeTab('assigned')">
        待开始 <span class="count">{{ counts.assigned }}</span>
      </button>
      <button type="button" role="tab" :aria-selected="false" disabled>
        进行中 <span class="count">0</span>
      </button>
      <button type="button" role="tab" :aria-selected="activeTab === 'submitted'" @click="changeTab('submitted')">
        已提交 <span class="count">{{ counts.submitted }}</span>
      </button>
    </div>

    <LoadingState v-if="loading" text="正在加载任务…" />

    <ErrorState
      v-else-if="errorMessage"
      title="任务加载失败"
      :message="errorMessage"
      :code="errorCode"
      @retry="loadTasks"
    />

    <div v-else class="tasks-layout">
      <div>
        <EmptyState v-if="visibleTasks.length === 0" description="当前筛选下没有任务。切换状态或回到「全部」查看。" icon="clipboard" />
        <div v-else class="task-grid">
          <article
            v-for="task in visibleTasks"
            :key="task.task_id"
            class="task-card"
            :class="{ 'task-card--submitted': task.assignment_status === 'submitted' }"
            :data-task-status="task.assignment_status"
          >
            <div class="task-card__top">
              <span class="task-mode">
                <AppIcon :name="MODE_ICONS[task.mode]" />{{ modeLabel(task.mode) }}
              </span>
              <span
                class="badge"
                :class="task.assignment_status === 'submitted' ? 'badge--success' : 'badge--accent'"
              >
                {{ task.assignment_status === 'submitted' ? '已提交' : '待开始' }}
              </span>
            </div>
            <h2>{{ task.topic }}</h2>
            <p class="task-card__course">
              {{ task.course_name }}
              <template v-if="task.teacher_account_ids.length"> · 老师组 {{ task.teacher_account_ids.length }} 人</template>
            </p>
            <div class="task-card__meta">
              <span><AppIcon name="clock" />{{ formatDuration(task.duration_seconds) }}</span>
              <span v-if="task.mode === 'interview'"><AppIcon name="clipboard" />{{ task.question_count }} 道题</span>
              <span v-else><AppIcon name="users" />{{ task.virtual_students.length }} 名虚拟学生</span>
              <span><AppIcon name="camera" />{{ task.mode === 'interview' ? '两路录制' : '三路录制' }}</span>
            </div>

            <div v-if="task.assignment_status === 'assigned' && task.virtual_students.length > 0" class="task-card__students">
              <div class="avatar-stack">
                <span
                  v-for="(student, index) in task.virtual_students.slice(0, 3)"
                  :key="`${task.task_id}-${student.name}`"
                  class="avatar avatar--sm"
                  :class="['avatar--cinnabar', 'avatar--gold', 'avatar--blue'][index]"
                >
                  {{ student.name.slice(0, 1) }}
                </span>
              </div>
              <span>{{ task.virtual_students.slice(0, 3).map((student) => student.name).join(' · ') }}</span>
            </div>

            <p v-if="task.assignment_status === 'assigned'" class="task-card__due">
              <AppIcon name="info" />提交后不可重做 · 开始前请完成设备与共享窗口检查
            </p>
            <p v-else class="task-card__due">
              <AppIcon name="calendar" />{{ formatDate(resultFor(task)?.submitted_at) }} 提交
            </p>

            <div class="task-card__foot">
              <template v-if="task.assignment_status === 'submitted'">
                <span class="task-card__score">
                  {{ formatScore(resultFor(task)?.final_total) }}<small>/ 100</small>
                </span>
                <div class="task-card__foot-actions">
                  <button
                    v-if="resultFor(task)"
                    type="button"
                    class="btn btn--ghost btn--sm"
                    @click="openResult(resultFor(task)!)"
                  >
                    回放
                  </button>
                  <button
                    v-if="resultFor(task)"
                    type="button"
                    class="btn btn--secondary btn--sm"
                    @click="openReport(resultFor(task)!)"
                  >
                    查看报告
                  </button>
                </div>
              </template>
              <template v-else>
                <span class="badge">{{ task.mode === 'interview' ? '题目逐题展示' : '未开始录制' }}</span>
                <button type="button" class="btn btn--primary btn--sm" @click="openTask(task)">
                  课前检查 <AppIcon name="arrow-right" />
                </button>
              </template>
            </div>
          </article>
        </div>

        <div class="list-foot">
          <span class="list-foot__info">
            共 {{ filteredTasks.length }} 个任务 · 显示
            {{ filteredTasks.length === 0 ? 0 : (page - 1) * size + 1 }}—{{ Math.min(page * size, filteredTasks.length) }}
          </span>
          <AppPagination
            v-model:page="page"
            :page-size="size"
            :total="filteredTasks.length"
            label="任务分页"
            @update:page="changePage"
          />
        </div>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">待开始</h2>
              <p class="card-sub">按任务列表顺序</p>
            </div>
            <span class="badge badge--accent">{{ pendingTasks.length }}</span>
          </div>
          <div class="card-body">
            <div v-if="pendingTasks.length === 0" class="field-hint">当前没有待开始任务。</div>
            <div v-else class="deadline-list">
              <div v-for="task in pendingTasks.slice(0, 3)" :key="task.task_id" class="deadline">
                <span class="deadline__date">
                  <strong>{{ task.topic.slice(0, 1) }}</strong>
                  {{ task.mode === 'interview' ? '面' : '讲' }}
                </span>
                <div>
                  <strong>{{ task.topic }}</strong>
                  <span>{{ task.course_name }} · {{ formatDuration(task.duration_seconds) }}</span>
                </div>
              </div>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">开始前</h2>
              <p class="card-sub">任务详情页会再次检查</p>
            </div>
          </div>
          <div class="card-body">
            <div class="prep-list">
              <div class="prep-item"><AppIcon name="check-circle" /><span>使用 Chrome 或 Edge，确认摄像头 / 麦克风可用。</span></div>
              <div class="prep-item"><AppIcon name="check-circle" /><span>自由试讲需要共享窗口；请提前打开课件或板书窗口。</span></div>
              <div class="prep-item"><AppIcon name="check-circle" /><span>录制开始后不可暂停；中途刷新或关闭会丢失本次录制。</span></div>
              <div class="prep-item"><AppIcon name="check-circle" /><span>结构化面试不显示答案要点，题目逐题展示。</span></div>
            </div>
            <router-link
              v-if="pendingTasks[0]"
              :to="`/student/tasks/${pendingTasks[0].task_id}`"
              class="btn btn--secondary btn--block btn--sm prep-link"
            >
              查看任务说明
            </router-link>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">训练建议</h2>
              <p class="card-sub">来自最近一次报告</p>
            </div>
          </div>
          <div class="card-body">
            <div class="alert alert--note side-suggestion">
              <AppIcon name="sparkles" />
              <div>
                <span v-if="pendingTasks[0]">先完成「{{ pendingTasks[0].topic }}」的课前检查；进入课堂前把提问与追问设计写进备课稿。</span>
                <span v-else>当前没有待开始任务，可以进入训练继续加练。</span>
              </div>
            </div>
            <router-link to="/student/training" class="btn btn--ghost btn--sm side-suggestion-link">
              去自由训练 <AppIcon name="arrow-right" />
            </router-link>
          </div>
        </section>
      </aside>
    </div>
  </div>
</template>

<style scoped src="../../styles/pages/student-tasks.css"></style>

<style scoped>
.prep-link {
  margin-top: 14px;
}

.side-suggestion {
  padding: 11px 12px;
}

.side-suggestion-link {
  margin-top: 10px;
}

.list-foot {
  padding-right: 0;
  padding-left: 0;
}
</style>
