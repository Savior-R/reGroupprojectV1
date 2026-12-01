<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import EvaluationReportPanel from './EvaluationReportPanel.vue'

/**
 * Route entry for `/evaluations/:evaluationId/report`.
 *
 * The panel owns polling and every terminal state; this wrapper provides the
 * prototype page header and back path.
 */
const route = useRoute()
const router = useRouter()

const evaluationId = computed(() => String(route.params.evaluationId ?? ''))
const backTarget = computed(() => {
  const raw = route.query.from
  const value = Array.isArray(raw) ? raw[0] : raw
  return typeof value === 'string' && value.startsWith('/') ? value : '/student/results'
})

function goBack(): void {
  void router.push(backTarget.value)
}
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">AI EVALUATION / 评测报告</p>
        <h1 class="page-title">AI 评测报告</h1>
        <p class="page-lead">内容、表达、互动、板书、时间的维度得分与可执行改进建议。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="goBack">
          <AppIcon name="arrow-left" />返回成绩
        </button>
      </div>
    </header>

    <EvaluationReportPanel v-if="evaluationId" :evaluation-id="evaluationId" />
  </div>
</template>
