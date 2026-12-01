<script setup lang="ts">
import { computed, onUnmounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppDrawer from '../../components/common/AppDrawer.vue'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import ReplayPage from '../replay/ReplayPage.vue'
import {
  batchSaveTeacherScores,
  clearTeacherScores,
  downloadTaskCsv,
  getGradingConfig,
  listGradingSubmissions,
  saveTeacherScore,
  updateGradingConfig,
} from './api'
import type {
  BatchScoreItem,
  GradingConfigView,
  GradingResponse,
  GradingRow,
  SaveTeacherScoreBody,
  ScoringMode,
} from './api'
import {
  classOptions,
  dimensionLabel,
  effectiveStatus,
  formatScore,
  formatTime,
  modeLabel,
  round1,
  statusLabel,
  STUDENT_STATUS_LABELS,
} from './ui'
import { getTeacherTask } from '../../api/tasks'
import { ApiError } from '../../types/api'

/**
 * Task grading page (07 §13.2—§13.5).
 *
 * Roster + summary + grade drawer + configuration drawer + batch scoring.
 * The page polls every 4 s while any submission is pending AI; the final score
 * appears automatically after M4 reaches a terminal state.
 */

const route = useRoute()
const taskId = computed(() => String(route.params.taskId ?? ''))

const config = ref<GradingConfigView | null>(null)
const data = ref<GradingResponse | null>(null)
const taskTitle = ref('')
const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')

const replayVisible = ref(false)
const replaySessionId = ref('')
const replayStudent = ref('')

function openReplay(row: GradingRow): void {
  if (!row.session_id) {
    return
  }
  replaySessionId.value = row.session_id
  replayStudent.value = row.student_name
  replayVisible.value = true
}

const classId = ref('')
const statusFilter = ref('')
const keyword = ref('')
const page = ref(1)
const size = ref(20)
const classChoices = ref<Array<{ value: string; label: string }>>([])

const statusChoices = [
  { value: 'completed', label: '已完成' },
  { value: 'pending_ai', label: '待 AI' },
  { value: 'pending_teacher', label: '待教师' },
  { value: 'ai_partial', label: 'AI 不完整' },
  { value: 'ai_failed', label: 'AI 失败' },
  { value: 'not_submitted', label: '未提交' },
  { value: 'in_progress', label: '进行中' },
]

const rows = computed(() => data.value?.items ?? [])
const summary = computed(() => data.value?.summary)
const aiPending = computed(() =>
  rows.value.some((row) => effectiveStatus(row) === 'pending_ai'),
)

let pollingTimer: ReturnType<typeof setInterval> | null = null

async function load(showLoading = true): Promise<void> {
  if (showLoading) {
    loading.value = true
  }
  errorMessage.value = ''
  errorCode.value = ''
  try {
    const [nextConfig, nextPage] = await Promise.all([
      getGradingConfig(taskId.value),
      listGradingSubmissions(taskId.value, {
        class_id: classId.value || undefined,
        status: statusFilter.value || undefined,
        keyword: keyword.value || undefined,
        page: page.value,
        size: size.value,
      }),
    ])
    config.value = nextConfig
    data.value = nextPage
    mergeClassChoices(nextPage.items)
    if (!taskTitle.value) {
      getTeacherTask(taskId.value)
        .then((task) => { taskTitle.value = task.topic })
        .catch(() => undefined)
    }
    syncPolling()
  } catch (error) {
    stopPolling()
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '评分名单加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

function mergeClassChoices(items: GradingRow[]): void {
  const known = new Map(classChoices.value.map((item) => [item.value, item.label]))
  for (const option of classOptions(items)) {
    known.set(option.value, option.label)
  }
  classChoices.value = [...known.entries()].map(([value, label]) => ({ value, label }))
}

function syncPolling(): void {
  if (aiPending.value && pollingTimer === null) {
    pollingTimer = setInterval(() => {
      if (document.visibilityState === 'visible') {
        void load(false)
      }
    }, 4000)
  } else if (!aiPending.value) {
    stopPolling()
  }
}

function stopPolling(): void {
  if (pollingTimer !== null) {
    clearInterval(pollingTimer)
    pollingTimer = null
  }
}

onUnmounted(stopPolling)

function applyFilters(): void {
  page.value = 1
  void load()
}

function resetFilters(): void {
  classId.value = ''
  statusFilter.value = ''
  keyword.value = ''
  page.value = 1
  void load()
}

function changePage(next: number): void {
  page.value = next
  void load()
}

/* ------------------------------------------------------------------ */
/* Grade drawer                                                        */
/* ------------------------------------------------------------------ */

const gradeDrawer = ref(false)
const selected = ref<GradingRow | null>(null)
const dimensionInputs = reactive<Record<string, number | undefined>>({})
const teacherTotalInput = ref<number | undefined>(undefined)
const commentInput = ref('')
const saving = ref(false)
const gradeError = ref('')

function rowStatus(row: unknown): string {
  return effectiveStatus(row as GradingRow)
}

function numberFromEvent(event: Event): number | undefined {
  const raw = (event.target as HTMLInputElement).value
  return raw === '' ? undefined : Number(raw)
}

function statusBadge(status: string): string {
  if (status === 'completed') {
    return 'badge badge--success'
  }
  if (status === 'pending_ai' || status === 'ai_partial' || status === 'ai_failed') {
    return 'badge badge--warning'
  }
  if (status === 'pending_teacher') {
    return 'badge badge--accent'
  }
  if (status === 'in_progress') {
    return 'badge badge--info'
  }
  return 'badge'
}

function openGrade(requestRow: unknown): void {
  const row = requestRow as GradingRow
  if (!row.submission_id) {
    return
  }
  selected.value = row
  gradeError.value = ''
  commentInput.value = row.teacher_score?.comment ?? ''
  teacherTotalInput.value = row.teacher_score?.teacher_total
  for (const key of Object.keys(dimensionInputs)) {
    delete dimensionInputs[key]
  }
  if (config.value) {
    for (const dimension of config.value.dimensions) {
      dimensionInputs[dimension] =
        row.teacher_score?.dimension_scores?.[dimension] ?? undefined
    }
  }
  gradeDrawer.value = true
}

const teacherTotalPreview = computed<number | null>(() => {
  if (!config.value) {
    return null
  }
  if (config.value.scoring_mode === 'total') {
    return teacherTotalInput.value ?? null
  }
  let total = 0
  let complete = true
  for (const dimension of config.value.dimensions) {
    const value = dimensionInputs[dimension]
    const weight = config.value.rubric_weights[dimension] ?? 0
    if (value === null || value === undefined) {
      if (weight > 0) {
        complete = false
      }
      continue
    }
    total += value * (weight / 100)
  }
  return complete ? round1(total) : null
})

const finalPreview = computed<string>(() => {
  if (!config.value || !selected.value) {
    return '—'
  }
  const ai = selected.value.ai
  const teacherTotal = teacherTotalPreview.value
  if (config.value.ai_weight > 0) {
    if (!ai) {
      return '待 AI'
    }
    if (ai.status === 'partial') {
      return 'AI 不完整'
    }
    if (ai.status === 'failed') {
      return 'AI 失败'
    }
    if (ai.status !== 'completed' || ai.total_score === null) {
      return '待 AI'
    }
  }
  if (config.value.teacher_weight > 0 && teacherTotal === null) {
    return '待教师'
  }
  if (config.value.ai_weight === 0) {
    return formatScore(teacherTotal)
  }
  if (config.value.teacher_weight === 0) {
    return formatScore(ai?.total_score)
  }
  return formatScore(
    round1(
      ((ai?.total_score ?? 0) * config.value.ai_weight +
        (teacherTotal ?? 0) * config.value.teacher_weight) /
        100,
    ),
  )
})

async function saveGrade(): Promise<void> {
  if (!config.value || !selected.value?.submission_id) {
    return
  }
  saving.value = true
  gradeError.value = ''
  try {
    let body: SaveTeacherScoreBody
    if (config.value.scoring_mode === 'dimension') {
      const dimensions: Record<string, number> = {}
      for (const [dimension, value] of Object.entries(dimensionInputs)) {
        if (typeof value === 'number') {
          dimensions[dimension] = value
        }
      }
      body = {
        scoring_mode: config.value.scoring_mode,
        dimension_scores: dimensions,
        comment: commentInput.value,
        version: selected.value.teacher_score?.version ?? 0,
      }
    } else {
      body = {
        scoring_mode: config.value.scoring_mode,
        teacher_total: teacherTotalInput.value,
        comment: commentInput.value,
        version: selected.value.teacher_score?.version ?? 0,
      }
    }
    const result = await saveTeacherScore(selected.value.submission_id, body)
    ElMessage.success(
      result.final?.status === 'completed' ? '评分已保存，最终分已计算' : '评分已保存',
    )
    gradeDrawer.value = false
    await load(false)
  } catch (error) {
    if (error instanceof ApiError) {
      gradeError.value =
        error.code === 'TEACHER_SCORE_CONFLICT'
          ? '已被其他教师修改，请刷新后重试。'
          : error.message
    } else {
      gradeError.value = '保存失败，请重试。'
    }
  } finally {
    saving.value = false
  }
}

/* ------------------------------------------------------------------ */
/* Config drawer                                                       */
/* ------------------------------------------------------------------ */

const configDrawer = ref(false)
const configAiWeight = ref(70)
const configTeacherWeight = ref(30)
const configMode = ref<ScoringMode>('dimension')
const configSaving = ref(false)
const configError = ref('')
const clearing = ref(false)

const configTotal = computed(() => configAiWeight.value + configTeacherWeight.value)
const configValid = computed(
  () =>
    configTotal.value === 100 &&
    configAiWeight.value >= 0 &&
    configAiWeight.value <= 100 &&
    configTeacherWeight.value >= 0 &&
    configTeacherWeight.value <= 100 &&
    configSaving.value === false,
)

function openConfig(): void {
  if (!config.value) {
    return
  }
  configAiWeight.value = config.value.ai_weight
  configTeacherWeight.value = config.value.teacher_weight
  configMode.value = config.value.scoring_mode
  configError.value = ''
  configDrawer.value = true
}

function syncWeights(source: 'ai' | 'teacher'): void {
  if (source === 'ai') {
    configTeacherWeight.value = Math.max(0, 100 - configAiWeight.value)
  } else {
    configAiWeight.value = Math.max(0, 100 - configTeacherWeight.value)
  }
}

async function saveConfig(): Promise<void> {
  if (!config.value || !configValid.value) {
    return
  }
  configSaving.value = true
  configError.value = ''
  try {
    config.value = await updateGradingConfig(taskId.value, {
      ai_weight: configAiWeight.value,
      teacher_weight: configTeacherWeight.value,
      scoring_mode: configMode.value,
      config_version: config.value.config_version,
    })
    ElMessage.success('评分配置已保存，最终分已重算')
    configDrawer.value = false
    await load(false)
  } catch (error) {
    configError.value =
      error instanceof ApiError ? error.message : '保存失败，请重试。'
  } finally {
    configSaving.value = false
  }
}

async function clearScores(): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '将删除该任务全部教师评分并解除权重 / 模式锁定，最终分重算为待评分。此操作不可撤销。',
      '清空全部评分',
      { type: 'warning', confirmButtonText: '确认清空', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  clearing.value = true
  configError.value = ''
  try {
    const result = await clearTeacherScores(taskId.value)
    ElMessage.success(
      `已清空 ${result.deleted_count} 条评分，重算 ${result.recomputed} 条最终分`,
    )
    configDrawer.value = false
    await load(false)
  } catch (error) {
    configError.value =
      error instanceof ApiError ? error.message : '清空失败，请重试。'
  } finally {
    clearing.value = false
  }
}

/* ------------------------------------------------------------------ */
/* Batch drawer                                                        */
/* ------------------------------------------------------------------ */

interface BatchEdit {
  dimensions: Record<string, number | undefined>
  total: number | undefined
  comment: string
  version: number
  originalDimensions: Record<string, number | undefined>
  originalTotal: number | undefined
  originalComment: string
}

type BatchRow = GradingRow & { submission_id: string }

const batchDrawer = ref(false)
const batchEdits = reactive<Record<string, BatchEdit>>({})
const batchSaving = ref(false)
const batchLoading = ref(false)
const batchError = ref('')
const batchData = ref<GradingRow[]>([])
const batchResults = ref<Array<{ student: string; ok: boolean; message: string }>>([])

const batchRows = computed<BatchRow[]>(() =>
  batchData.value.filter((row): row is BatchRow => row.submission_id !== null),
)

function setBatchDimension(
  submissionId: string,
  dimension: string,
  value: number | undefined,
): void {
  const edit = batchEdits[submissionId]
  if (edit) {
    edit.dimensions[dimension] = value
  }
}

function setBatchTotal(submissionId: string, value: number | undefined): void {
  const edit = batchEdits[submissionId]
  if (edit) {
    edit.total = value
  }
}

function setBatchComment(submissionId: string, value: string): void {
  const edit = batchEdits[submissionId]
  if (edit) {
    edit.comment = value
  }
}

async function openBatch(): Promise<void> {
  if (!config.value) {
    return
  }
  batchDrawer.value = true
  batchLoading.value = true
  batchError.value = ''
  batchResults.value = []
  for (const key of Object.keys(batchEdits)) {
    delete batchEdits[key]
  }
  try {
    const first = await listGradingSubmissions(taskId.value, {
      class_id: classId.value || undefined,
      status: statusFilter.value || undefined,
      keyword: keyword.value || undefined,
      page: 1,
      size: 100,
    })
    const all = [...first.items]
    if (first.total > all.length) {
      const second = await listGradingSubmissions(taskId.value, {
        class_id: classId.value || undefined,
        status: statusFilter.value || undefined,
        keyword: keyword.value || undefined,
        page: 2,
        size: 100,
      })
      all.push(...second.items)
    }
    batchData.value = all
    for (const row of batchData.value) {
      if (!row.submission_id) {
        continue
      }
      const dimensions: Record<string, number | undefined> = {}
      for (const dimension of config.value.dimensions) {
        dimensions[dimension] =
          row.teacher_score?.dimension_scores?.[dimension] ?? undefined
      }
      const total = row.teacher_score?.teacher_total
      const comment = row.teacher_score?.comment ?? ''
      batchEdits[row.submission_id] = {
        dimensions,
        total,
        comment,
        version: row.teacher_score?.version ?? 0,
        originalDimensions: { ...dimensions },
        originalTotal: total,
        originalComment: comment,
      }
    }
  } catch (error) {
    batchError.value =
      error instanceof ApiError ? error.message : '批量名单加载失败，请重试。'
    batchData.value = []
  } finally {
    batchLoading.value = false
  }
}

function batchTotal(submissionId: string): number | null {
  if (!config.value) {
    return null
  }
  const edit = batchEdits[submissionId]
  if (!edit) {
    return null
  }
  if (config.value.scoring_mode === 'total') {
    return edit.total ?? null
  }
  let total = 0
  let complete = true
  for (const dimension of config.value.dimensions) {
    const value = edit.dimensions[dimension]
    const weight = config.value.rubric_weights[dimension] ?? 0
    if (value === null || value === undefined) {
      if (weight > 0) {
        complete = false
      }
      continue
    }
    total += value * (weight / 100)
  }
  return complete ? round1(total) : null
}

async function saveBatch(): Promise<void> {
  if (!config.value) {
    return
  }
  const items: BatchScoreItem[] = []
  for (const row of batchRows.value) {
    const submissionId = row.submission_id
    const edit = batchEdits[submissionId]
    if (!edit) {
      continue
    }
    const dimensionsChanged = Object.keys(edit.dimensions).some(
      (dimension) =>
        edit.dimensions[dimension] !== edit.originalDimensions[dimension],
    )
    const changed =
      dimensionsChanged ||
      edit.total !== edit.originalTotal ||
      edit.comment !== edit.originalComment
    if (!changed) {
      continue
    }
    if (config.value.scoring_mode === 'dimension') {
      const dimensions: Record<string, number> = {}
      for (const [dimension, value] of Object.entries(edit.dimensions)) {
        if (typeof value === 'number') {
          dimensions[dimension] = value
        }
      }
      if (Object.keys(dimensions).length === 0) {
        continue
      }
      items.push({
        submission_id: submissionId,
        scoring_mode: 'dimension',
        dimension_scores: dimensions,
        comment: edit.comment,
        version: edit.version,
      })
    } else {
      if (edit.total === null || edit.total === undefined) {
        continue
      }
      items.push({
        submission_id: submissionId,
        scoring_mode: 'total',
        teacher_total: edit.total,
        comment: edit.comment,
        version: edit.version,
      })
    }
  }
  if (items.length === 0) {
    batchError.value = '没有需要保存的评分。'
    return
  }
  batchSaving.value = true
  batchError.value = ''
  try {
    const names = new Map(
      batchRows.value.map((row) => [row.submission_id, row.student_name]),
    )
    const results: Array<{ student: string; ok: boolean; message: string }> = []
    let success = 0
    let failure = 0
    // The contract caps one request at 100 rows; split larger batches serially.
    for (let index = 0; index < items.length; index += 100) {
      const response = await batchSaveTeacherScores(
        taskId.value,
        items.slice(index, index + 100),
      )
      success += response.success_count
      failure += response.failure_count
      for (const result of response.results) {
        results.push({
          student: names.get(result.submission_id) ?? result.submission_id,
          ok: result.ok,
          message: result.ok
            ? '已保存'
            : `${result.error_code ?? '保存失败'} ${result.message ?? ''}`.trim(),
        })
      }
    }
    batchResults.value = results
    ElMessage.success(`成功 ${success} 行，失败 ${failure} 行`)
    await load(false)
  } catch (error) {
    batchError.value =
      error instanceof ApiError ? error.message : '批量保存失败，请重试。'
  } finally {
    batchSaving.value = false
  }
}

/* ------------------------------------------------------------------ */
/* Export                                                              */
/* ------------------------------------------------------------------ */

const exporting = ref(false)

async function exportCsv(): Promise<void> {
  exporting.value = true
  try {
    const download = await downloadTaskCsv(taskId.value, {
      classId: classId.value || undefined,
      status: statusFilter.value || undefined,
      keyword: keyword.value || undefined,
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

void load()
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">GRADING / 任务评分</p>
        <h1 class="page-title">{{ taskTitle ? `${taskTitle} · 任务评分` : '任务评分' }}</h1>
        <p class="page-lead">
          <template v-if="config">
            {{ modeLabel(config.mode) }} · 权重 {{ config.ai_weight }} / {{ config.teacher_weight }} ·
            {{ config.scoring_mode === 'dimension' ? '维度评分模式' : '总分评分模式' }}。只统计已完成评分的最终分。
          </template>
          <template v-else>教师评分、批量评分与最终分合成。</template>
        </p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="openConfig">
          <AppIcon name="sliders" />评分配置
        </button>
        <button type="button" class="btn btn--secondary" :disabled="exporting" @click="exportCsv">
          <AppIcon name="download" />{{ exporting ? '导出中…' : '导出 CSV' }}
        </button>
        <button type="button" class="btn btn--primary" @click="openBatch">
          <AppIcon name="edit" />批量评分
        </button>
      </div>
    </header>

    <div v-if="errorMessage" class="alert alert--danger grading-state" role="alert">
      <AppIcon name="alert-triangle" />
      <div>
        <div class="alert__title">{{ errorMessage }}</div>
        <p v-if="errorCode" class="field-hint">错误码：{{ errorCode }}</p>
        <button type="button" class="btn btn--secondary btn--sm" @click="load()">重试</button>
      </div>
    </div>

    <LoadingState v-else-if="loading" text="正在加载评分名单…" />

    <template v-else-if="config">
      <div v-if="summary" class="stat-strip grading-stat-strip">
        <div class="stat"><div class="stat__label">分配</div><div class="stat__value">{{ summary.assigned }}</div><div class="stat__meta">名学生</div></div>
        <div class="stat"><div class="stat__label">提交</div><div class="stat__value">{{ summary.submitted }}</div><div class="stat__meta">已提交</div></div>
        <div class="stat"><div class="stat__label">已完成</div><div class="stat__value">{{ summary.completed }}</div><div class="stat__meta">含教师评分</div></div>
        <div class="stat"><div class="stat__label">待 AI</div><div class="stat__value stat__value--accent">{{ summary.pending_ai }}</div><div class="stat__meta">评测队列中</div></div>
        <div class="stat"><div class="stat__label">待教师</div><div class="stat__value stat__value--accent">{{ summary.pending_teacher }}</div><div class="stat__meta">需要人工评分</div></div>
        <div class="stat"><div class="stat__label">未提交</div><div class="stat__value">{{ summary.not_submitted }}</div><div class="stat__meta">保留行</div></div>
      </div>

      <div class="grading-toolbar">
        <select v-model="classId" class="select" aria-label="班级筛选" @change="applyFilters">
          <option value="">全部班级</option>
          <option v-for="item in classChoices" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
        <select v-model="statusFilter" class="select" aria-label="状态筛选" @change="applyFilters">
          <option value="">全部状态</option>
          <option v-for="item in statusChoices" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
        <label class="input-affix grading-search">
          <AppIcon name="search" />
          <input v-model="keyword" class="input" type="search" placeholder="学生姓名 / 账号 ID" aria-label="搜索学生" @keyup.enter="applyFilters">
        </label>
        <button type="button" class="btn btn--secondary btn--sm" @click="applyFilters">筛选</button>
        <button type="button" class="btn btn--ghost btn--sm" @click="resetFilters">重置</button>
        <span class="grading-toolbar__spacer"></span>
        <span class="field-hint">共 {{ data?.total ?? 0 }} 人 · 按提交时间排序</span>
      </div>

      <div class="card">
        <EmptyState v-if="rows.length === 0" description="暂无分配学生" icon="users" />
        <template v-else>
          <div class="table-wrap">
            <table class="table">
              <thead>
                <tr>
                  <th>学生</th>
                  <th>班级</th>
                  <th>提交时间</th>
                  <th class="num">AI</th>
                  <th class="num">教师</th>
                  <th class="num">最终</th>
                  <th>状态</th>
                  <th class="actions">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(row, index) in rows" :key="row.student_account_id">
                  <td>
                    <div class="student-cell">
                      <span class="avatar avatar--sm" :class="['avatar--cinnabar', 'avatar--gold', 'avatar--blue', 'avatar--ink'][index % 4]">
                        {{ row.student_name.slice(0, 1) }}
                      </span>
                      <div class="student-cell__main">
                        <strong>{{ row.student_name }}</strong>
                        <span v-if="row.student_status !== 'active'">{{ STUDENT_STATUS_LABELS[row.student_status] ?? row.student_status }}</span>
                        <span v-else>{{ row.student_account_id.slice(0, 8) }}</span>
                      </div>
                    </div>
                  </td>
                  <td>{{ row.class_name }}</td>
                  <td class="score-mono">{{ row.submitted_at ? formatTime(row.submitted_at) : '—' }}</td>
                  <td class="num">
                    <router-link
                      v-if="row.ai?.evaluation_id"
                      class="report-link"
                      :to="{ path: `/evaluations/${row.ai.evaluation_id}/report`, query: { from: route.fullPath } }"
                    >
                      {{ formatScore(row.ai?.total_score) }} <AppIcon name="external" />
                    </router-link>
                    <span v-else class="score-mono score-mono--muted">{{ formatScore(row.ai?.total_score) }}</span>
                  </td>
                  <td class="num"><span class="score-mono">{{ formatScore(row.teacher_score?.teacher_total) }}</span></td>
                  <td class="num"><span class="final-score" :class="{ 'final-score--muted': row.final?.final_total == null }">{{ formatScore(row.final?.final_total) }}</span></td>
                  <td><span :class="statusBadge(rowStatus(row))">{{ statusLabel(rowStatus(row)) }}</span></td>
                  <td class="actions">
                    <button
                      type="button"
                      class="btn btn--secondary btn--xs"
                      :disabled="!row.submission_id"
                      @click="openGrade(row)"
                    >
                      评分
                    </button>
                    <button
                      type="button"
                      class="btn btn--ghost btn--xs"
                      :disabled="!row.session_id"
                      @click="openReplay(row)"
                    >
                      回放
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="list-foot">
            <span class="list-foot__info">
              已完成 {{ summary?.completed ?? 0 }} / {{ summary?.submitted ?? 0 }} · 共 {{ data?.total ?? 0 }} 人
            </span>
            <AppPagination
              v-model:page="page"
              :page-size="size"
              :total="data?.total ?? 0"
              label="评分名单分页"
              @update:page="changePage"
            />
          </div>
        </template>
      </div>

      <p class="grading-note">
        <AppIcon name="info" />
        <span>AI 分可点击查看 M4 报告；教师评分保存后立即重算最终分。未提交学生保留行并标注，评分按钮禁用。退课 / 移出学生同样保留历史行。</span>
      </p>
    </template>

    <AppDrawer v-model="gradeDrawer" title="教师评分" :subtitle="selected ? `${selected.class_name} · ${selected.student_name}` : ''">
      <template v-if="selected">
        <div class="drawer-meta">
          <span class="badge" :class="selected.ai?.status === 'completed' ? 'badge--success' : 'badge--warning'">
            AI {{ selected.ai?.status ?? '未创建' }}
          </span>
          <span class="chip chip--muted">{{ config?.scoring_mode === 'dimension' ? '维度评分' : '总分评分' }}</span>
          <span class="chip chip--muted">权重 {{ config?.ai_weight }} / {{ config?.teacher_weight }}</span>
        </div>
        <div class="ai-line">
          <div class="ai-line__main">
            <AppIcon name="sparkles" /><span>AI 总分</span>
            <span class="ai-line__score">{{ formatScore(selected.ai?.total_score) }}</span>
          </div>
          <router-link
            v-if="selected.ai?.evaluation_id"
            class="report-link"
            :to="{ path: `/evaluations/${selected.ai.evaluation_id}/report`, query: { from: route.fullPath } }"
          >
            查看 AI 报告 <AppIcon name="external" />
          </router-link>
        </div>

        <div v-if="config?.scoring_mode === 'dimension'" class="dimension-inputs">
          <div v-for="dimension in config.dimensions" :key="dimension" class="dimension-input">
            <label :for="`grade-${dimension}`">{{ dimensionLabel(dimension) }} <span>· 权重 {{ config.rubric_weights[dimension] }}</span></label>
            <input
              :id="`grade-${dimension}`"
              v-model.number="dimensionInputs[dimension]"
              type="number"
              min="0"
              max="100"
              step="0.1"
            >
          </div>
        </div>
        <div v-else class="dimension-inputs">
          <div class="dimension-input">
            <label for="grade-total">教师总分</label>
            <input id="grade-total" v-model.number="teacherTotalInput" type="number" min="0" max="100" step="0.1">
          </div>
        </div>

        <div class="preview-row">
          <div class="preview-box"><span>教师总分</span><strong>{{ formatScore(teacherTotalPreview) }}</strong></div>
          <div class="preview-box preview-box--final"><span>最终预览</span><strong>{{ finalPreview }}</strong></div>
        </div>

        <label class="field comment-field">
          <span class="label">教师评语</span>
          <textarea
            v-model="commentInput"
            class="textarea"
            maxlength="1000"
            placeholder="写下具体、可执行的建议；学生可见…"
          ></textarea>
          <span class="field-hint">{{ commentInput.length }} / 1000 · 纯文本</span>
        </label>

        <div v-if="gradeError" class="alert alert--danger drawer-alert" role="alert">
          <AppIcon name="alert-triangle" /><div>{{ gradeError }}</div>
        </div>
        <div class="alert alert--info drawer-alert">
          <AppIcon name="info" />
          <div><span>AI 未完成时仍可保存教师评分；最终分会显示「待 AI」，完成后自动合成。</span></div>
        </div>
      </template>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="gradeDrawer = false">取消</button>
        <button type="button" class="btn btn--primary" :disabled="saving" @click="saveGrade">
          {{ saving ? '保存中…' : '保存评分' }}
        </button>
      </template>
    </AppDrawer>

    <AppDrawer v-model="configDrawer" title="评分配置" subtitle="首次评分后锁定权重与打分模式">
      <template v-if="config">
        <div v-if="config.locked_at || config.has_scores" class="alert alert--warning">
          <AppIcon name="alert-triangle" />
          <div>
            <div class="alert__title">已锁定</div>
            <span>该任务已有教师评分；如需修改权重或模式，请先清空全部评分。</span>
          </div>
        </div>
        <div v-else class="alert alert--info">
          <AppIcon name="info" />
          <div><span>未锁定：修改后将实时重算该任务全部最终分。</span></div>
        </div>
        <div class="dimension-inputs config-inputs">
          <div class="dimension-input">
            <label for="config-ai">AI 分权重</label>
            <input
              id="config-ai"
              v-model.number="configAiWeight"
              type="number"
              min="0"
              max="100"
              step="5"
              :disabled="!config.can_edit"
              @input="syncWeights('ai')"
            >
          </div>
          <div class="dimension-input">
            <label for="config-teacher">教师分权重</label>
            <input
              id="config-teacher"
              v-model.number="configTeacherWeight"
              type="number"
              min="0"
              max="100"
              step="5"
              :disabled="!config.can_edit"
              @input="syncWeights('teacher')"
            >
          </div>
        </div>
        <div class="preview-row config-preview">
          <div class="preview-box" :class="{ 'preview-box--bad': configTotal !== 100 }">
            <span>权重合计</span><strong>{{ configTotal }}</strong>
          </div>
          <div class="preview-box">
            <span>状态</span><strong class="config-state">{{ config.locked_at || config.has_scores ? '已锁定' : '未锁定' }}</strong>
          </div>
        </div>
        <div class="field config-mode-field">
          <span class="label">打分模式</span>
          <div class="segmented">
            <button
              type="button"
              :aria-selected="configMode === 'dimension'"
              :disabled="!config.can_edit"
              @click="configMode = 'dimension'"
            >
              维度分
            </button>
            <button
              type="button"
              :aria-selected="configMode === 'total'"
              :disabled="!config.can_edit"
              @click="configMode = 'total'"
            >
              总分
            </button>
          </div>
        </div>
        <div v-if="configError" class="alert alert--danger drawer-alert" role="alert">
          <AppIcon name="alert-triangle" /><div>{{ configError }}</div>
        </div>
        <button
          type="button"
          class="btn btn--danger config-clear"
          :disabled="clearing"
          @click="clearScores"
        >
          清空全部评分
        </button>
      </template>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="configDrawer = false">取消</button>
        <button
          type="button"
          class="btn btn--primary"
          :disabled="!configValid || !config?.can_edit"
          @click="saveConfig"
        >
          {{ configSaving ? '保存中…' : '保存' }}
        </button>
      </template>
    </AppDrawer>

    <AppModal v-model="batchDrawer" title="批量评分" subtitle="只提交有变更的行；失败行保留输入并显示原因" wide>
      <template v-if="config">
        <div v-if="batchError" class="alert alert--danger batch-alert" role="alert">
          <AppIcon name="alert-triangle" /><div>{{ batchError }}</div>
        </div>
        <LoadingState v-if="batchLoading" text="正在加载名单…" inline />
        <div v-else class="batch-scroll">
          <table class="table table--compact">
            <thead>
              <tr>
                <th>学生</th>
                <th>班级</th>
                <th v-for="dimension in config.dimensions" :key="dimension">{{ dimensionLabel(dimension) }}</th>
                <th v-if="config.scoring_mode === 'total'">教师总分</th>
                <th class="num">教师总分（计算）</th>
                <th>评语</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in batchRows" :key="row.submission_id">
                <td>{{ row.student_name }}</td>
                <td>{{ row.class_name }}</td>
                <td v-for="dimension in config.dimensions" :key="`${row.submission_id}-${dimension}`">
                  <input
                    v-if="config.scoring_mode === 'dimension'"
                    class="input batch-input"
                    type="number"
                    min="0"
                    max="100"
                    step="0.1"
                    :value="batchEdits[row.submission_id]?.dimensions[dimension]"
                    @input="setBatchDimension(row.submission_id, dimension, numberFromEvent($event))"
                  >
                  <span v-else class="faint">—</span>
                </td>
                <td v-if="config.scoring_mode === 'total'">
                  <input
                    class="input batch-input"
                    type="number"
                    min="0"
                    max="100"
                    step="0.1"
                    :value="batchEdits[row.submission_id]?.total"
                    @input="setBatchTotal(row.submission_id, numberFromEvent($event))"
                  >
                </td>
                <td class="num">{{ formatScore(batchTotal(row.submission_id)) }}</td>
                <td>
                  <input
                    class="input batch-input batch-comment"
                    type="text"
                    maxlength="1000"
                    :value="batchEdits[row.submission_id]?.comment ?? ''"
                    @input="setBatchComment(row.submission_id, ($event.target as HTMLInputElement).value)"
                  >
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-if="batchResults.length" class="batch-results">
          <div v-for="item in batchResults" :key="item.student">
            <span class="badge" :class="item.ok ? 'badge--success' : 'badge--danger'">{{ item.student }}</span>
            <span class="field-hint">{{ item.message }}</span>
          </div>
        </div>
      </template>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="batchDrawer = false">关闭</button>
        <button type="button" class="btn btn--primary" :disabled="batchSaving" @click="saveBatch">
          {{ batchSaving ? '保存中…' : '保存全部' }}
        </button>
      </template>
    </AppModal>

    <AppModal v-model="replayVisible" :title="`学生回放 · ${replayStudent}`" wide>
      <div class="grading-replay">
        <ReplayPage v-if="replaySessionId" :session-id="replaySessionId" />
      </div>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/grading.css"></style>

<style scoped>
.grading-stat-strip {
  margin-bottom: 22px;
}

.grading-state {
  margin: 12px 0;
}

.grading-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}

.grading-toolbar .select {
  width: 150px;
}

.grading-search {
  width: 220px;
}

.grading-toolbar__spacer {
  flex: 1;
}

.grading-note {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 14px;
  color: var(--text-3);
  font-size: 10px;
  line-height: 1.6;
}

.grading-note [data-icon] > svg {
  width: 13px;
  height: 13px;
  margin-top: 1px;
  color: var(--accent);
}

.student-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.student-cell__main {
  min-width: 0;
}

.student-cell__main strong {
  display: block;
  color: var(--text);
  font-size: 11.5px;
  font-weight: 600;
}

.student-cell__main span {
  display: block;
  color: var(--text-3);
  font-size: 8.5px;
}

.grading-toolbar .btn {
  flex: none;
}

.drawer-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 14px;
}

.ai-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  background: var(--paper-0);
}

.ai-line__main {
  display: flex;
  align-items: center;
  gap: 7px;
  color: var(--text-3);
  font-size: 10.5px;
}

.ai-line__main [data-icon] > svg {
  width: 14px;
  height: 14px;
  color: var(--accent);
}

.ai-line__score {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 24px;
  font-weight: 600;
}

.dimension-inputs {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-top: 16px;
}

.dimension-input {
  display: grid;
  gap: 5px;
}

.dimension-input label {
  color: var(--text-3);
  font-size: 9.5px;
}

.dimension-input label span {
  color: var(--text-3);
  font-size: 8px;
}

.dimension-input input {
  width: 100%;
  height: 38px;
  padding: 0 10px;
  border: 1px solid var(--line-strong);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--text);
  font-size: 13px;
}

.preview-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 16px;
}

.preview-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--paper-0);
  color: var(--text-3);
  font-size: 10px;
}

.preview-box strong {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 20px;
  font-weight: 600;
}

.preview-box--final {
  border-color: var(--brand-soft);
  background: var(--brand-wash);
}

.preview-box--final strong {
  color: var(--brand);
}

.preview-box--bad strong {
  color: var(--danger);
}

.comment-field {
  margin-top: 16px;
}

.comment-field .textarea {
  min-height: 84px;
}

.drawer-alert {
  margin-top: 14px;
}

.config-inputs {
  margin-top: 18px;
}

.config-preview {
  margin-top: 14px;
}

.config-state {
  font-size: 15px !important;
}

.config-mode-field {
  margin-top: 14px;
}

.config-clear {
  margin-top: 18px;
}

.batch-alert {
  margin-bottom: 12px;
}

.batch-scroll {
  max-height: 56vh;
  overflow: auto;
}

.batch-input {
  height: 30px;
  min-width: 74px;
  padding: 0 7px;
  font-size: 11px;
}

.batch-comment {
  min-width: 180px;
}

.batch-results {
  display: grid;
  gap: 6px;
  margin-top: 12px;
}

.grading-replay {
  min-height: 60vh;
}
</style>
