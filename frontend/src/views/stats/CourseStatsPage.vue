<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { getCourseStats, listGradingSubmissions } from '../grading/api'
import type { CourseStatsResponse } from '../grading/api'
import { classOptions, formatScore, modeLabel } from '../grading/ui'
import { ApiError } from '../../types/api'

/**
 * Course statistics page (07 §13.7). Aggregates completed submissions with a
 * pooled average, not an average of task averages. Layout follows the
 * `stats.html` visual language: page head, stat strip, task table, side cards.
 */

const route = useRoute()
const router = useRouter()
const courseId = computed(() => String(route.params.courseId ?? ''))

const stats = ref<CourseStatsResponse | null>(null)
const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')
const classId = ref('')
const classChoices = ref<Array<{ value: string; label: string }>>([])

const completionPercent = computed(() => {
  const summary = stats.value?.summary
  if (!summary || summary.assigned === 0) {
    return 0
  }
  return Math.round((summary.completed / summary.assigned) * 1000) / 10
})

const submitPercent = computed(() => {
  const summary = stats.value?.summary
  if (!summary || summary.assigned === 0) {
    return 0
  }
  return Math.round((summary.submitted / summary.assigned) * 1000) / 10
})

const donutStyle = computed(() => {
  const summary = stats.value?.summary
  if (!summary || summary.assigned === 0) {
    return { background: 'var(--paper-3)' }
  }
  const pct = (value: number) => `${Math.round((value / summary.assigned) * 1000) / 10}%`
  return {
    background: `conic-gradient(var(--success) 0 ${pct(summary.completed)}, var(--warning) ${pct(summary.completed)} ${pct(summary.submitted)}, var(--paper-3) ${pct(summary.submitted)} 100%)`,
  }
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  errorCode.value = ''
  try {
    stats.value = await getCourseStats(courseId.value, classId.value || undefined)
    if (stats.value.tasks.length > 0) {
      const roster = await listGradingSubmissions(stats.value.tasks[0].task_id, {
        page: 1,
        size: 100,
      })
      classChoices.value = classOptions(roster.items)
    } else {
      classChoices.value = []
    }
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '课程统计加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

function applyClass(): void {
  void load()
}

function openTaskStats(taskId: string): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks/${taskId}/stats`)
}

function taskSubmitPercent(assigned: number, submitted: number): number {
  return assigned > 0 ? Math.round((submitted / assigned) * 100) : 0
}

function taskCompletionPercent(assigned: number, completed: number): number {
  return assigned > 0 ? Math.round((completed / assigned) * 100) : 0
}

void load()
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">STATISTICS / 课程统计</p>
        <h1 class="page-title">课程统计</h1>
        <p class="page-lead">课程内所有已完成提交件的合并平均分；不跨课程。进入任务可查看维度、薄弱项与排行榜。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="load">刷新</button>
        <router-link :to="`/courses/${courseId}`" class="btn btn--secondary">
          <AppIcon name="arrow-left" />返回课程
        </router-link>
      </div>
    </header>

    <ErrorState
      v-if="errorMessage"
      title="课程统计加载失败"
      :message="errorMessage"
      :code="errorCode"
      @retry="load"
    />
    <LoadingState v-else-if="loading" text="正在加载课程统计…" />

    <template v-else-if="stats">
      <div class="stat-strip course-stats-strip">
        <div class="stat">
          <div class="stat__label">任务数</div>
          <div class="stat__value">{{ stats.summary.tasks }}</div>
          <div class="stat__meta">课程内任务</div>
        </div>
        <div class="stat">
          <div class="stat__label">分配</div>
          <div class="stat__value">{{ stats.summary.assigned }}</div>
          <div class="stat__meta">人次</div>
        </div>
        <div class="stat">
          <div class="stat__label">提交</div>
          <div class="stat__value">{{ stats.summary.submitted }}</div>
          <div class="stat__meta">{{ submitPercent }}% 提交率</div>
        </div>
        <div class="stat">
          <div class="stat__label">课程平均</div>
          <div class="stat__value stat__value--brand">{{ formatScore(stats.summary.average_final) }}</div>
          <div class="stat__meta">已完成 {{ stats.summary.completed }} 人次</div>
        </div>
      </div>

      <div class="stats-toolbar">
        <select v-model="classId" class="select" aria-label="班级筛选" @change="applyClass">
          <option value="">全部班级</option>
          <option v-for="item in classChoices" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
        <span class="stats-toolbar__spacer"></span>
        <span class="field-hint">课程统计按已完成提交件合并计算，不跨课程</span>
      </div>

      <div class="stats-layout">
        <div class="stats-main">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">任务明细</h2>
                <p class="card-sub">每个任务的提交与完成情况</p>
              </div>
              <span class="badge">{{ stats.tasks.length }} 个任务</span>
            </div>
            <EmptyState v-if="stats.tasks.length === 0" description="该课程暂无已发布任务" icon="clipboard" />
            <template v-else>
              <div class="table-wrap">
                <table class="table">
                  <thead>
                    <tr>
                      <th>任务</th>
                      <th>模式</th>
                      <th class="num">分配</th>
                      <th class="num">提交</th>
                      <th class="num">完成</th>
                      <th class="num">平均分</th>
                      <th class="actions">操作</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="task in stats.tasks" :key="task.task_id">
                      <td>
                        <div class="task-cell">
                          <strong>{{ task.topic }}</strong>
                          <span>提交率 {{ taskSubmitPercent(task.assigned, task.submitted) }}%</span>
                        </div>
                      </td>
                      <td><span class="task-mode">{{ modeLabel(task.mode) }}</span></td>
                      <td class="num">{{ task.assigned }}</td>
                      <td class="num">{{ task.submitted }}</td>
                      <td class="num">{{ task.completed }} <span class="field-hint">({{ taskCompletionPercent(task.assigned, task.completed) }}%)</span></td>
                      <td class="num"><span class="final-score">{{ formatScore(task.average_final) }}</span></td>
                      <td class="actions">
                        <button type="button" class="btn btn--ghost btn--xs" @click="openTaskStats(task.task_id)">
                          查看统计
                        </button>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <div class="list-foot">
                <span class="list-foot__info">共 {{ stats.tasks.length }} 个任务</span>
              </div>
            </template>
          </section>
        </div>

        <aside class="stats-aside">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">完成情况</h2>
                <p class="card-sub">分配 {{ stats.summary.assigned }} 人次</p>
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
                  <div class="donut-legend__row"><span><i class="donut-legend__dot donut-legend__dot--warning"></i>已提交</span><strong>{{ stats.summary.submitted }}</strong></div>
                  <div class="donut-legend__row"><span><i class="donut-legend__dot donut-legend__dot--muted"></i>未提交</span><strong>{{ Math.max(0, stats.summary.assigned - stats.summary.submitted) }}</strong></div>
                </div>
              </div>
              <p class="field-hint course-stats-note">
                已完成 {{ stats.summary.completed }} 人次；已提交 {{ stats.summary.submitted }} 人次。
                未完成评分的提交不进入平均分统计。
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
                <div class="note-item"><AppIcon name="info" /><span>课程平均分取全部已完成提交件的合并平均，不是任务平均分的平均。</span></div>
                <div class="note-item"><AppIcon name="info" /><span>任务明细中的提交 / 完成按该任务的学生人次统计。</span></div>
                <div class="note-item"><AppIcon name="info" /><span>进入任务统计可查看维度平均分、薄弱项与排行榜。</span></div>
              </div>
            </div>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped src="../../styles/pages/stats.css"></style>

<style scoped>
.course-stats-strip {
  margin-bottom: 22px;
}

.course-stats-note {
  margin-top: 14px;
  line-height: 1.6;
}

.task-cell {
  min-width: 0;
}

.task-cell strong {
  display: block;
  color: var(--text);
  font-size: 11px;
  font-weight: 600;
}

.task-cell span {
  display: block;
  margin-top: 1px;
  color: var(--text-3);
  font-size: 8.5px;
}

.task-mode {
  color: var(--text-2);
  font-size: 9.5px;
}

.final-score {
  color: var(--brand);
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 500;
}
</style>
