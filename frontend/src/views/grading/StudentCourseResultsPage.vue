<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { formatScore, statusLabel } from './ui'
import {
  aggregateDimensions,
  fetchAllStudentResults,
  fetchAllStudentTasks,
  loadResultDetails,
  rowsForCourse,
  summarizeRows,
} from './studentResults'
import type { StudentResultDetail, StudentResultRow } from './api'
import type { StudentTaskView, TaskMode } from '../../api/tasks'
import { ApiError } from '../../types/api'

/**
 * Per-course student result detail (07 §13.8).
 *
 * The route is `/student/results/courses/:courseId`; the page deliberately has
 * no in-page course switcher. Rows are the same flat result list filtered by
 * the course's task ids, and details are only loaded for completed rows.
 */

const route = useRoute()
const courseId = computed(() => String(route.params.courseId ?? ''))

const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')
const tasks = ref<StudentTaskView[]>([])
const rows = ref<StudentResultRow[]>([])
const details = ref<Map<string, StudentResultDetail>>(new Map())
const page = ref(1)
const pageSize = 10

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

const courseName = computed(
  () => tasks.value.find((task) => task.course_id === courseId.value)?.course_name ?? '课程成绩',
)

const taskMap = computed(() => {
  const map = new Map<string, StudentTaskView>()
  for (const task of tasks.value) {
    map.set(task.task_id, task)
  }
  return map
})

const summary = computed(() => summarizeRows(rows.value, details.value))
const dimensions = computed(() => aggregateDimensions(details.value))

const tableRows = computed(() =>
  rows.value.map((row) => ({
    row,
    task: taskMap.value.get(row.task_id) ?? null,
    detail: details.value.get(row.submission_id) ?? null,
  })),
)

const pagedRows = computed(() => {
  const start = (page.value - 1) * pageSize
  return tableRows.value.slice(start, start + pageSize)
})

const abilityRows = computed(() =>
  DIMENSION_DEFS.map((dimension) => ({
    ...dimension,
    value: dimensions.value[dimension.key] ?? null,
  })),
)

const weakest = computed(() => {
  const candidates = abilityRows.value
    .filter((dimension) => typeof dimension.value === 'number')
    .sort((left, right) => (left.value ?? 0) - (right.value ?? 0))
  return candidates[0] ?? null
})

const bestRow = computed(() => {
  const completed = rows.value
    .filter((row) => row.status === 'completed' && typeof row.final_total === 'number')
    .sort((left, right) => (right.final_total ?? 0) - (left.final_total ?? 0))
  return completed[0] ?? null
})

const latestComment = computed(() => {
  for (const item of tableRows.value) {
    if (item.detail?.teacher_comment) {
      return {
        comment: item.detail.teacher_comment,
        taskTitle: item.row.task_title,
        submittedAt: item.row.submitted_at,
      }
    }
  }
  return null
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  errorCode.value = ''
  try {
    const [taskList, resultRows] = await Promise.all([
      fetchAllStudentTasks(),
      fetchAllStudentResults(),
    ])
    tasks.value = taskList
    rows.value = rowsForCourse(resultRows, taskList, courseId.value)
    details.value = await loadResultDetails(rows.value)
    page.value = 1
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '课程成绩加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

function modeLabel(mode: TaskMode | undefined): string {
  return mode ? MODE_LABELS[mode] ?? mode : '—'
}

function shortDate(value: string | undefined): string {
  return value
    ? new Date(value).toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })
    : '—'
}

function reportLink(row: StudentResultRow): string {
  return `/submissions/${row.submission_id}/report`
}

function replayLink(detail: StudentResultDetail | null): string | null {
  return detail?.session_id ? `/student/sessions/${detail.session_id}/review` : null
}

function statusBadge(status: StudentResultRow['status']): string {
  if (status === 'completed') {
    return 'badge badge--success'
  }
  if (status === 'pending_teacher') {
    return 'badge badge--accent'
  }
  if (status === 'pending_ai') {
    return 'badge badge--warning'
  }
  return 'badge badge--danger'
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">COURSE RESULTS / 课程成绩</p>
        <h1 class="page-title">{{ courseName }} · 成绩</h1>
        <p class="page-lead">
          {{ summary.total }} 个任务 · {{ summary.completed }} 个已完成 · {{ summary.pending }} 个待评分。
          点击任务可查看 AI 报告或课堂回放。
        </p>
      </div>
      <div class="head-actions">
        <router-link to="/student/results" class="btn btn--secondary">
          <AppIcon name="arrow-left" />返回我的成绩
        </router-link>
        <router-link :to="`/courses/${courseId}`" class="btn btn--primary">
          <AppIcon name="book" />进入课程
        </router-link>
      </div>
    </header>

    <ErrorState
      v-if="errorMessage"
      title="课程成绩加载失败"
      :message="errorMessage"
      :code="errorCode"
      @retry="load"
    />
    <LoadingState v-else-if="loading" text="正在加载课程成绩…" />

    <template v-else>
      <div class="stat-strip course-score-stat-strip">
        <div class="stat">
          <div class="stat__label">课程平均分</div>
          <div class="stat__value stat__value--brand">{{ formatScore(summary.averageFinal) }}</div>
          <div class="stat__meta">{{ summary.completed }} / {{ summary.total }} 个任务已完成</div>
        </div>
        <div class="stat">
          <div class="stat__label">AI 平均</div>
          <div class="stat__value">{{ formatScore(summary.averageAi) }}</div>
          <div class="stat__meta">已完成评测</div>
        </div>
        <div class="stat">
          <div class="stat__label">教师平均</div>
          <div class="stat__value">{{ formatScore(summary.averageTeacher) }}</div>
          <div class="stat__meta">已完成评分</div>
        </div>
        <div class="stat">
          <div class="stat__label">最高分</div>
          <div class="stat__value">{{ formatScore(summary.bestFinal) }}</div>
          <div class="stat__meta">{{ bestRow?.task_title ?? '暂无已完成评分' }}</div>
        </div>
      </div>

      <div class="course-score-layout">
        <div class="course-score-main">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">任务分数</h2>
                <p class="card-sub">AI / 教师 / 最终分并列；未完成评分的任务不显示最终分</p>
              </div>
              <span class="badge">{{ rows.length }} 个任务</span>
            </div>
            <EmptyState v-if="rows.length === 0" description="该课程暂无成绩记录；完成提交后会在这里显示任务级分数。" icon="chart" />
            <template v-else>
              <div class="table-wrap">
                <table class="table">
                  <thead>
                    <tr>
                      <th>任务</th>
                      <th>模式</th>
                      <th>提交时间</th>
                      <th class="num">AI</th>
                      <th class="num">教师</th>
                      <th class="num">最终</th>
                      <th>状态</th>
                      <th class="actions">操作</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="item in pagedRows" :key="item.row.submission_id">
                      <td>
                        <div class="task-cell">
                          <strong>
                            <router-link :to="`/student/results/${item.row.submission_id}`">
                              {{ item.row.task_title }}
                            </router-link>
                          </strong>
                          <span>{{ item.task?.course_name ?? courseName }}</span>
                        </div>
                      </td>
                      <td><span class="task-mode">{{ modeLabel(item.task?.mode) }}</span></td>
                      <td class="score-mono score-mono--muted">{{ shortDate(item.row.submitted_at) }}</td>
                      <td class="num score-mono">{{ formatScore(item.detail?.ai_total ?? null) }}</td>
                      <td class="num score-mono" :class="{ 'score-mono--muted': item.detail?.teacher_total == null }">
                        {{ formatScore(item.detail?.teacher_total ?? null) }}
                      </td>
                      <td class="num">
                        <span class="final-score" :class="{ 'final-score--muted': item.row.final_total == null }">
                          {{ formatScore(item.row.final_total) }}
                        </span>
                      </td>
                      <td>
                        <span :class="statusBadge(item.row.status)">{{ statusLabel(item.row.status) }}</span>
                      </td>
                      <td class="actions">
                        <router-link :to="reportLink(item.row)">报告</router-link>
                        <router-link
                          v-if="replayLink(item.detail)"
                          :to="replayLink(item.detail)!"
                        >
                          回放
                        </router-link>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <div class="list-foot">
                <span class="list-foot__info">
                  共 {{ rows.length }} 个任务 · 显示
                  {{ rows.length === 0 ? 0 : (page - 1) * pageSize + 1 }}—{{ Math.min(page * pageSize, rows.length) }}
                </span>
                <AppPagination
                  v-model:page="page"
                  :page-size="pageSize"
                  :total="rows.length"
                  label="课程任务分页"
                />
              </div>
              <div class="card-foot course-score-foot">
                <span class="field-hint">最终分 = AI 分 × 70% + 教师分 × 30%</span>
                <router-link to="/student/tasks" class="btn btn--ghost btn--sm">
                  查看任务列表 <AppIcon name="arrow-right" />
                </router-link>
              </div>
            </template>
          </section>

          <section class="card course-score-note-card">
            <div class="course-score-note">
              <AppIcon name="info" />
              <span>成绩只显示本人；不显示班级排名。待 AI / 待教师的提交会在完成后自动出现在本页，不需要手动刷新。</span>
            </div>
          </section>
        </div>

        <aside class="course-score-aside">
          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">成绩构成</h2>
                <p class="card-sub">本课程任务权重</p>
              </div>
            </div>
            <div class="card-body">
              <div class="weight-bar">
                <div class="weight-bar__ai"></div>
                <div class="weight-bar__teacher"></div>
              </div>
              <div class="weight-legend">
                <span><i></i>AI 70%</span>
                <span><i></i>教师 30%</span>
              </div>
              <div class="score-pair">
                <div class="score-pair__box">
                  <span>AI 平均</span>
                  <strong>{{ formatScore(summary.averageAi) }}</strong>
                </div>
                <div class="score-pair__box score-pair__box--brand">
                  <span>课程平均</span>
                  <strong>{{ formatScore(summary.averageFinal) }}</strong>
                </div>
              </div>
            </div>
          </section>

          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">教师评语</h2>
                <p class="card-sub">{{ latestComment ? `${latestComment.taskTitle} · 最近一次评分` : '最近一次评分' }}</p>
              </div>
            </div>
            <div class="card-body">
              <div v-if="latestComment" class="comment-card">
                {{ latestComment.comment }}
              </div>
              <EmptyState v-else description="暂无教师评语" icon="message" />
            </div>
          </section>

          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">课程能力画像</h2>
                <p class="card-sub">已完成任务平均</p>
              </div>
            </div>
            <div class="card-body">
              <EmptyState v-if="abilityRows.every((row) => row.value == null)" description="暂无已完成评测的维度数据" icon="target" />
              <div v-else class="ability-list">
                <div
                  v-for="row in abilityRows"
                  :key="row.key"
                  class="ability-row"
                  :class="{ 'ability-row--weak': row.key === weakest?.key }"
                >
                  <span>{{ row.label }}</span>
                  <strong>{{ row.value == null ? '—' : formatScore(row.value) }}</strong>
                </div>
              </div>
              <router-link to="/student/results" class="btn btn--secondary btn--block btn--sm ability-back">
                返回成绩总览
              </router-link>
            </div>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped src="../../styles/pages/student-course-results.css"></style>

<style scoped>
.course-score-stat-strip {
  margin-bottom: 22px;
}

.course-score-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.course-score-note-card {
  padding: 16px 18px;
}

.ability-back {
  margin-top: 12px;
}

.task-cell a {
  color: var(--text);
}

.task-cell a:hover {
  color: var(--brand);
}
</style>
