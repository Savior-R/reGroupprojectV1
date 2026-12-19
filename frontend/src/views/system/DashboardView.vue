<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { init, use } from 'echarts/core'
import type { EChartsCoreOption, EChartsType } from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { setToken } from '../../api/auth'
import { getDashboardOverview } from '../../api/systemDashboard'
import type { DashboardMetric, DashboardOverview } from '../../api/systemDashboard'

/**
 * 系统管理员数据大屏（20 §4 / 09 §6.8）：
 * 全屏深色大屏、ECharts 可视化、10 秒轮询、支持全屏与 7 / 30 天切换。
 * 只展示跨校聚合统计，不展示个人明细。
 */

use([LineChart, BarChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

const POLL_INTERVAL_MS = 10_000
const RANGE_OPTIONS = [
  { value: 7, label: '近 7 天' },
  { value: 30, label: '近 30 天' },
] as const

const ROLE_LABELS: Record<string, string> = {
  student: '学生',
  teacher: '教师',
  admin: '学校管理员',
  system_admin: '系统管理员',
}
const MODE_LABELS: Record<string, string> = {
  free: '自由试讲',
  scenario: '情景模拟',
  interview: '结构化面试',
}
const EVAL_LABELS: Record<string, string> = {
  pending: '待处理',
  running: '评测中',
  completed: '已完成',
  partial: '部分完成',
  failed: '失败',
}
const COLORS = {
  amber: '#E0A44A',
  green: '#5FB7A1',
  red: '#D95F4A',
  blue: '#6C8FB0',
  violet: '#A78BFA',
  muted: '#93A49D',
}
const ROLE_COLORS: Record<string, string> = {
  student: COLORS.green,
  teacher: COLORS.amber,
  admin: COLORS.blue,
  system_admin: COLORS.violet,
}
const EVAL_COLORS: Record<string, string> = {
  completed: COLORS.green,
  partial: COLORS.amber,
  running: COLORS.blue,
  pending: COLORS.violet,
  failed: COLORS.red,
}

const router = useRouter()
const days = ref(7)
const overview = ref<DashboardOverview | null>(null)
const loading = ref(false)
const error = ref('')
const lastUpdated = ref<Date | null>(null)
const now = ref(new Date())
const isFullscreen = ref(false)
const screenRef = ref<HTMLElement | null>(null)
const trendRef = ref<HTMLElement | null>(null)
const roleRef = ref<HTMLElement | null>(null)
const modeRef = ref<HTMLElement | null>(null)
const evalRef = ref<HTMLElement | null>(null)

const charts: Partial<Record<'trend' | 'role' | 'mode' | 'eval', EChartsType>> = {}
let pollTimer: number | undefined
let clockTimer: number | undefined
let resizeObserver: ResizeObserver | undefined

const numberFormat = new Intl.NumberFormat('zh-CN')

function formatNumber(value: number): string {
  return numberFormat.format(value)
}

const clockText = computed(() =>
  now.value.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  }),
)

const updatedText = computed(() => {
  if (!lastUpdated.value) {
    return '等待首次加载'
  }
  if (loading.value) {
    return '刷新中…'
  }
  return `更新于 ${lastUpdated.value.toLocaleTimeString('zh-CN', { hour12: false })}`
})

const kpiCards = computed(() => {
  const counts = overview.value?.counts
  if (!counts) {
    return []
  }
  return [
    { key: 'schools', label: '学校总数', value: counts.schools, hint: '平台接入学校' },
    {
      key: 'accounts',
      label: '账号总数',
      value: counts.accounts,
      hint: `学生 ${formatNumber(counts.students)} · 教师 ${formatNumber(counts.teachers)}`,
    },
    {
      key: 'courses',
      label: '课程总数',
      value: counts.courses,
      hint: `启用 ${formatNumber(counts.active_courses)} · 归档 ${formatNumber(counts.archived_courses)}`,
    },
    {
      key: 'tasks',
      label: '任务总数',
      value: counts.tasks,
      hint: `发布中 ${formatNumber(counts.published_tasks)} · 已结束 ${formatNumber(counts.closed_tasks)}`,
    },
    { key: 'sessions', label: '课堂场次', value: counts.sessions, hint: '课堂 + 面试 + 训练' },
    { key: 'submissions', label: '提交数', value: counts.submissions, hint: '任务提交件' },
    {
      key: 'evaluations',
      label: 'AI 评测',
      value: counts.evaluations,
      hint: `完成 ${formatNumber(counts.evaluations_completed)} · 失败 ${formatNumber(counts.evaluations_failed)}`,
    },
    { key: 'training', label: '训练记录', value: counts.training_records, hint: '训练模式记录' },
    { key: 'questions', label: '题库题目', value: counts.questions, hint: '结构化面试题库' },
  ]
})

const topSchools = computed(() => {
  const rows = overview.value?.top_schools ?? []
  const maxSubmissions = Math.max(1, ...rows.map((row) => row.submissions))
  return rows.map((row, index) => ({
    ...row,
    rank: index + 1,
    barPercent: Math.max(6, Math.round((row.submissions / maxSubmissions) * 100)),
  }))
})

function chartOptions(): Record<string, EChartsCoreOption> | null {
  const data = overview.value
  if (!data) {
    return null
  }
  const axisText = '#93A49D'
  const gridLine = 'rgba(233,238,233,0.08)'

  const trendOption: EChartsCoreOption = {
    backgroundColor: 'transparent',
    color: [COLORS.amber, COLORS.green, COLORS.blue, COLORS.red],
    tooltip: {
      trigger: 'axis',
      backgroundColor: 'rgba(13,25,22,0.94)',
      borderColor: 'rgba(233,238,233,0.14)',
      textStyle: { color: '#E9EEE9' },
    },
    legend: {
      top: 0,
      right: 0,
      textStyle: { color: axisText, fontSize: 12 },
      itemWidth: 14,
      itemHeight: 8,
    },
    grid: { left: 8, right: 16, top: 36, bottom: 4, containLabel: true },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: data.trends.labels,
      axisLine: { lineStyle: { color: gridLine } },
      axisTick: { show: false },
      axisLabel: {
        color: axisText,
        fontSize: 11,
        formatter: (value: string) => value.slice(5),
      },
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      axisLabel: { color: axisText, fontSize: 11 },
      splitLine: { lineStyle: { color: gridLine } },
    },
    series: [
      { name: '新增账号', type: 'line', smooth: true, symbol: 'none', lineStyle: { width: 2 }, areaStyle: { opacity: 0.08 }, data: data.trends.accounts },
      { name: '新增课程', type: 'line', smooth: true, symbol: 'none', lineStyle: { width: 2 }, areaStyle: { opacity: 0.08 }, data: data.trends.courses },
      { name: '新增提交', type: 'line', smooth: true, symbol: 'none', lineStyle: { width: 2 }, areaStyle: { opacity: 0.08 }, data: data.trends.submissions },
      { name: '新增评测', type: 'line', smooth: true, symbol: 'none', lineStyle: { width: 2 }, areaStyle: { opacity: 0.08 }, data: data.trends.evaluations },
    ],
  }

  const pieBase = {
    backgroundColor: 'transparent',
    tooltip: {
      trigger: 'item',
      backgroundColor: 'rgba(13,25,22,0.94)',
      borderColor: 'rgba(233,238,233,0.14)',
      textStyle: { color: '#E9EEE9' },
      formatter: '{b}: {c} ({d}%)',
    },
    legend: {
      bottom: 0,
      textStyle: { color: axisText, fontSize: 11 },
      itemWidth: 10,
      itemHeight: 10,
    },
  }

  const roleData = data.accounts_by_role.map((item: DashboardMetric) => ({
    name: ROLE_LABELS[item.key] ?? item.key,
    value: item.value,
    itemStyle: { color: ROLE_COLORS[item.key] ?? COLORS.green },
  }))
  const roleOption: EChartsCoreOption = {
    ...pieBase,
    series: [{
      type: 'pie',
      radius: ['46%', '70%'],
      center: ['50%', '44%'],
      avoidLabelOverlap: true,
      itemStyle: { borderColor: '#0D1916', borderWidth: 2 },
      label: { color: '#E9EEE9', fontSize: 11, formatter: '{b}\n{c}' },
      labelLine: { lineStyle: { color: 'rgba(233,238,233,0.24)' } },
      data: roleData,
    }],
  }

  const modeData = data.tasks_by_mode.map((item: DashboardMetric) => ({
    name: MODE_LABELS[item.key] ?? item.key,
    value: item.value,
  }))
  const modeOption: EChartsCoreOption = {
    backgroundColor: 'transparent',
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: 'rgba(13,25,22,0.94)',
      borderColor: 'rgba(233,238,233,0.14)',
      textStyle: { color: '#E9EEE9' },
    },
    grid: { left: 8, right: 16, top: 16, bottom: 4, containLabel: true },
    xAxis: {
      type: 'category',
      data: modeData.map((item) => item.name),
      axisLine: { lineStyle: { color: gridLine } },
      axisTick: { show: false },
      axisLabel: { color: axisText, fontSize: 11 },
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      axisLabel: { color: axisText, fontSize: 11 },
      splitLine: { lineStyle: { color: gridLine } },
    },
    series: [{
      type: 'bar',
      barWidth: 28,
      itemStyle: {
        borderRadius: [4, 4, 0, 0],
        color: (params: { dataIndex: number }) =>
          [COLORS.amber, COLORS.green, COLORS.blue][params.dataIndex] ?? COLORS.amber,
      },
      label: { show: true, position: 'top', color: '#E9EEE9', fontSize: 11 },
      data: modeData.map((item) => item.value),
    }],
  }

  const evalData = data.evaluations_by_status.map((item: DashboardMetric) => ({
    name: EVAL_LABELS[item.key] ?? item.key,
    value: item.value,
    itemStyle: { color: EVAL_COLORS[item.key] ?? COLORS.muted },
  }))
  const evalOption: EChartsCoreOption = {
    ...pieBase,
    series: [{
      type: 'pie',
      radius: ['46%', '70%'],
      center: ['50%', '44%'],
      avoidLabelOverlap: true,
      itemStyle: { borderColor: '#0D1916', borderWidth: 2 },
      label: { color: '#E9EEE9', fontSize: 11, formatter: '{b}\n{c}' },
      labelLine: { lineStyle: { color: 'rgba(233,238,233,0.24)' } },
      data: evalData,
    }],
  }

  return { trend: trendOption, role: roleOption, mode: modeOption, eval: evalOption }
}

function ensureChart(key: 'trend' | 'role' | 'mode' | 'eval', el: HTMLElement | null): EChartsType | null {
  if (!el) {
    return null
  }
  if (!charts[key]) {
    charts[key] = init(el, undefined, { renderer: 'canvas' })
  }
  return charts[key] ?? null
}

function renderCharts(): void {
  const options = chartOptions()
  if (!options) {
    return
  }
  ensureChart('trend', trendRef.value)?.setOption(options.trend, true)
  ensureChart('role', roleRef.value)?.setOption(options.role, true)
  ensureChart('mode', modeRef.value)?.setOption(options.mode, true)
  ensureChart('eval', evalRef.value)?.setOption(options.eval, true)
}

function resizeCharts(): void {
  Object.values(charts).forEach((chart) => chart?.resize())
}

async function load(manual = false): Promise<void> {
  if (loading.value && !manual) {
    return
  }
  loading.value = true
  try {
    const result = await getDashboardOverview(days.value)
    overview.value = result
    lastUpdated.value = new Date()
    error.value = ''
    await nextTick()
    renderCharts()
  } catch (cause) {
    error.value = (cause as { message?: string }).message ?? '数据大屏加载失败'
  } finally {
    loading.value = false
  }
}

function changeRange(range: number): void {
  if (days.value === range) {
    return
  }
  days.value = range
  void load(true)
}

function toggleFullscreen(): void {
  try {
    if (document.fullscreenElement) {
      void document.exitFullscreen?.()
    } else if (screenRef.value?.requestFullscreen) {
      void screenRef.value.requestFullscreen()
    }
  } catch {
    // 浏览器不支持或拒绝全屏时保持当前窗口
  }
}

function onFullscreenChange(): void {
  isFullscreen.value = Boolean(document.fullscreenElement)
  resizeCharts()
}

function logout(): void {
  setToken(null)
  void router.push('/login')
}

onMounted(() => {
  clockTimer = window.setInterval(() => {
    now.value = new Date()
  }, 1000)
  pollTimer = window.setInterval(() => {
    if (document.visibilityState === 'visible') {
      void load()
    }
  }, POLL_INTERVAL_MS)
  document.addEventListener('fullscreenchange', onFullscreenChange)
  window.addEventListener('resize', resizeCharts)
  if (typeof ResizeObserver !== 'undefined' && screenRef.value) {
    resizeObserver = new ResizeObserver(() => resizeCharts())
    resizeObserver.observe(screenRef.value)
  }
  void load()
})

onUnmounted(() => {
  window.clearInterval(clockTimer)
  window.clearInterval(pollTimer)
  document.removeEventListener('fullscreenchange', onFullscreenChange)
  window.removeEventListener('resize', resizeCharts)
  resizeObserver?.disconnect()
  Object.values(charts).forEach((chart) => chart?.dispose())
})
</script>

<template>
  <main ref="screenRef" class="dash" :class="{ 'dash--fullscreen': isFullscreen }">
    <header class="dash-head">
      <div class="dash-brand">
        <span class="dash-seal" aria-hidden="true">三</span>
        <div>
          <p class="dash-eyebrow">SYSTEM OVERVIEW · 三尺讲台</p>
          <h1>教学运行数据大屏</h1>
        </div>
      </div>
      <div class="dash-tools">
        <span class="dash-clock">{{ clockText }}</span>
        <span class="dash-updated" aria-live="polite">{{ updatedText }}</span>
        <div class="dash-range" role="group" aria-label="统计时间范围">
          <button
            v-for="option in RANGE_OPTIONS"
            :key="option.value"
            type="button"
            class="dash-btn"
            :class="{ 'is-active': days === option.value }"
            :aria-pressed="days === option.value"
            @click="changeRange(option.value)"
          >
            {{ option.label }}
          </button>
        </div>
        <button type="button" class="dash-btn" :disabled="loading" @click="load(true)">
          {{ loading ? '刷新中…' : '刷新' }}
        </button>
        <button type="button" class="dash-btn dash-btn--accent" @click="toggleFullscreen">
          {{ isFullscreen ? '退出全屏' : '全屏' }}
        </button>
        <router-link to="/system/logs" class="dash-btn dash-btn--link">日志中心</router-link>
        <button type="button" class="dash-btn dash-btn--ghost" @click="logout">退出登录</button>
      </div>
    </header>

    <div v-if="error" class="dash-error" role="alert">
      <span>数据加载失败：{{ error }}</span>
      <button type="button" class="dash-btn" @click="load(true)">重试</button>
    </div>

    <section v-if="!overview && loading" class="dash-loading" aria-live="polite">
      正在加载平台运行数据…
    </section>

    <template v-if="overview">
      <section class="dash-kpis" aria-label="核心指标">
        <article v-for="card in kpiCards" :key="card.key" class="kpi">
          <span class="kpi__label">{{ card.label }}</span>
          <strong class="kpi__value">{{ formatNumber(card.value) }}</strong>
          <span class="kpi__hint">{{ card.hint }}</span>
        </article>
      </section>

      <section class="dash-grid">
        <article class="panel panel--trend">
          <header class="panel__head">
            <div>
              <h2>新增趋势</h2>
              <p>近 {{ overview.days }} 天新增账号 / 课程 / 提交 / 评测</p>
            </div>
          </header>
          <div ref="trendRef" class="chart chart--wide" role="img" aria-label="新增趋势折线图"></div>
        </article>

        <article class="panel">
          <header class="panel__head">
            <div>
              <h2>账号角色分布</h2>
              <p>平台账号主身份构成</p>
            </div>
          </header>
          <div ref="roleRef" class="chart" role="img" aria-label="账号角色分布环形图"></div>
        </article>

        <article class="panel">
          <header class="panel__head">
            <div>
              <h2>任务模式分布</h2>
              <p>未删除任务按模式统计</p>
            </div>
          </header>
          <div ref="modeRef" class="chart" role="img" aria-label="任务模式分布柱状图"></div>
        </article>

        <article class="panel">
          <header class="panel__head">
            <div>
              <h2>评测状态分布</h2>
              <p>AI 评测任务当前状态</p>
            </div>
          </header>
          <div ref="evalRef" class="chart" role="img" aria-label="评测状态分布环形图"></div>
        </article>

        <article class="panel panel--ranking">
          <header class="panel__head">
            <div>
              <h2>各校活跃 Top 5</h2>
              <p>按提交数排序（聚合统计）</p>
            </div>
          </header>
          <ol class="ranking">
            <li v-for="school in topSchools" :key="school.school_id" class="ranking__row">
              <span class="ranking__rank" :class="{ 'is-top': school.rank <= 3 }">{{ school.rank }}</span>
              <div class="ranking__main">
                <div class="ranking__name">{{ school.school_name }}</div>
                <div class="ranking__bar" aria-hidden="true">
                  <span :style="{ width: `${school.barPercent}%` }"></span>
                </div>
              </div>
              <div class="ranking__stats">
                <span><strong>{{ formatNumber(school.submissions) }}</strong> 提交</span>
                <span>{{ formatNumber(school.courses) }} 课程</span>
                <span>{{ formatNumber(school.accounts) }} 账号</span>
              </div>
            </li>
            <li v-if="topSchools.length === 0" class="ranking__empty">暂无学校数据</li>
          </ol>
        </article>
      </section>
    </template>

    <footer class="dash-foot">
      <span>数据每 10 秒自动刷新 · 仅展示平台聚合统计</span>
      <span>三尺讲台 · SYSTEM ADMIN</span>
    </footer>
  </main>
</template>

<style scoped>
.dash {
  --dash-bg: #07100e;
  --dash-panel: #0d1916;
  --dash-panel-soft: #11231f;
  --dash-line: rgba(233, 238, 233, 0.1);
  --dash-text: #e9eee9;
  --dash-muted: #93a49d;
  --dash-amber: #e0a44a;
  --dash-green: #5fb7a1;
  --dash-red: #d95f4a;

  box-sizing: border-box;
  min-height: 100vh;
  padding: 20px 28px 18px;
  color: var(--dash-text);
  background:
    radial-gradient(1100px 520px at 78% -8%, rgba(224, 164, 74, 0.1), transparent 62%),
    radial-gradient(900px 560px at 0% 100%, rgba(95, 183, 161, 0.09), transparent 60%),
    var(--dash-bg);
  font-family: var(--font-sans, "Inter", "Noto Sans SC", "PingFang SC", "Microsoft YaHei", sans-serif);
}

.dash *,
.dash *::before,
.dash *::after {
  box-sizing: border-box;
}

.dash-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--dash-line);
}

.dash-brand {
  display: flex;
  align-items: center;
  gap: 14px;
}

.dash-seal {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  border: 1px solid rgba(224, 164, 74, 0.5);
  border-radius: 6px;
  color: var(--dash-amber);
  background: rgba(224, 164, 74, 0.08);
  font-family: var(--font-serif, "Noto Serif SC", serif);
  font-size: 22px;
  font-weight: 600;
}

.dash-eyebrow {
  margin: 0;
  color: var(--dash-amber);
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.18em;
}

.dash-head h1 {
  margin: 4px 0 0;
  color: var(--dash-text);
  font-family: var(--font-serif, "Noto Serif SC", serif);
  font-size: 24px;
  font-weight: 600;
  letter-spacing: 0.06em;
}

.dash-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.dash-clock {
  color: var(--dash-text);
  font-family: var(--font-mono, "JetBrains Mono", Consolas, monospace);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

.dash-updated {
  color: var(--dash-muted);
  font-size: 12px;
}

.dash-range {
  display: inline-flex;
  padding: 2px;
  border: 1px solid var(--dash-line);
  border-radius: 8px;
  background: rgba(13, 25, 22, 0.7);
}

.dash-range .dash-btn {
  border: 0;
  border-radius: 6px;
}

.dash-btn {
  padding: 6px 12px;
  border: 1px solid var(--dash-line);
  border-radius: 8px;
  color: var(--dash-text);
  background: rgba(13, 25, 22, 0.8);
  font-size: 12px;
  line-height: 1.4;
  cursor: pointer;
  transition: border-color 0.15s ease, background 0.15s ease, color 0.15s ease;
}

.dash-btn:hover:not(:disabled) {
  border-color: rgba(224, 164, 74, 0.55);
  color: var(--dash-amber);
}

.dash-btn:disabled {
  opacity: 0.6;
  cursor: default;
}

.dash-btn:focus-visible {
  outline: 2px solid var(--dash-amber);
  outline-offset: 2px;
}

.dash-btn.is-active {
  color: #08110e;
  background: var(--dash-amber);
  border-color: var(--dash-amber);
  font-weight: 600;
}

.dash-btn--accent {
  border-color: rgba(224, 164, 74, 0.55);
  color: var(--dash-amber);
}

.dash-btn--link {
  text-decoration: none;
}

.dash-btn--ghost {
  color: var(--dash-muted);
  background: transparent;
}

.dash-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 14px;
  padding: 10px 14px;
  border: 1px solid rgba(217, 95, 74, 0.45);
  border-radius: 10px;
  color: #ffb4a5;
  background: rgba(217, 95, 74, 0.12);
  font-size: 13px;
}

.dash-loading {
  display: grid;
  place-items: center;
  min-height: 50vh;
  color: var(--dash-muted);
  font-size: 14px;
  letter-spacing: 0.08em;
}

.dash-kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(168px, 1fr));
  gap: 12px;
  margin-top: 16px;
}

.kpi {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px 16px;
  border: 1px solid var(--dash-line);
  border-radius: 12px;
  background: linear-gradient(160deg, rgba(17, 35, 31, 0.92), rgba(13, 25, 22, 0.88));
  box-shadow: inset 0 1px 0 rgba(233, 238, 233, 0.04);
}

.kpi__label {
  color: var(--dash-muted);
  font-size: 12px;
  letter-spacing: 0.08em;
}

.kpi__value {
  color: var(--dash-amber);
  font-family: var(--font-serif, "Noto Serif SC", serif);
  font-size: 28px;
  font-weight: 600;
  line-height: 1.15;
  font-variant-numeric: tabular-nums;
}

.kpi__hint {
  color: var(--dash-muted);
  font-size: 11.5px;
  line-height: 1.5;
}

.dash-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 12px;
}

.panel {
  display: flex;
  flex-direction: column;
  min-height: 286px;
  padding: 16px 18px;
  border: 1px solid var(--dash-line);
  border-radius: 14px;
  background: linear-gradient(165deg, rgba(17, 35, 31, 0.78), rgba(10, 20, 17, 0.9));
}

.panel--trend {
  grid-column: span 2;
}

.panel--ranking {
  grid-column: span 1;
}

.panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.panel__head h2 {
  margin: 0;
  color: var(--dash-text);
  font-family: var(--font-serif, "Noto Serif SC", serif);
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.panel__head p {
  margin: 4px 0 0;
  color: var(--dash-muted);
  font-size: 11.5px;
}

.chart {
  flex: 1;
  width: 100%;
  min-height: 216px;
}

.chart--wide {
  min-height: 232px;
}

.ranking {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}

.ranking__row {
  display: grid;
  grid-template-columns: 24px minmax(0, 1fr) auto;
  gap: 10px;
  align-items: center;
  padding-bottom: 10px;
  border-bottom: 1px dashed rgba(233, 238, 233, 0.08);
}

.ranking__row:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.ranking__rank {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border: 1px solid var(--dash-line);
  border-radius: 50%;
  color: var(--dash-muted);
  font-family: var(--font-mono, monospace);
  font-size: 11px;
}

.ranking__rank.is-top {
  border-color: rgba(224, 164, 74, 0.65);
  color: var(--dash-amber);
  background: rgba(224, 164, 74, 0.1);
}

.ranking__name {
  overflow: hidden;
  color: var(--dash-text);
  font-size: 13px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ranking__bar {
  height: 5px;
  margin-top: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: rgba(233, 238, 233, 0.08);
}

.ranking__bar span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--dash-amber), var(--dash-green));
}

.ranking__stats {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  color: var(--dash-muted);
  font-size: 11px;
  white-space: nowrap;
}

.ranking__stats strong {
  color: var(--dash-text);
  font-family: var(--font-mono, monospace);
  font-size: 12px;
}

.ranking__empty {
  color: var(--dash-muted);
  font-size: 12px;
}

.dash-foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 8px;
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--dash-line);
  color: var(--dash-muted);
  font-size: 11px;
  letter-spacing: 0.06em;
}

.dash--fullscreen {
  padding: 24px 32px;
}

@media (max-width: 1180px) {
  .dash-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .panel--trend {
    grid-column: span 2;
  }
}

@media (max-width: 760px) {
  .dash-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .panel--trend,
  .panel--ranking {
    grid-column: span 1;
  }
}
</style>
