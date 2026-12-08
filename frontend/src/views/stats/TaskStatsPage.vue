<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import {
  downloadTaskCsv,
  getLeaderboard,
  getTaskStats,
  listGradingSubmissions,
} from '../grading/api'
import type { GradingResponse, LeaderboardResponse, TaskStatsResponse } from '../grading/api'
import { getTeacherTask } from '../../api/tasks'
import { classOptions, dimensionLabel, formatScore } from '../grading/ui'
import { ApiError } from '../../types/api'

/**
 * Task statistics and leaderboard page (07 §13.6), laid out from `stats.html`.
 */

const route = useRoute()
const router = useRouter()
const courseId = computed(() => String(route.params.courseId ?? ''))
const taskId = computed(() => String(route.params.taskId ?? ''))

const stats = ref<TaskStatsResponse | null>(null)
const taskTitle = ref('')
const leaderboard = ref<LeaderboardResponse | null>(null)
const roster = ref<GradingResponse | null>(null)
const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')

const classId = ref('')
const page = ref(1)
const size = ref(20)
const exporting = ref(false)

const classChoices = computed(() => (roster.value ? classOptions(roster.value.items) : []))
const leaderboardTotal = computed(() => leaderboard.value?.total ?? 0)
const weakSet = computed(() => new Set(stats.value?.weak_dimensions ?? []))

const completionPercent = computed(() => {
  const summary = stats.value?.summary
  if (!summary || summary.assigned === 0) {
    return 0
  }
  return Math.round((summary.completed / summary.assigned) * 1000) / 10
})

const donutStyle = computed(() => {
  const summary = stats.value?.summary
  if (!summary || summary.assigned === 0) {
    return { background: 'var(--paper-3)' }
  }
  const percent = (value: number) => `${Math.round((value / summary.assigned) * 1000) / 10}%`
  const completed = percent(summary.completed)
  const pendingAi = percent(summary.completed + summary.pending_ai)
  const pendingTeacher = percent(summary.completed + summary.pending_ai + summary.pending_teacher)
  return {
    background: `conic-gradient(var(--success) 0 ${completed}, var(--warning) ${completed} ${pendingAi}, var(--accent) ${pendingAi} ${pendingTeacher}, var(--paper-3) ${pendingTeacher} 100%)`,
  }
})

/* ------------------------------------------------------------------ radar */

const radarCenterX = 150
const radarCenterY = 130
const radarRadius = 90

const radarDimensions = computed(() => stats.value?.dimensions ?? [])

const radarPoints = computed(() =>
  radarDimensions.value.map((item, index) => {
    const count = radarDimensions.value.length
    const angle = -Math.PI / 2 + (index * Math.PI * 2) / Math.max(1, count)
    const ratio = item.average == null ? 0 : Math.max(0, Math.min(100, item.average)) / 100
    return {
      x: radarCenterX + Math.cos(angle) * radarRadius * ratio,
      y: radarCenterY + Math.sin(angle) * radarRadius * ratio,
      labelX: radarCenterX + Math.cos(angle) * 116,
      labelY: radarCenterY + Math.sin(angle) * 116,
      label: dimensionLabel(item.dimension),
      item,
    }
  }),
)

const radarDataPolygon = computed(() =>
  radarPoints.value.map((point) => `${point.x.toFixed(1)},${point.y.toFixed(1)}`).join(' '),
)

const radarRings = computed(() =>
  [0.33, 0.66, 1].map((ratio) =>
    Array.from({ length: radarDimensions.value.length }, (_, index) => {
      const angle = -Math.PI / 2 + (index * Math.PI * 2) / Math.max(1, radarDimensions.value.length)
      return `${(radarCenterX + Math.cos(angle) * radarRadius * ratio).toFixed(1)},${(radarCenterY + Math.sin(angle) * radarRadius * ratio).toFixed(1)}`
    }).join(' '),
  ),
)

const radarAxisLines = computed(() =>
  Array.from({ length: radarDimensions.value.length }, (_, index) => {
    const angle = -Math.PI / 2 + (index * Math.PI * 2) / Math.max(1, radarDimensions.value.length)
    return {
      x: radarCenterX + Math.cos(angle) * radarRadius,
      y: radarCenterY + Math.sin(angle) * radarRadius,
    }
  }),
)

function weakSummary(): string {
  const weak = radarDimensions.value.filter((item) => weakSet.value.has(item.dimension))
  return weak
    .map((item) => `${dimensionLabel(item.dimension)} ${formatScore(item.average)}`)
    .join(' / ')
}

async function load(showLoading = true): Promise<void> {
  if (showLoading) {
    loading.value = true
  }
  errorMessage.value = ''
  errorCode.value = ''
  try {
    const [nextStats, nextLeaderboard, nextRoster, task] = await Promise.all([
      getTaskStats(taskId.value, classId.value || undefined),
      getLeaderboard(taskId.value, {
        classId: classId.value || undefined,
        page: page.value,
        size: size.value,
      }),
      listGradingSubmissions(taskId.value, { page: 1, size: 100 }),
      getTeacherTask(taskId.value).catch(() => null),
    ])
    stats.value = nextStats
    taskTitle.value = task?.topic ?? ''
    leaderboard.value = nextLeaderboard
    roster.value = nextRoster
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '统计加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

function applyClass(): void {
  page.value = 1
  void load()
}

function changePage(next: number): void {
  page.value = next
  void load(false)
}

async function exportCsv(): Promise<void> {
  exporting.value = true
  try {
    const download = await downloadTaskCsv(taskId.value, {
      classId: classId.value || undefined,
    })
    const url = URL.createObjectURL(download.blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = download.filename
    document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    URL.revokeObjectURL(url)
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '导出失败，请重试。')
  } finally {
    exporting.value = false
  }
}

function openGrading(): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks/${taskId.value}/grading`)
}

function rankClass(rank: number): string {
  if (rank === 1) {
    return 'rank-badge rank-badge--1'
  }
  if (rank === 2) {
    return 'rank-badge rank-badge--2'
  }
  if (rank === 3) {
    return 'rank-badge rank-badge--3'
  }
  return 'rank-badge'
}

function avatarTone(index: number): string {
  return ['avatar--cinnabar', 'avatar--gold', 'avatar--blue', 'avatar--ink'][index % 4]
}

void load()
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">STATISTICS / 任务统计</p>
        <h1 class="page-title">{{ taskTitle ? `${taskTitle} · 统计` : '任务统计' }}</h1>
        <p class="page-lead">
          <template v-if="stats">
            {{ stats.summary.assigned }} 人 · {{ stats.summary.submitted }} 人提交 ·
            {{ stats.summary.completed }} 人完成评分。样本不足 3 人的维度标记为「样本不足」。
          </template>
          <template v-else>查看当前任务的完成情况、维度平均分与排行榜。</template>
        </p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" :disabled="exporting" @click="exportCsv">
          <AppIcon name="download" />{{ exporting ? '导出中…' : '导出 CSV' }}
        </button>
        <button type="button" class="btn btn--secondary" @click="openGrading">
          <AppIcon name="edit" />去评分
        </button>
      </div>
    </header>

    <ErrorState
      v-if="errorMessage"
      title="统计加载失败"
      :message="errorMessage"
      :code="errorCode"
      @retry="load()"
    />
    <LoadingState v-else-if="loading" text="正在加载统计…" />

    <template v-else-if="stats">
      <div class="stat-strip task-stats-strip">
        <div class="stat">
          <div class="stat__label">分配</div>
          <div class="stat__value">{{ stats.summary.assigned }}</div>
          <div class="stat__meta">名学生</div>
        </div>
        <div class="stat">
          <div class="stat__label">提交</div>
          <div class="stat__value">{{ stats.summary.submitted }}</div>
          <div class="stat__meta">{{ stats.summary.assigned ? Math.round((stats.summary.submitted / stats.summary.assigned) * 100) : 0 }}% 提交率</div>
        </div>
        <div class="stat">
          <div class="stat__label">已完成</div>
          <div class="stat__value task-stats-completed">{{ stats.summary.completed }}</div>
          <div class="stat__meta">AI + 教师</div>
        </div>
        <div class="stat">
          <div class="stat__label">平均分</div>
          <div class="stat__value stat__value--brand">{{ formatScore(stats.summary.average_final) }}</div>
          <div class="stat__meta">已完成样本</div>
        </div>
      </div>

      <div class="stats-toolbar">
        <select v-model="classId" class="select" aria-label="班级筛选" @change="applyClass">
          <option value="">全部班级</option>
          <option v-for="item in classChoices" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
        <span class="stats-toolbar__spacer"></span>
        <span class="field-hint">统计按提交快照；退课 / 移出学生仍保留在历史行</span>
      </div>

      <div class="stats-layout">
        <div class="stats-main">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">维度平均分</h2>
                <p class="card-sub">最终分维度 · 低于 60 标记为薄弱</p>
              </div>
              <span class="badge badge--accent">{{ stats.weak_dimensions.length }} 个薄弱项</span>
            </div>
            <div class="card-body">
              <EmptyState v-if="stats.summary.completed === 0" description="暂无可统计成绩" icon="chart" />
              <template v-else>
                <div class="dim-radar">
                  <svg viewBox="0 0 300 260" role="img" aria-label="维度平均分雷达图">
                    <polygon
                      v-for="(ring, index) in radarRings"
                      :key="`ring-${index}`"
                      :points="ring"
                      fill="none"
                      stroke="var(--line)"
                      stroke-width="1"
                    />
                    <line
                      v-for="(axis, index) in radarAxisLines"
                      :key="`axis-${index}`"
                      x1="150"
                      y1="130"
                      :x2="axis.x"
                      :y2="axis.y"
                      stroke="var(--line)"
                      stroke-width="1"
                    />
                    <polygon
                      :points="radarDataPolygon"
                      fill="rgba(42,103,88,.15)"
                      stroke="var(--brand)"
                      stroke-width="1.8"
                    />
                    <g v-for="(point, index) in radarPoints" :key="`point-${index}`">
                      <circle
                        :cx="point.x"
                        :cy="point.y"
                        r="3.2"
                        :fill="weakSet.has(point.item.dimension) ? 'var(--accent)' : 'var(--brand)'"
                      />
                      <text
                        :x="point.labelX"
                        :y="point.labelY"
                        text-anchor="middle"
                        dominant-baseline="middle"
                        font-size="10"
                        fill="var(--ink-500)"
                      >
                        {{ point.label }}
                      </text>
                    </g>
                  </svg>
                  <div class="dim-radar__legend">
                    <div
                      v-for="item in stats.dimensions"
                      :key="item.dimension"
                      class="dim-radar__item"
                      :class="{ 'dim-radar__item--weak': weakSet.has(item.dimension) }"
                    >
                      <span>
                        {{ dimensionLabel(item.dimension) }}
                        <span v-if="weakSet.has(item.dimension)" class="badge badge--danger">薄弱</span>
                      </span>
                      <span>
                        <strong>{{ formatScore(item.average) }}</strong>
                        <small>{{ item.sample_count }} 人</small>
                      </span>
                    </div>
                  </div>
                </div>
                <div class="weak-callout">
                  <AppIcon name="target" />
                  <div>
                    <strong v-if="stats.weak_dimensions.length">薄弱项：{{ weakSummary() }}。</strong>
                    <strong v-else>暂无明显薄弱项。</strong>
                    课堂互动低于 60 分时，建议在下一轮任务中增加提问与追问；板书维度可结合课件结构专项练习。
                  </div>
                </div>
              </template>
            </div>
          </section>

          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">排行榜</h2>
                <p class="card-sub">仅统计已完成；同分按教师分、AI 分、账号 ID 排序</p>
              </div>
              <span class="badge">{{ leaderboardTotal }} 人</span>
            </div>
            <EmptyState v-if="(leaderboard?.items.length ?? 0) === 0" description="暂无排行榜数据" icon="podium" />
            <template v-else>
              <div class="table-wrap">
                <table class="table">
                  <thead>
                    <tr>
                      <th>名次</th>
                      <th>学生</th>
                      <th>班级</th>
                      <th class="num">AI</th>
                      <th class="num">教师</th>
                      <th class="num">最终</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="(item, index) in leaderboard?.items ?? []" :key="item.student_account_id" class="leader-row">
                      <td><span :class="rankClass(item.rank)">{{ item.rank }}</span></td>
                      <td>
                        <div class="row">
                          <span class="avatar avatar--sm" :class="avatarTone(index)">{{ item.student_name.slice(0, 1) }}</span>
                          <span class="strong">{{ item.student_name }}</span>
                        </div>
                      </td>
                      <td>{{ item.class_name }}</td>
                      <td class="num leaderboard-score">{{ formatScore(item.ai_total) }}</td>
                      <td class="num leaderboard-score">{{ formatScore(item.teacher_total) }}</td>
                      <td class="num leaderboard-score leaderboard-score--final">{{ formatScore(item.final_total) }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <div class="list-foot">
                <span class="list-foot__info">
                  共 {{ leaderboardTotal }} 名已完成学生 · 显示 {{ leaderboardTotal === 0 ? 0 : (page - 1) * size + 1 }}—{{ Math.min(page * size, leaderboardTotal) }}
                </span>
                <AppPagination
                  v-model:page="page"
                  :page-size="size"
                  :total="leaderboardTotal"
                  label="排行榜分页"
                  @update:page="changePage"
                />
              </div>
            </template>
          </section>
        </div>

        <aside class="stats-aside">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">完成情况</h2>
                <p class="card-sub">分配 {{ stats.summary.assigned }} 人</p>
              </div>
            </div>
            <div class="card-body">
              <div class="donut-wrap">
                <div class="donut" :style="donutStyle">
                  <div class="donut__center">
                    <strong>{{ completionPercent }}%</strong>
                    <span>已完成</span>
                  </div>
                </div>
                <div class="donut-legend">
                  <div class="donut-legend__row"><span><i class="donut-legend__dot"></i>已完成</span><strong>{{ stats.summary.completed }}</strong></div>
                  <div class="donut-legend__row"><span><i class="donut-legend__dot donut-legend__dot--warning"></i>待 AI</span><strong>{{ stats.summary.pending_ai }}</strong></div>
                  <div class="donut-legend__row"><span><i class="donut-legend__dot donut-legend__dot--accent"></i>待教师</span><strong>{{ stats.summary.pending_teacher }}</strong></div>
                  <div class="donut-legend__row"><span><i class="donut-legend__dot donut-legend__dot--muted"></i>未提交</span><strong>{{ stats.summary.not_submitted }}</strong></div>
                </div>
              </div>
              <p class="field-hint stats-completion-note">
                未提交 {{ stats.summary.not_submitted }} 人；已完成 {{ stats.summary.completed }} 人；
                待 AI / 待教师共 {{ stats.summary.pending_ai + stats.summary.pending_teacher }} 人。
                未完成评分的提交不进入最终分统计。
              </p>
            </div>
          </section>

          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">统计说明</h2>
              </div>
            </div>
            <div class="card-body">
              <div class="note-list">
                <div class="note-item"><AppIcon name="info" /><span>平均分只统计已完成（AI + 教师）的提交件。</span></div>
                <div class="note-item"><AppIcon name="info" /><span>样本不足 3 人的维度显示「样本不足」，不参与薄弱项判断。</span></div>
                <div class="note-item"><AppIcon name="info" /><span>排行榜同分按教师分、AI 分、账号 ID 排序。</span></div>
                <div class="note-item"><AppIcon name="info" /><span>CSV 导出包含当前筛选范围与维度分。</span></div>
              </div>
              <button type="button" class="btn btn--secondary btn--block btn--sm stats-back" @click="openGrading">
                返回评分
              </button>
            </div>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped src="../../styles/pages/stats.css"></style>

<style scoped>
.task-stats-strip {
  margin-bottom: 22px;
}

.task-stats-completed {
  color: var(--success);
}

.stats-completion-note {
  margin-top: 14px;
  line-height: 1.6;
}

.stats-back {
  margin-top: 12px;
}

.dim-radar__item .badge {
  height: 15px;
  padding: 0 5px;
  font-size: 7.5px;
}
</style>
