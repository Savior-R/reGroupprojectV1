<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { getCourse } from '../../api/courses'
import type { CourseDetailView } from '../../api/courses'
import { deleteTask, listCourseTasks } from '../../api/tasks'
import type { TaskCardView, TaskMode, TaskStatus } from '../../api/tasks'
import { ApiError } from '../../types/api'

/**
 * 教师课程任务列表（05C §9.1—§9.6），按 `teacher-tasks.html` 的原型编排。
 *
 * 课程详情 → 课程任务 → 新建 / 编辑 / 发布 / 删除 / 评分 / 统计。
 */

const route = useRoute()
const router = useRouter()

const courseId = computed(() => String(route.params.courseId ?? ''))
const course = ref<CourseDetailView | null>(null)
const tasks = ref<TaskCardView[]>([])
const total = ref(0)
const allCount = ref(0)
const publishedCount = ref(0)
const closedCount = ref(0)
const page = ref(1)
const size = ref(20)
const status = ref<TaskStatus | ''>('')
const mode = ref<TaskMode | ''>('')
const keyword = ref('')
const loading = ref(true)
const errorMessage = ref('')
const deleteTarget = ref<TaskCardView | null>(null)
const deleting = ref(false)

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

const STATUS_LABELS: Record<TaskStatus, string> = {
  published: '已发布',
  closed: '已关闭',
  deleted: '已删除',
}

const submittedTotal = computed(() =>
  tasks.value.reduce((sum, task) => sum + task.submitted_count, 0),
)

const filteredTasks = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  if (!query) {
    return tasks.value
  }
  return tasks.value.filter((task) => task.topic.toLowerCase().includes(query))
})

const pagedTasks = computed(() => {
  // The API paginates; keyword filtering is local to the current page.
  return filteredTasks.value
})

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? `${error.message}（${error.code}）` : fallback
}

function formatTime(value: string | null): string {
  return value ? new Date(value).toLocaleDateString('zh-CN') : '—'
}

function formatDuration(seconds: number): string {
  return seconds % 60 === 0 ? `${seconds / 60} 分钟` : `${Math.floor(seconds / 60)} 分 ${seconds % 60} 秒`
}

function statusBadge(item: TaskCardView): string {
  if (item.status === 'published') {
    return 'badge badge--success'
  }
  if (item.status === 'closed') {
    return 'badge'
  }
  return 'badge badge--outline'
}

function submissionPercent(task: TaskCardView): number {
  return task.assigned_count > 0
    ? Math.round((task.submitted_count / task.assigned_count) * 100)
    : 0
}

async function loadCourse(): Promise<void> {
  try {
    course.value = await getCourse(courseId.value)
  } catch (error) {
    errorMessage.value = errorText(error, '课程加载失败')
  }
}

async function loadTasks(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listCourseTasks(courseId.value, {
      status: status.value,
      mode: mode.value,
      page: page.value,
      size: size.value,
    })
    tasks.value = result.items
    total.value = result.total
  } catch (error) {
    errorMessage.value = errorText(error, '任务列表加载失败')
  } finally {
    loading.value = false
  }
}

async function loadCounts(): Promise<void> {
  try {
    const [all, published, closed] = await Promise.all([
      listCourseTasks(courseId.value, { page: 1, size: 1 }),
      listCourseTasks(courseId.value, { status: 'published', page: 1, size: 1 }),
      listCourseTasks(courseId.value, { status: 'closed', page: 1, size: 1 }),
    ])
    allCount.value = all.total
    publishedCount.value = published.total
    closedCount.value = closed.total
  } catch {
    // Counts are supplementary; the table still renders from loadTasks().
  }
}

async function reload(): Promise<void> {
  page.value = 1
  await Promise.all([loadTasks(), loadCounts()])
}

function setStatus(next: TaskStatus | ''): void {
  status.value = next
  void reload()
}

function openEditor(task: TaskCardView): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks/${task.task_id}`)
}

function openGrading(task: TaskCardView): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks/${task.task_id}/grading`)
}

function openStats(task: TaskCardView): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks/${task.task_id}/stats`)
}

function openCourseStats(): void {
  void router.push(`/teacher/courses/${courseId.value}/stats`)
}

function openDelete(task: TaskCardView): void {
  deleteTarget.value = task
}

async function confirmDelete(): Promise<void> {
  const target = deleteTarget.value
  if (!target) {
    return
  }
  deleting.value = true
  try {
    await deleteTask(target.task_id)
    ElMessage.success('任务已删除')
    deleteTarget.value = null
    await Promise.all([loadTasks(), loadCounts()])
  } catch (error) {
    ElMessage.error(errorText(error, '删除失败'))
  } finally {
    deleting.value = false
  }
}

function changePage(next: number): void {
  page.value = next
  void loadTasks()
}

onMounted(async () => {
  await loadCourse()
  await Promise.all([loadTasks(), loadCounts()])
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">COURSE TASKS / 课程任务</p>
        <h1 class="page-title">课程任务</h1>
        <p class="page-lead">
          {{ course?.name ?? '课程' }} · {{ allCount }} 个任务 · {{ course?.student_count ?? '—' }} 名学生。
          发布后的任务不可修改配置，关闭后学生不能再开始。
        </p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="openCourseStats">
          <AppIcon name="chart" />课程统计
        </button>
        <button
          type="button"
          class="btn btn--primary"
          @click="router.push(`/teacher/courses/${courseId}/tasks/new`)"
        >
          <AppIcon name="plus" />新建任务
        </button>
      </div>
    </header>

    <div class="stat-strip teacher-task-stat-strip">
      <div class="stat">
        <div class="stat__label">任务</div>
        <div class="stat__value">{{ allCount }}</div>
        <div class="stat__meta">本学期</div>
      </div>
      <div class="stat">
        <div class="stat__label">已发布</div>
        <div class="stat__value">{{ publishedCount }}</div>
        <div class="stat__meta">学生可见</div>
      </div>
      <div class="stat">
        <div class="stat__label">已提交</div>
        <div class="stat__value stat__value--accent">{{ submittedTotal }}</div>
        <div class="stat__meta">当前页任务合计</div>
      </div>
      <div class="stat">
        <div class="stat__label">已关闭</div>
        <div class="stat__value">{{ closedCount }}</div>
        <div class="stat__meta">不可开始新试讲</div>
      </div>
    </div>

    <ErrorState
      v-if="errorMessage"
      title="任务列表加载失败"
      :message="errorMessage"
      @retry="loadTasks"
    />

    <div v-else class="tasks-layout">
      <div class="tasks-main">
        <div class="card">
          <div class="card-body teacher-task-filters">
            <div class="tabs-line" role="tablist" aria-label="任务状态">
              <button type="button" role="tab" :aria-selected="status === ''" @click="setStatus('')">
                全部 <span class="count">{{ allCount }}</span>
              </button>
              <button type="button" role="tab" :aria-selected="status === 'published'" @click="setStatus('published')">
                已发布 <span class="count">{{ publishedCount }}</span>
              </button>
              <button type="button" role="tab" :aria-selected="status === 'closed'" @click="setStatus('closed')">
                已关闭 <span class="count">{{ closedCount }}</span>
              </button>
            </div>
            <div class="filters">
              <label class="input-affix teacher-task-search">
                <AppIcon name="search" />
                <input v-model="keyword" class="input" type="search" placeholder="搜索课题" aria-label="搜索课题">
              </label>
              <select v-model="mode" class="select teacher-task-mode" aria-label="任务模式" @change="reload">
                <option value="">全部模式</option>
                <option value="free">自由试讲</option>
                <option value="scenario">情景试讲</option>
                <option value="interview">结构化面试</option>
              </select>
              <span class="filters__spacer"></span>
              <span class="field-hint">按最近更新时间排序</span>
            </div>
          </div>

          <LoadingState v-if="loading" text="正在加载任务…" inline />
          <EmptyState v-else-if="pagedTasks.length === 0" description="还没有任务，先新建一个任务" icon="clipboard" />
          <template v-else>
            <div class="table-wrap">
              <table class="table">
                <thead>
                  <tr>
                    <th>任务</th>
                    <th>模式</th>
                    <th>时长 / 内容</th>
                    <th>提交</th>
                    <th>状态</th>
                    <th class="actions">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="task in pagedTasks" :key="task.task_id">
                    <td>
                      <div class="task-cell">
                        <strong>{{ task.topic }}</strong>
                        <span>{{ task.task_id.slice(0, 8).toUpperCase() }} · 更新于 {{ formatTime(task.updated_at) }}</span>
                      </div>
                    </td>
                    <td>
                      <span class="task-mode">
                        <AppIcon :name="MODE_ICONS[task.mode]" />{{ MODE_LABELS[task.mode] }}
                      </span>
                    </td>
                    <td>
                      <span class="small">{{ formatDuration(task.duration_seconds) }}</span><br>
                      <span class="xs faint">
                        {{ task.mode === 'interview' ? `${task.question_count} 道题` : `${task.virtual_student_count} 名虚拟学生` }}
                      </span>
                    </td>
                    <td>
                      <div class="submit-progress">
                        <div class="submit-progress__head">
                          <span>{{ task.submitted_count }} / {{ task.assigned_count }}</span>
                          <span>{{ submissionPercent(task) }}%</span>
                        </div>
                      </div>
                    </td>
                    <td><span :class="statusBadge(task)">{{ STATUS_LABELS[task.status] }}</span></td>
                    <td class="actions">
                      <button type="button" class="btn btn--ghost btn--xs" @click="openGrading(task)">评分</button>
                      <button type="button" class="btn btn--ghost btn--xs" @click="openStats(task)">统计</button>
                      <button type="button" class="btn btn--ghost btn--xs" @click="openEditor(task)">详情</button>
                      <button
                        v-if="task.status === 'published' || task.status === 'closed'"
                        type="button"
                        class="btn btn--ghost btn--xs action-danger"
                        @click="openDelete(task)"
                      >
                        删除
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">
                共 {{ total }} 个任务 · 显示 {{ total === 0 ? 0 : (page - 1) * size + 1 }}—{{ Math.min(page * size, total) }}
              </span>
              <AppPagination
                v-model:page="page"
                :page-size="size"
                :total="total"
                label="任务分页"
                @update:page="changePage"
              />
            </div>
          </template>
        </div>

        <div class="alert alert--note">
          <AppIcon name="info" />
          <div><span>新建任务时可以从训练模板填充课题、教材版本、时长、权重与虚拟学生；任务创建后，模板的后续修改不会影响该任务。</span></div>
        </div>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">课程信息</h2>
              <p class="card-sub">{{ course?.name ?? '课程' }}</p>
            </div>
            <span class="badge badge--success">启用中</span>
          </div>
          <div class="card-body">
            <dl class="course-meta">
              <div class="course-meta__row"><dt>专业范围</dt><dd>{{ course?.majors.map((major) => major.name).join('、') || '—' }}</dd></div>
              <div class="course-meta__row"><dt>老师组</dt><dd>{{ course?.teachers.map((teacher) => teacher.username || teacher.account_id).join('、') || '—' }}</dd></div>
              <div class="course-meta__row"><dt>学生</dt><dd>{{ course?.student_count ?? '—' }} 人</dd></div>
              <div class="course-meta__row"><dt>结束日期</dt><dd>{{ formatTime(course?.end_at ?? null) }}</dd></div>
            </dl>
            <router-link :to="`/courses/${courseId}`" class="btn btn--secondary btn--block btn--sm side-back">
              返回课程
            </router-link>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">任务状态</h2>
              <p class="card-sub">当前课程</p>
            </div>
          </div>
          <div class="card-body">
            <div class="task-status-list">
              <div class="task-status-row"><span>已发布</span><strong>{{ publishedCount }}</strong></div>
              <div class="task-status-row"><span>已关闭</span><strong>{{ closedCount }}</strong></div>
              <div class="task-status-row"><span>全部任务</span><strong>{{ allCount }}</strong></div>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">快捷入口</h2>
            </div>
          </div>
          <div class="card-body">
            <div class="quick-links">
              <button type="button" class="quick-link" @click="openCourseStats"><AppIcon name="chart" />课程统计</button>
              <router-link class="quick-link" to="/teacher/question-bank"><AppIcon name="message" />结构化题库</router-link>
              <router-link class="quick-link" to="/teacher/training/templates"><AppIcon name="layers" />训练模板</router-link>
              <router-link class="quick-link" :to="`/teacher/courses/${courseId}/students`"><AppIcon name="users" />学生管理</router-link>
            </div>
          </div>
        </section>
      </aside>
    </div>

    <AppModal
      :model-value="deleteTarget !== null"
      title="删除课程任务"
      subtitle="仅课程 owner 可删除；删除前请确认任务状态。"
      @update:model-value="deleteTarget = null"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>
          删除「<strong>{{ deleteTarget?.topic }}</strong>」后，任务会从课程中移除，学生端不再显示，不能再开始新试讲；已提交的回放、AI 报告、教师评分与最终分保留只读。此操作不可撤销。
        </div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="deleteTarget = null">取消</button>
        <button type="button" class="btn btn--danger-solid" :disabled="deleting" @click="confirmDelete">
          {{ deleting ? '删除中…' : '删除任务' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/teacher-tasks.css"></style>

<style scoped>
.teacher-task-stat-strip {
  margin-bottom: 22px;
}

.teacher-task-filters {
  padding: 16px 18px 0;
}

.teacher-task-filters .tabs-line {
  margin-bottom: 0;
}

.teacher-task-search {
  flex: 1;
  max-width: 260px;
}

.teacher-task-mode {
  width: 150px;
}

.side-back {
  margin-top: 12px;
}

.task-status-list {
  display: grid;
  gap: 0;
}

.task-status-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 0;
  border-bottom: 1px solid var(--line);
  color: var(--text-3);
  font-size: 10px;
}

.task-status-row:last-child {
  border-bottom: 0;
}

.task-status-row strong {
  color: var(--text);
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 500;
}

.quick-link {
  border: 1px solid var(--line);
  background: var(--surface);
  cursor: pointer;
}
</style>
