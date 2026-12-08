<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import { ApiError } from '../../types/api'
import { getEvaluationByTrainingRecord } from './api'
import EvaluationReportPanel from './EvaluationReportPanel.vue'

/**
 * Route entry for `/training/records/:recordId/report` (M6 training record).
 *
 * Training reports are private to the owning student, so a 403 is rendered as
 * an explicit permission state rather than a generic error.
 */
const route = useRoute()

const POLL_INTERVAL_MS = 3_000

const recordId = computed(() => String(route.params.recordId ?? ''))
const evaluationId = ref('')
const loading = ref(true)
const waiting = ref(false)
const errorMessage = ref('')
const errorCode = ref('')
const forbidden = ref(false)
const notFound = ref(false)

let pollTimer: ReturnType<typeof setTimeout> | null = null
let disposed = false

function clearTimer(): void {
  if (pollTimer !== null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

function schedulePoll(): void {
  clearTimer()
  if (disposed) {
    return
  }
  pollTimer = setTimeout(() => {
    void resolve(false)
  }, POLL_INTERVAL_MS)
}

async function resolve(initial = true): Promise<void> {
  if (initial) {
    loading.value = true
  }
  errorMessage.value = ''
  errorCode.value = ''
  forbidden.value = false
  notFound.value = false
  try {
    const evaluation = await getEvaluationByTrainingRecord(recordId.value)
    evaluationId.value = evaluation.evaluation_id
    waiting.value = false
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.status === 409) {
        waiting.value = true
        errorMessage.value = ''
        schedulePoll()
        return
      }
      errorCode.value = error.code
      errorMessage.value = error.message
      forbidden.value = error.status === 403
      notFound.value = error.status === 404
    } else {
      errorMessage.value = '训练报告加载失败，请稍后重试。'
    }
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void resolve()
})

onBeforeUnmount(() => {
  disposed = true
  clearTimer()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TRAINING EVALUATION / 训练报告</p>
        <h1 class="page-title">训练评测报告</h1>
        <p class="page-lead">训练记录仅本人可见。</p>
      </div>
      <div class="head-actions">
        <router-link class="btn btn--secondary" :to="`/student/training/records/${recordId}`">
          <AppIcon name="arrow-left" />返回训练记录
        </router-link>
      </div>
    </header>

    <p v-if="loading" class="field-hint">正在定位评测记录…</p>

    <section v-else-if="waiting" class="card">
      <div class="card-body">
        <p class="report-page-waiting">AI 正在评测该训练记录…</p>
        <p class="field-hint">页面每 3 秒自动刷新，评测完成后展示报告。</p>
      </div>
    </section>

    <div v-else-if="errorMessage" class="alert alert--danger report-page-alert" role="alert">
      <AppIcon name="alert-triangle" />
      <div>
        <div class="alert__title">
          {{ forbidden ? '无权查看该训练报告' : notFound ? '该训练记录还没有评测' : errorMessage }}
        </div>
        <p v-if="errorCode" class="field-hint">错误码：{{ errorCode }}</p>
        <button v-if="!forbidden && !notFound" type="button" class="btn btn--secondary btn--sm" @click="resolve()">
          重试
        </button>
      </div>
    </div>

    <EvaluationReportPanel v-else-if="evaluationId" :evaluation-id="evaluationId" />
  </div>
</template>

<style scoped>
.report-page-alert {
  margin: 12px 0;
}

.report-page-waiting {
  margin: 0 0 4px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
}
</style>
