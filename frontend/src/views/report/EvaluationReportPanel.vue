<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import { ApiError } from '../../types/api'
import { getEvaluation, getIssues, getReport } from './api'
import type { EvaluationStatus, EvaluationView, IssueView, ReportView } from './types'
import {
  DIMENSION_LABELS,
  MODE_LABELS,
  REASON_LABELS,
  STATUS_LABELS,
  dimensionLabel,
  formatDateTime,
  formatTimestamp,
  reasonLabel,
  subItemLabel,
} from './labels'

/**
 * Evaluation report body (06 §9.2, §10), rendered with the V1.5 prototype
 * `report.html` layout: score card + radar on the left, dimension cards,
 * suggestions, issue timeline and evaluation metadata on the right.
 */

const props = defineProps<{ evaluationId: string }>()
const emit = defineEmits<{ (event: 'resolved', evaluation: EvaluationView): void }>()

const POLL_PENDING_MS = 5_000
const POLL_RUNNING_MS = 3_000
const NOT_READY = 'EVALUATION_NOT_READY'
const LOW_CONFIDENCE = 0.7

const router = useRouter()
const loading = ref(true)
const status = ref<EvaluationStatus>('pending')
const evaluation = ref<EvaluationView | null>(null)
const report = ref<ReportView | null>(null)
const issues = ref<IssueView[]>([])
const errorMessage = ref('')
const errorCode = ref('')
const forbidden = ref(false)
const notFound = ref(false)
const disposed = ref(false)

let pollTimer: ReturnType<typeof setTimeout> | null = null

const isWaiting = computed(() => status.value === 'pending' || status.value === 'running')
const isFailed = computed(() => status.value === 'failed')
const hasReport = computed(() => report.value !== null)

const totalDisplay = computed(() => {
  const total = report.value?.total_score
  return total === null || total === undefined ? '—' : total.toFixed(1)
})

const statusLabel = computed(() => STATUS_LABELS[status.value] ?? status.value)
const modeLabel = computed(() =>
  evaluation.value ? (MODE_LABELS[evaluation.value.mode] ?? evaluation.value.mode) : '',
)

const missingLabels = computed(() =>
  (report.value?.missing_dimensions ?? []).map((dimension) => dimensionLabel(dimension)),
)

const partialReasonLabels = computed(() =>
  (report.value?.partial_reasons ?? []).map((reason) => REASON_LABELS[reason] ?? reason),
)

const warningLabels = computed(() =>
  (report.value?.warnings ?? []).map((warning) => REASON_LABELS[warning] ?? warning),
)

const issueTimeline = computed(() =>
  issues.value
    .filter((issue) => !issue.is_suggestion)
    .slice()
    .sort(
      (left, right) =>
        (left.start_ms ?? Number.MAX_SAFE_INTEGER) -
        (right.start_ms ?? Number.MAX_SAFE_INTEGER),
    ),
)

const overallConfidence = computed(() => {
  const dimensions = report.value?.dimensions ?? []
  if (dimensions.length === 0) {
    return null
  }
  const minimum = Math.min(...dimensions.map((dimension) => dimension.confidence))
  return minimum >= LOW_CONFIDENCE ? '高' : '中'
})

const scoreBadge = computed(() => {
  if (status.value === 'completed') {
    return 'badge badge--success'
  }
  if (status.value === 'partial') {
    return 'badge badge--warning'
  }
  return 'badge badge--danger'
})

function isLowConfidence(confidence: number): boolean {
  return confidence < LOW_CONFIDENCE
}

function clearTimer(): void {
  if (pollTimer !== null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

function schedulePoll(): void {
  clearTimer()
  if (disposed.value) {
    return
  }
  pollTimer = setTimeout(
    () => {
      void load(false)
    },
    status.value === 'pending' ? POLL_PENDING_MS : POLL_RUNNING_MS,
  )
}

function resetError(): void {
  errorMessage.value = ''
  errorCode.value = ''
  forbidden.value = false
  notFound.value = false
}

function handleError(error: unknown): void {
  if (error instanceof ApiError) {
    errorCode.value = error.code
    errorMessage.value = error.message
    forbidden.value = error.status === 403
    notFound.value = error.status === 404
    return
  }
  errorMessage.value = '评测报告加载失败，请稍后重试。'
}

async function load(initial: boolean): Promise<void> {
  if (initial) {
    loading.value = true
    report.value = null
    issues.value = []
    resetError()
  }
  try {
    const current = await getEvaluation(props.evaluationId)
    evaluation.value = current
    status.value = current.status
    emit('resolved', current)

    if (current.status === 'pending' || current.status === 'running') {
      report.value = null
      issues.value = []
      loading.value = false
      schedulePoll()
      return
    }
    if (current.status === 'failed') {
      report.value = null
      issues.value = []
      loading.value = false
      return
    }

    const data = await getReport(props.evaluationId)
    report.value = data
    status.value = data.status
    loading.value = false
    resetError()
    try {
      issues.value = (await getIssues(props.evaluationId)) ?? []
    } catch {
      // The timeline is supplementary: keep the report usable if /issues fails.
      issues.value = []
    }
  } catch (error) {
    if (error instanceof ApiError && (error.code === NOT_READY || error.status === 409)) {
      loading.value = false
      schedulePoll()
      return
    }
    loading.value = false
    report.value = null
    handleError(error)
  }
}

function retry(): void {
  void load(true)
}

function jumpToReplay(issue: IssueView): void {
  const sessionId = report.value?.session_id
  if (!sessionId) {
    return
  }
  const target = issue.start_ms ?? 0
  void router.push({
    path: `/student/sessions/${encodeURIComponent(sessionId)}/review`,
    query: { t: String(target) },
  })
}

/* ------------------------------------------------------------------ radar */

const radarCenter = 120
const radarRadius = 80

const radarPoints = computed(() => {
  const radar = report.value?.radar
  if (!radar || radar.axes.length < 3) {
    return []
  }
  const count = radar.axes.length
  return radar.values.map((value, index) => {
    const angle = -Math.PI / 2 + (index * Math.PI * 2) / count
    const ratio = value == null ? 0 : Math.max(0, Math.min(100, value)) / 100
    return {
      x: radarCenter + Math.cos(angle) * radarRadius * ratio,
      y: radarCenter + Math.sin(angle) * radarRadius * ratio,
      labelX: radarCenter + Math.cos(angle) * 105,
      labelY: radarCenter + Math.sin(angle) * 105,
      axis: dimensionLabel(radar.axes[index]),
      value,
    }
  })
})

const radarDataPolygon = computed(() =>
  radarPoints.value.map((point) => `${point.x.toFixed(1)},${point.y.toFixed(1)}`).join(' '),
)

const radarRings = computed(() => {
  const count = report.value?.radar.axes.length ?? 0
  return [0.33, 0.66, 1].map((ratio) =>
    Array.from({ length: count }, (_, index) => {
      const angle = -Math.PI / 2 + (index * Math.PI * 2) / count
      return `${(radarCenter + Math.cos(angle) * radarRadius * ratio).toFixed(1)},${(radarCenter + Math.sin(angle) * radarRadius * ratio).toFixed(1)}`
    }).join(' '),
  )
})

const radarAxes = computed(() => {
  const count = report.value?.radar.axes.length ?? 0
  return Array.from({ length: count }, (_, index) => {
    const angle = -Math.PI / 2 + (index * Math.PI * 2) / count
    return {
      x: radarCenter + Math.cos(angle) * radarRadius,
      y: radarCenter + Math.sin(angle) * radarRadius,
    }
  })
})

/* ------------------------------------------------------------------ suggestions & timeline */

function severityClass(issue: IssueView): string {
  if (issue.severity === 'high') {
    return 'suggestion suggestion--high'
  }
  if (issue.severity === 'medium') {
    return 'suggestion suggestion--medium'
  }
  return 'suggestion suggestion--low'
}

function severityBadge(issue: IssueView): string {
  if (issue.severity === 'high') {
    return 'badge badge--danger'
  }
  if (issue.severity === 'medium') {
    return 'badge badge--warning'
  }
  return 'badge badge--info'
}

function severityLabel(issue: IssueView): string {
  return issue.severity === 'high' ? '高' : issue.severity === 'medium' ? '中' : '低'
}

const timelineMax = computed(() => {
  const ends = issueTimeline.value
    .map((issue) => issue.end_ms ?? issue.start_ms ?? 0)
    .filter((value) => value > 0)
  const max = ends.length > 0 ? Math.max(...ends) : 0
  return max > 0 ? max : 1
})

function timelinePercent(issue: IssueView): string {
  const value = issue.start_ms ?? 0
  return `${Math.max(0, Math.min(100, (value / timelineMax.value) * 100)).toFixed(1)}%`
}

function timelineIssueLabel(issue: IssueView): string {
  return DIMENSION_LABELS[issue.dimension] ?? issue.dimension
}

onMounted(() => {
  void load(true)
})

onBeforeUnmount(() => {
  disposed.value = true
  clearTimer()
})

watch(
  () => props.evaluationId,
  () => {
    clearTimer()
    report.value = null
    void load(true)
  },
)
</script>

<template>
  <section class="report-panel">
    <p v-if="loading" class="report-state">评测报告加载中…</p>

    <div v-else-if="errorMessage" class="alert alert--danger report-state" role="alert">
      <AppIcon name="alert-triangle" />
      <div>
        <div class="alert__title">
          {{ forbidden ? '无权查看该评测报告' : notFound ? '评测报告不存在' : errorMessage }}
        </div>
        <p v-if="errorCode" class="report-code">错误码：{{ errorCode }}</p>
        <button v-if="!forbidden && !notFound" type="button" class="btn btn--secondary btn--sm report-retry" @click="retry">
          重试
        </button>
      </div>
    </div>

    <section v-else-if="isWaiting" class="card report-state">
      <div class="card-body">
        <span class="badge badge--warning">{{ statusLabel }}</span>
        <p class="report-state__title">
          {{ status === 'pending' ? '评测任务已排队，正在等待 worker 处理' : 'AI 正在逐维度评测课堂' }}
        </p>
        <p class="report-state__hint">
          通常需要 1—3 分钟；页面每 3 秒自动刷新，完成后会展示总分、雷达图和改进建议。
        </p>
        <p v-if="modeLabel" class="report-state__meta">{{ modeLabel }} · 尝试 {{ evaluation?.attempt_count ?? 0 }} 次</p>
      </div>
    </section>

    <section v-else-if="isFailed" class="card report-state">
      <div class="card-body">
        <span class="badge badge--danger">评测失败</span>
        <p class="report-state__title">本次评测未能生成结果。</p>
        <p v-if="evaluation?.error_code" class="report-state__meta">
          错误码：{{ evaluation.error_code }}<span v-if="evaluation.error_message"> · {{ evaluation.error_message }}</span>
        </p>
        <ul v-if="evaluation?.partial_reasons?.length" class="report-reasons">
          <li v-for="reason in evaluation.partial_reasons" :key="reason">{{ reasonLabel(reason) }}</li>
        </ul>
        <p class="report-state__hint">系统已记录失败原因；需要重跑时请联系教师或管理员。</p>
      </div>
    </section>

    <template v-else-if="hasReport && report">
      <div class="report-layout">
        <aside class="score-card">
          <div class="score-card__head">
            <div>
              <p class="eyebrow">AI TOTAL SCORE</p>
              <span :class="scoreBadge" style="margin-top: 7px">{{ statusLabel }}</span>
            </div>
            <span class="score-card__seal">已<br>评</span>
          </div>
          <div class="score-card__score report-hero__score" :class="{ 'score-card__score--missing': report.total_score === null }">
            {{ totalDisplay }} <small>/ 100</small>
          </div>
          <p class="score-card__delta">
            <AppIcon name="trending-up" />按快照权重加权 · {{ modeLabel }}
          </p>

          <div class="score-card__radar">
            <svg v-if="radarPoints.length >= 3" viewBox="0 0 240 240" role="img" aria-label="五维能力雷达图">
              <polygon
                v-for="(ring, index) in radarRings"
                :key="`ring-${index}`"
                :points="ring"
                fill="none"
                stroke="var(--line)"
                stroke-width="1"
              />
              <line
                v-for="(axis, index) in radarAxes"
                :key="`axis-${index}`"
                x1="120"
                y1="120"
                :x2="axis.x"
                :y2="axis.y"
                stroke="var(--line)"
                stroke-width="1"
              />
              <polygon
                :points="radarDataPolygon"
                fill="rgba(42,103,88,.16)"
                stroke="var(--brand)"
                stroke-width="1.8"
              />
              <g v-for="(point, index) in radarPoints" :key="`point-${index}`">
                <circle :cx="point.x" :cy="point.y" r="3.2" fill="var(--brand)" />
                <text
                  :x="point.labelX"
                  :y="point.labelY"
                  text-anchor="middle"
                  dominant-baseline="middle"
                  font-size="10"
                  fill="var(--ink-500)"
                >
                  {{ point.axis }}
                </text>
              </g>
            </svg>
            <EmptyState v-else description="暂无可绘制的维度得分" icon="target" />
            <p v-if="radarPoints.some((point) => point.value == null)" class="field-hint radar-missing">
              未提供：{{ radarPoints.filter((point) => point.value == null).map((point) => point.axis).join('、') }}
            </p>
          </div>

          <dl class="score-card__meta">
            <div class="score-meta-row"><dt>模式</dt><dd>{{ modeLabel }}</dd></div>
            <div class="score-meta-row"><dt>尝试次数</dt><dd class="mono">{{ report.meta.attempt_count }}</dd></div>
            <div class="score-meta-row"><dt>报告置信度</dt><dd>{{ overallConfidence ?? '—' }}</dd></div>
            <div class="score-meta-row"><dt>完成时间</dt><dd>{{ formatDateTime(report.meta.completed_at) }}</dd></div>
          </dl>
          <div class="score-card__foot">
            <button
              v-if="report.session_id"
              type="button"
              class="btn btn--secondary btn--block"
              @click="router.push(`/student/sessions/${report.session_id}/review`)"
            >
              <AppIcon name="play" />查看课堂回放
            </button>
            <p class="field-hint score-foot-hint">建议优先回看课堂互动片段</p>
          </div>
        </aside>

        <div class="report-main">
          <div v-if="status === 'partial'" class="alert alert--warning report-alert">
            <AppIcon name="alert-triangle" />
            <div>
              <div class="alert__title">本次报告为部分完成</div>
              <p v-if="missingLabels.length">缺失维度：{{ missingLabels.join('、') }}</p>
              <p>存在缺失或失败的必需维度，按规则不计算总分。</p>
              <ul v-if="partialReasonLabels.length" class="report-reasons">
                <li v-for="reason in partialReasonLabels" :key="reason">{{ reason }}</li>
              </ul>
            </div>
          </div>

          <section class="dimension-grid" aria-label="维度得分">
            <article
              v-for="dimension in report.dimensions"
              :key="dimension.dimension"
              class="dimension-card"
            >
              <div class="dimension-card__head">
                <h3>{{ DIMENSION_LABELS[dimension.dimension] ?? dimension.dimension }}</h3>
                <div>
                  <span class="dimension-card__score">{{ dimension.score.toFixed(1) }}</span>
                  <span class="dimension-card__weight"> · 权重 {{ report.weights[dimension.dimension] ?? '—' }}%</span>
                </div>
              </div>
              <div class="dimension-card__subs">
                <div
                  v-for="(score, key) in dimension.sub_scores"
                  :key="key"
                  class="dimension-card__sub"
                  :class="{ 'dimension-card__sub--warn': isLowConfidence(dimension.sub_confidences?.[key] ?? dimension.confidence) }"
                >
                  <dt>{{ subItemLabel(String(key)) }}</dt>
                  <dd><span>{{ score.toFixed(1) }}</span></dd>
                </div>
              </div>
              <p class="dimension-card__note">
                <AppIcon :name="isLowConfidence(dimension.confidence) ? 'info' : 'check-circle'" />
                置信度 {{ (dimension.confidence * 100).toFixed(0) }}%<template v-if="isLowConfidence(dimension.confidence)"> · 低置信度</template>
              </p>
            </article>
            <article
              v-for="dimension in report.missing_dimensions"
              :key="`missing-${dimension}`"
              class="dimension-card dimension-card--missing"
            >
              <div class="dimension-card__head">
                <h3>{{ DIMENSION_LABELS[dimension] ?? dimension }}</h3>
                <span class="badge badge--outline">未完成</span>
              </div>
              <p class="dimension-card__note">该维度缺少可用输入或评测失败，未生成分数。</p>
            </article>
            <EmptyState
              v-if="report.dimensions.length === 0 && report.missing_dimensions.length === 0"
              description="该报告没有可展示的维度得分"
              icon="target"
            />
          </section>

          <section class="suggestions">
            <div class="suggestions__head">
              <div>
                <h2>改进建议</h2>
                <p>按优先级排序 · 点击时间可定位回放</p>
              </div>
              <span class="badge">{{ report.suggestions.length }} 条</span>
            </div>
            <EmptyState v-if="report.suggestions.length === 0" description="暂无改进建议" icon="sparkles" />
            <div v-else class="suggestion-list">
              <article
                v-for="(issue, index) in report.suggestions"
                :key="issue.issue_id"
                :class="severityClass(issue)"
              >
                <div class="suggestion__top">
                  <span class="suggestion__rank">{{ String(index + 1).padStart(2, '0') }}</span>
                  <span :class="severityBadge(issue)">{{ severityLabel(issue) }}</span>
                  <span class="chip chip--muted">{{ timelineIssueLabel(issue) }}</span>
                  <span class="suggestion__time">
                    {{ formatTimestamp(issue.start_ms) }}<template v-if="issue.end_ms !== null"> — {{ formatTimestamp(issue.end_ms) }}</template>
                  </span>
                </div>
                <p class="suggestion__evidence">{{ issue.evidence }}</p>
                <p class="suggestion__action"><AppIcon name="target" />{{ issue.suggestion }}</p>
                <div class="suggestion__foot">
                  <span class="field-hint">证据来自课堂转写与互动事件</span>
                  <button
                    v-if="report.session_id"
                    type="button"
                    class="btn btn--ghost btn--xs"
                    @click="jumpToReplay(issue)"
                  >
                    回看该片段 <AppIcon name="arrow-right" />
                  </button>
                </div>
              </article>
            </div>
          </section>

          <section v-if="issueTimeline.length" class="timeline-card">
            <div class="timeline-card__head">
              <h2>问题时间线</h2>
              <span>共 {{ issueTimeline.length }} 条 · {{ issueTimeline.length }} 个问题</span>
            </div>
            <div class="timeline-track" aria-hidden="true">
              <span class="timeline-axis" style="left: 0%">00:00</span>
              <span class="timeline-axis" style="left: 25%">{{ formatTimestamp(timelineMax * 0.25) }}</span>
              <span class="timeline-axis" style="left: 50%">{{ formatTimestamp(timelineMax * 0.5) }}</span>
              <span class="timeline-axis" style="left: 75%">{{ formatTimestamp(timelineMax * 0.75) }}</span>
              <span class="timeline-axis" style="left: 100%">{{ formatTimestamp(timelineMax) }}</span>
              <span
                v-for="issue in issueTimeline"
                :key="issue.issue_id"
                class="timeline-issue"
                :class="{
                  'timeline-issue--medium': issue.severity === 'medium',
                  'timeline-issue--low': issue.severity === 'low',
                }"
                :style="{ left: timelinePercent(issue) }"
              >
                <span class="timeline-issue__dot"></span>
                <span>{{ formatTimestamp(issue.start_ms) }}</span>
                <strong>{{ timelineIssueLabel(issue) }}</strong>
              </span>
            </div>
            <p class="timeline-note">点击建议中的「回看该片段」可在回放页按时间定位；时间格式为 mm:ss。</p>
          </section>

          <section v-if="warningLabels.length" class="alert alert--info report-alert">
            <AppIcon name="info" />
            <div>
              <div class="alert__title">评测提示</div>
              <ul class="report-reasons">
                <li v-for="warning in warningLabels" :key="warning">{{ warning }}</li>
              </ul>
            </div>
          </section>

          <section class="meta-card">
            <div class="meta-card__head">
              <h2>评测信息</h2>
              <span class="badge badge--plain">仅本人可见</span>
            </div>
            <dl class="meta-grid">
              <div><dt>模型版本</dt><dd>{{ report.meta.model_version ?? '—' }}</dd></div>
              <div><dt>Prompt 版本</dt><dd>{{ report.meta.prompt_version ?? '—' }}</dd></div>
              <div><dt>评分规则</dt><dd>{{ report.meta.rubric_version ?? '—' }}</dd></div>
              <div><dt>配置版本</dt><dd>{{ report.meta.config_version ?? '—' }}</dd></div>
              <div><dt>开始时间</dt><dd>{{ formatDateTime(report.meta.started_at) }}</dd></div>
              <div><dt>完成时间</dt><dd>{{ formatDateTime(report.meta.completed_at) }}</dd></div>
              <div><dt>尝试次数</dt><dd>{{ report.meta.attempt_count }}</dd></div>
              <div><dt>报告来源</dt><dd>M4 / evaluation</dd></div>
            </dl>
          </section>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped src="../../styles/pages/report.css"></style>

<style scoped>
.report-panel {
  display: block;
}

.report-state {
  margin: 0;
}

.report-state__title {
  margin: 12px 0 4px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
}

.report-state__hint,
.report-state__meta {
  margin: 4px 0 0;
  color: var(--text-3);
  font-size: 12px;
}

.report-code {
  margin: 8px 0;
  color: var(--text-3);
  font-size: 11px;
}

.report-retry {
  margin-top: 10px;
}

.report-reasons {
  margin: 6px 0 0;
  padding-left: 18px;
  color: var(--text-2);
  font-size: 11px;
  line-height: 1.6;
}

.report-alert {
  margin-bottom: 14px;
}

.score-card__score--missing {
  font-size: 34px;
  color: var(--text-3);
}

.score-foot-hint {
  margin-top: 8px;
  text-align: center;
}

.dimension-card--missing {
  opacity: 0.75;
}
</style>
