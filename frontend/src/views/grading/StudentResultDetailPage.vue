<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { getStudentResult } from './api'
import type { StudentResultDetail } from './api'
import { dimensionLabel, formatScore, formatTime, statusLabel } from './ui'
import { ApiError } from '../../types/api'

/**
 * Student result detail (07 §13.8). Pending rows show the status only; a
 * partial / failed AI evaluation shows the failure reason, never a half score.
 */

const route = useRoute()
const submissionId = computed(() => String(route.params.submissionId ?? ''))

const detail = ref<StudentResultDetail | null>(null)
const loading = ref(true)
const errorMessage = ref('')
const errorCode = ref('')

const completed = computed(() => detail.value?.status === 'completed')
const pending = computed(
  () => detail.value?.status === 'pending_ai' || detail.value?.status === 'pending_teacher',
)
const failed = computed(
  () => detail.value?.status === 'ai_partial' || detail.value?.status === 'ai_failed',
)

function statusBadge(status: string): string {
  if (status === 'completed') {
    return 'badge badge--success'
  }
  if (status === 'pending_teacher') {
    return 'badge badge--accent'
  }
  if (status === 'pending_ai') {
    return 'badge badge--warning'
  }
  return 'badge badge--danger'
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  errorCode.value = ''
  try {
    detail.value = await getStudentResult(submissionId.value)
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorCode.value = error.code
    } else {
      errorMessage.value = '成绩加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

void load()
</script>

<template>
  <div class="page page--narrow">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">RESULT / 成绩详情</p>
        <h1 class="page-title">{{ detail?.task_title ?? '成绩详情' }}</h1>
        <p class="page-lead">
          {{ detail ? `${detail.course_name} · 提交于 ${formatTime(detail.submitted_at)}` : '只显示本人成绩；不提供班级排名。' }}
        </p>
      </div>
      <div class="head-actions">
        <router-link to="/student/results" class="btn btn--secondary">
          <AppIcon name="arrow-left" />返回成绩列表
        </router-link>
      </div>
    </header>

    <ErrorState v-if="errorMessage" title="成绩加载失败" :message="errorMessage" :code="errorCode" @retry="load" />
    <LoadingState v-else-if="loading" text="正在加载成绩…" />

    <template v-else-if="detail">
      <div class="result-detail-head">
        <span :class="statusBadge(detail.status)">{{ statusLabel(detail.status) }}</span>
        <div class="result-links">
          <router-link :to="{ path: `/submissions/${submissionId}/report`, query: { from: route.fullPath } }">
            <AppIcon name="chart" />查看 AI 评测报告
          </router-link>
          <router-link v-if="detail.session_id" :to="`/student/sessions/${detail.session_id}/review`">
            <AppIcon name="play" />查看回放
          </router-link>
        </div>
      </div>

      <div class="stat-strip result-score-strip">
        <div class="stat">
          <div class="stat__label">AI 分</div>
          <div class="stat__value">{{ formatScore(detail.ai_total) }}</div>
          <div class="stat__meta">M4 评测</div>
        </div>
        <div class="stat">
          <div class="stat__label">教师分</div>
          <div class="stat__value">{{ formatScore(detail.teacher_total) }}</div>
          <div class="stat__meta">教师评分</div>
        </div>
        <div class="stat">
          <div class="stat__label">最终分</div>
          <div class="stat__value stat__value--brand">{{ formatScore(detail.final_total) }}</div>
          <div class="stat__meta">按任务权重合成</div>
        </div>
      </div>

      <div v-if="pending" class="alert alert--info result-alert">
        <AppIcon name="info" />
        <div><span>{{ detail.status === 'pending_ai' ? '待 AI 评测完成后生成最终分。' : '待教师评分。' }}</span></div>
      </div>
      <div v-if="failed" class="alert alert--danger result-alert">
        <AppIcon name="alert-triangle" />
        <div>
          <div class="alert__title">AI 评测未完整完成{{ detail.error_code ? `（${detail.error_code}）` : '' }}</div>
          <span>{{ detail.error_message || '暂不计算最终分，请稍后重试。' }}</span>
        </div>
      </div>
      <div v-else-if="detail.error_code" class="alert alert--warning result-alert">
        <AppIcon name="alert-triangle" />
        <div>
          <div class="alert__title">数据异常（{{ detail.error_code }}）</div>
          <span>{{ detail.error_message || '上游 M3 / M4 数据尚未就绪。' }}</span>
        </div>
      </div>

      <div class="result-detail-grid">
        <section class="card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">最终维度分</h2>
              <p class="card-sub">只显示已完成评测的维度</p>
            </div>
          </div>
          <div class="card-body">
            <EmptyState v-if="!completed" description="最终维度分在评测完成后生成" icon="target" />
            <div v-else class="result-dimensions">
              <div v-for="(score, dimension) in detail.final_dimensions" :key="dimension" class="result-dimension">
                <span>{{ dimensionLabel(dimension) }}</span>
                <strong>{{ formatScore(score) }}</strong>
              </div>
            </div>
          </div>
        </section>

        <section class="card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">教师评语</h2>
              <p class="card-sub">学生可见</p>
            </div>
          </div>
          <div class="card-body">
            <p v-if="detail.teacher_comment" class="result-comment">{{ detail.teacher_comment }}</p>
            <p v-else class="field-hint">暂无教师评语。</p>
          </div>
        </section>
      </div>

      <p class="field-hint result-foot">只显示本人成绩；不提供班级排名或他人成绩。</p>
    </template>
  </div>
</template>

<style scoped>
.result-detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.result-links {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
}

.result-links a {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--brand);
  font-size: 11px;
  font-weight: 600;
}

.result-links [data-icon] > svg {
  width: 13px;
  height: 13px;
}

.result-score-strip {
  margin-bottom: 16px;
}

.result-alert {
  margin-bottom: 14px;
}

.result-detail-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.3fr) minmax(0, 1fr);
  gap: 14px;
}

.result-dimensions {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 8px;
}

.result-dimension {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 9px 11px;
  border-radius: var(--r-sm);
  background: var(--paper-0);
  color: var(--text-3);
  font-size: 10px;
}

.result-dimension strong {
  color: var(--text);
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 500;
}

.result-comment {
  margin: 0;
  padding: 12px;
  border-radius: var(--r-sm);
  background: var(--paper-0);
  color: var(--text-2);
  white-space: pre-wrap;
  font-size: 11px;
  line-height: 1.7;
}

.result-foot {
  margin-top: 16px;
}

@media (max-width: 980px) {
  .result-detail-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
