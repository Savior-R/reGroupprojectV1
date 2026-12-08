<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import { ApiError } from '../../types/api'
import { getEvaluationBySubmission } from './api'
import EvaluationReportPanel from './EvaluationReportPanel.vue'

/**
 * Route entry for `/submissions/:submissionId/report`.
 *
 * Resolves the submission's evaluation first, then hands off to the shared
 * report panel (which owns polling and every terminal state).
 */
const route = useRoute()
const router = useRouter()

const submissionId = computed(() => String(route.params.submissionId ?? ''))
const evaluationId = ref('')
const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')
const forbidden = ref(false)
const notFound = ref(false)

async function resolve(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  forbidden.value = false
  notFound.value = false
  try {
    const evaluation = await getEvaluationBySubmission(submissionId.value)
    evaluationId.value = evaluation.evaluation_id
  } catch (error) {
    if (error instanceof ApiError) {
      errorCode.value = error.code
      errorMessage.value = error.message
      forbidden.value = error.status === 403
      notFound.value = error.status === 404
    } else {
      errorMessage.value = '评测报告加载失败，请稍后重试。'
    }
  } finally {
    loading.value = false
  }
}

const backTarget = computed(() => {
  const raw = route.query.from
  const value = Array.isArray(raw) ? raw[0] : raw
  return typeof value === 'string' && value.startsWith('/') ? value : '/student/results'
})

function goBack(): void {
  void router.push(backTarget.value)
}

onMounted(resolve)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">AI EVALUATION / 评测报告</p>
        <h1 class="page-title">AI 评测报告</h1>
        <p class="page-lead">按提交记录查看本次课堂的评测结果。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="goBack">
          <AppIcon name="arrow-left" />返回成绩
        </button>
      </div>
    </header>

    <p v-if="loading" class="field-hint">正在定位评测记录…</p>

    <div v-else-if="errorMessage" class="alert alert--danger report-page-alert" role="alert">
      <AppIcon name="alert-triangle" />
      <div>
        <div class="alert__title">
          {{ forbidden ? '无权查看该评测报告' : notFound ? '该提交还没有评测记录' : errorMessage }}
        </div>
        <p v-if="errorCode" class="field-hint">错误码：{{ errorCode }}</p>
        <button v-if="!forbidden && !notFound" type="button" class="btn btn--secondary btn--sm" @click="resolve">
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
</style>
