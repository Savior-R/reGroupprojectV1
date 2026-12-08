<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import AppIcon from '../../components/common/AppIcon.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { formatScore, statusLabel } from './ui'
import {
  aggregateDimensions,
  buildCourseGroups,
  fetchAllStudentResults,
  fetchAllStudentTasks,
  loadResultDetails,
  summarizeRows,
} from './studentResults'
import type { CourseResultGroup } from './studentResults'
import type { StudentResultDetail } from './api'
import { ApiError } from '../../types/api'

/**
 * Student "my results" overview (07 §13.8).
 *
 * The backend returns one flat submission list; the page joins it with the
 * assigned task list to build the documented per-course cards. Only completed
 * rows show a score. AI / teacher averages and the ability profile come from
 * the existing per-submission detail endpoint, never from a fabricated client
 * calculation on pending rows.
 */

const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')
const groups = ref<CourseResultGroup[]>([])
const details = ref<Map<string, StudentResultDetail>>(new Map())
const coursePage = ref(1)
const courseSize = 6

const DIMENSION_DEFS = [
  { key: 'content', label: '教学内容' },
  { key: 'expression', label: '教学表达' },
  { key: 'interaction', label: '课堂互动' },
  { key: 'board', label: '板书 / PPT' },
  { key: 'time', label: '时间管理' },
] as const

const summaries = computed(() =>
  groups.value.map((group) => ({
    group,
    summary: summarizeRows(group.rows, details.value),
  })),
)

const pagedSummaries = computed(() => {
  const start = (coursePage.value - 1) * courseSize
  return summaries.value.slice(start, start + courseSize)
})

const overall = computed(() => {
  const rows = groups.value.flatMap((group) => group.rows)
  return summarizeRows(rows, details.value)
})

const recentRows = computed(() =>
  groups.value
    .flatMap((group) => group.rows.map((row) => ({ row, group })))
    .sort((a, b) => (b.row.submitted_at ?? '').localeCompare(a.row.submitted_at ?? ''))
    .slice(0, 3),
)

const dimensions = computed(() => aggregateDimensions(details.value))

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

const trendRows = computed(() => {
  const rows = groups.value
    .flatMap((group) => group.rows)
    .filter((row) => row.status === 'completed' && typeof row.final_total === 'number')
    .sort((left, right) => (right.submitted_at ?? '').localeCompare(left.submitted_at ?? ''))
    .slice(0, 4)
    .reverse()
  if (rows.length === 0) {
    return []
  }
  const low = Math.min(...rows.map((row) => row.final_total ?? 0))
  const high = Math.max(...rows.map((row) => row.final_total ?? 0))
  const span = Math.max(1, high - low)
  return rows.map((row, index) => ({
    ...row,
    height: 52 + Math.round((((row.final_total ?? low) - low) / span) * 34),
    current: index === rows.length - 1,
  }))
})

const trendDelta = computed(() => {
  if (trendRows.value.length < 2) {
    return null
  }
  const first = trendRows.value[0].final_total ?? 0
  const last = trendRows.value[trendRows.value.length - 1].final_total ?? 0
  return Math.round((last - first) * 10) / 10
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  errorCode.value = ''
  groups.value = []
  details.value = new Map()
  try {
    const [tasks, rows] = await Promise.all([
      fetchAllStudentTasks(),
      fetchAllStudentResults(),
    ])
    groups.value = buildCourseGroups(rows, tasks)
    coursePage.value = 1
    details.value = await loadResultDetails(rows)
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '成绩列表加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

function courseLink(group: CourseResultGroup): string | null {
  return group.courseId ? `/student/results/courses/${group.courseId}` : null
}

function courseTone(index: number): string {
  return ['', 'course-result-cover--gold', 'course-result-cover--blue'][index % 3]
}

function courseCode(group: CourseResultGroup): string {
  return `${group.courseName.slice(0, 3).toUpperCase()} · 课程成绩`
}

function shortDate(value: string): string {
  return new Date(value).toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })
}

function recentText(group: CourseResultGroup): string {
  const rows = group.rows
    .filter((row) => row.status === 'completed')
    .slice(0, 2)
    .map((row) => `${row.task_title} ${formatScore(row.final_total)}`)
  return rows.length > 0 ? `最近：${rows.join(' · ')}` : '暂无已完成评分'
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">RESULTS / 我的成绩</p>
        <h1 class="page-title">我的成绩</h1>
        <p class="page-lead">按课程查看成绩；进入课程可以查看每个任务的 AI 分、教师分与最终分。只显示本人成绩，不含班级排名。</p>
      </div>
      <div class="head-actions">
        <router-link to="/student/training" class="btn btn--secondary">
          <AppIcon name="sparkles" />去训练
        </router-link>
        <router-link to="/student/tasks" class="btn btn--secondary">
          <AppIcon name="clipboard" />我的任务
        </router-link>
      </div>
    </header>

    <ErrorState
      v-if="errorMessage"
      title="成绩加载失败"
      :message="errorMessage"
      :code="errorCode"
      @retry="load"
    />
    <LoadingState v-else-if="loading" text="正在加载成绩…" />

    <template v-else>
      <div class="stat-strip results-stat-strip">
        <div class="stat">
          <div class="stat__label">在学课程</div>
          <div class="stat__value">{{ groups.length }}</div>
          <div class="stat__meta">本学期</div>
        </div>
        <div class="stat">
          <div class="stat__label">已完成任务</div>
          <div class="stat__value">{{ overall.completed }}</div>
          <div class="stat__meta">跨 {{ groups.length }} 门课程</div>
        </div>
        <div class="stat">
          <div class="stat__label">平均分</div>
          <div class="stat__value stat__value--brand">{{ formatScore(overall.averageFinal) }}</div>
          <div class="stat__meta">已完成任务</div>
        </div>
        <div class="stat">
          <div class="stat__label">待评分</div>
          <div class="stat__value stat__value--accent">{{ overall.pending }}</div>
          <div class="stat__meta">待 AI / 待教师</div>
        </div>
      </div>

      <EmptyState v-if="groups.length === 0" description="暂无成绩记录；完成任务并完成评测后会在这里按课程汇总。" icon="chart" />

      <div v-else class="results-layout">
        <div class="results-main">
          <div class="results-note">
            <AppIcon name="info" />
            <span>成绩按课程归档。点击「查看课程成绩」查看该课程每个任务的分数、报告与回放；未完成的提交不显示半成品分数。</span>
          </div>

          <article
            v-for="({ group, summary }, index) in pagedSummaries"
            :key="group.courseId || group.courseName"
            class="course-result-card"
          >
            <div class="course-result-cover" :class="courseTone(index)">
              <div>
                <span class="course-result-cover__code">{{ courseCode(group) }}</span>
                <h2>{{ group.courseName }}</h2>
                <p class="course-result-cover__teacher">{{ group.taskIds.size }} 个任务 · {{ summary.completed }} 个已完成</p>
              </div>
              <div class="course-result-cover__foot">
                <span>课程平均分</span>
                <strong>{{ formatScore(summary.averageFinal) }}</strong>
              </div>
            </div>
            <div class="course-result-body">
              <div class="course-result-top">
                <div>
                  <span class="course-result-score-label">COURSE AVERAGE</span>
                  <span class="course-result-score">
                    {{ formatScore(summary.averageFinal) }} <small>/ 100</small>
                  </span>
                </div>
                <div class="course-result-mini">
                  <span>AI <strong>{{ formatScore(summary.averageAi) }}</strong></span>
                  <span>教师 <strong>{{ formatScore(summary.averageTeacher) }}</strong></span>
                  <span>最高 <strong>{{ formatScore(summary.bestFinal) }}</strong></span>
                </div>
              </div>
              <div class="course-result-progress">
                <div class="course-result-progress__head">
                  <span>任务完成</span>
                  <span>{{ summary.completed }} / {{ summary.total }} · {{ summary.total ? Math.round((summary.completed / summary.total) * 100) : 0 }}%</span>
                </div>
              </div>
              <div class="course-result-foot">
                <span><AppIcon name="clock" />{{ recentText(group) }}</span>
                <router-link
                  v-if="courseLink(group)"
                  :to="courseLink(group)!"
                  class="btn btn--primary btn--sm"
                >
                  查看课程成绩 <AppIcon name="arrow-right" />
                </router-link>
                <span v-else class="faint">课程信息已不可用</span>
              </div>
            </div>
          </article>

          <div class="list-foot">
            <span class="list-foot__info">共 {{ summaries.length }} 门课程 · 显示 {{ summaries.length === 0 ? 0 : (coursePage - 1) * courseSize + 1 }}—{{ Math.min(coursePage * courseSize, summaries.length) }}</span>
            <AppPagination
              v-model:page="coursePage"
              :page-size="courseSize"
              :total="summaries.length"
              label="课程成绩分页"
            />
          </div>

          <section class="recent-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">最近任务成绩</h2>
                <p class="card-sub">按提交时间排序 · 点击查看成绩详情</p>
              </div>
              <router-link to="/student/tasks" class="btn btn--ghost btn--sm">
                全部任务 <AppIcon name="arrow-right" />
              </router-link>
            </div>
            <EmptyState v-if="recentRows.length === 0" description="暂无已完成成绩" icon="chart" />
            <div v-else class="recent-list">
              <router-link
                v-for="{ row, group } in recentRows"
                :key="row.submission_id"
                :to="`/student/results/${row.submission_id}`"
                class="recent-item"
              >
                <span class="avatar avatar--sm avatar--cinnabar">{{ row.task_title.slice(0, 1) }}</span>
                <div class="recent-item__main">
                  <strong>{{ row.task_title }}</strong>
                  <span>{{ group.courseName }} · {{ shortDate(row.submitted_at) }} 提交 · {{ statusLabel(row.status) }}</span>
                </div>
                <span class="recent-item__score">{{ formatScore(row.final_total) }}</span>
                <span class="btn btn--ghost btn--xs">详情</span>
              </router-link>
            </div>
          </section>
        </div>

        <aside class="results-aside">
          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">成绩构成</h2>
                <p class="card-sub">任务级权重</p>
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
              <p class="field-hint results-weight-note">权重由教师在任务评分配置中确定；AI 与教师都完成后才生成最终分。</p>
            </div>
          </section>

          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">最近趋势</h2>
                <p class="card-sub">最近 {{ trendRows.length }} 次最终分</p>
              </div>
              <span v-if="trendDelta != null" class="badge" :class="trendDelta >= 0 ? 'badge--success' : 'badge--danger'">
                {{ trendDelta >= 0 ? '+' : '' }}{{ trendDelta }}
              </span>
            </div>
            <div class="card-body">
              <div v-if="trendRows.length === 0" class="field-hint">暂无已完成评分的成绩趋势。</div>
              <div v-else class="trend">
                <div
                  v-for="row in trendRows"
                  :key="row.submission_id"
                  class="trend__bar"
                  :class="{ 'trend__bar--current': row.current }"
                  :style="{ height: `${row.height}%` }"
                >
                  <span>{{ formatScore(row.final_total) }}</span>
                  <em>{{ shortDate(row.submitted_at) }}</em>
                </div>
              </div>
              <p class="trend-note">趋势按最终分绘制；未完成评分的任务不计入。</p>
            </div>
          </section>

          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">能力画像</h2>
                <p class="card-sub">已完成任务平均</p>
              </div>
            </div>
            <div class="card-body">
              <EmptyState v-if="abilityRows.every((row) => row.value == null)" description="暂无能力维度" icon="target" />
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
              <div v-if="weakest" class="next-step">
                <strong>下一步：{{ weakest.label }}</strong>
                <p>在自由训练中加练对应关键动作，完成后对比本次报告。</p>
                <router-link to="/student/training" class="btn btn--ghost btn--xs">
                  去训练 <AppIcon name="arrow-right" />
                </router-link>
              </div>
            </div>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped src="../../styles/pages/student-results.css"></style>

<style scoped>
.results-stat-strip {
  margin-bottom: 22px;
}

.results-weight-note {
  margin-top: 12px;
  line-height: 1.65;
}

.course-result-cover strong {
  color: #f4f7f2;
  font-family: var(--font-serif);
  font-size: 22px;
  font-weight: 600;
}

.recent-item {
  color: inherit;
  text-decoration: none;
}

.recent-item:hover .btn {
  color: var(--brand);
}
</style>
