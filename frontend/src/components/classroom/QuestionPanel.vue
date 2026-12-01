<script setup lang="ts">
import type { InterviewQuestionSnapshot } from '../../types/session'

/**
 * Structured-interview question panel (05C §7, 09 §6.5).
 *
 * Renders only the student-visible question fields copied into the snapshot /
 * `interview.question_shown` event: text, order and total. Examiner text is
 * persisted server-side; no answer points, rubric or reference material is
 * ever passed to this component.
 */
const props = defineProps<{
  question: InterviewQuestionSnapshot | null
}>()
</script>

<template>
  <section class="question-panel question-card__body" data-testid="question-panel" aria-live="polite">
    <template v-if="props.question">
      <p class="question-panel__meta" data-testid="question-order">
        第 {{ props.question.order }} / {{ props.question.total }} 题
      </p>
      <h1 class="question-panel__text" data-testid="question-text">{{ props.question.text }}</h1>
      <div class="question-hint">
        <strong>作答提示</strong>
        <span>题目逐题展示；到时间自动结束面试，不显示答案要点。</span>
      </div>
      <div class="question-card__meta">
        <span>评分维度由题目配置决定</span>
      </div>
      <div class="question-card__note">
        <span>学生端不显示答案要点；题目逐题展示。</span>
      </div>
    </template>
    <p v-else class="question-panel__empty" data-testid="question-empty">等待考官提问…</p>
  </section>
</template>

<style scoped>
.question-panel {
  display: flex;
  min-height: 0;
  flex-direction: column;
  gap: 14px;
}

.question-panel__meta {
  margin: 0;
  color: var(--stage-muted);
  font-size: 9px;
  letter-spacing: 0.08em;
}

.question-panel__text {
  margin: 0;
  color: var(--stage-text);
  font-family: var(--font-serif);
  font-size: 20px;
  line-height: 1.45;
  white-space: pre-wrap;
}

.question-panel__empty {
  margin: auto;
  color: var(--stage-muted);
  font-size: 12px;
}
</style>
