<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import { deleteTrainingRecord, getTrainingRecord } from './api'
import { evaluationLabel, formatDateTime, levelLabel } from './format'
import type { TrainingRecordView } from './types'

/** Record detail / report entry (08 §10.6, §12.7); report is self-only. */

const route = useRoute()
const router = useRouter()
const recordId = computed(() => String(route.params.recordId ?? ''))

const record = ref<TrainingRecordView | null>(null)
const loading = ref(true)
const errorMessage = ref('')
const deleteOpen = ref(false)
const deleting = ref(false)
let pollTimer: ReturnType<typeof setInterval> | null = null

const TERMINAL = new Set(['completed', 'partial', 'failed'])
const evaluating = computed(() =>
  record.value !== null && !TERMINAL.has(record.value.evaluation_status),
)

async function load(): Promise<void> {
  try {
    record.value = await getTrainingRecord(recordId.value)
    errorMessage.value = ''
    if (!evaluating.value) {
      stopPolling()
    }
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '训练记录加载失败。'
    stopPolling()
  } finally {
    loading.value = false
  }
}

function startPolling(): void {
  if (pollTimer) {
    return
  }
  pollTimer = setInterval(() => {
    if (evaluating.value) {
      void load()
    }
  }, 5_000)
}

function stopPolling(): void {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function back(): void {
  void router.push('/student/training/records')
}

function openReport(): void {
  void router.push(`/student/training/records/${recordId.value}/report`)
}

function openReplay(): void {
  if (!record.value) {
    return
  }
  void router.push(`/student/training/sessions/${record.value.session_id}/review`)
}

async function confirmDelete(): Promise<void> {
  deleting.value = true
  try {
    await deleteTrainingRecord(recordId.value)
    ElMessage.success('记录已删除')
    await router.push('/student/training/records')
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '删除失败，请重试。'
  } finally {
    deleting.value = false
  }
}

function statusClass(value: TrainingRecordView): string {
  if (value.status === 'expired') {
    return 'badge badge--outline'
  }
  if (value.evaluation_status === 'completed' || value.evaluation_status === 'partial') {
    return 'badge badge--success'
  }
  if (value.evaluation_status === 'failed') {
    return 'badge badge--danger'
  }
  return 'badge badge--warning'
}

onMounted(async () => {
  await load()
  startPolling()
})

onBeforeUnmount(stopPolling)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TRAINING RECORD / 训练记录</p>
        <h1 class="page-title">{{ record?.topic ?? '训练记录' }}</h1>
        <p class="page-lead">
          <template v-if="record">
            训练 · {{ levelLabel(record.training_level) }} · 选中于 {{ formatDateTime(record.selected_at) }}
          </template>
          <template v-else>仅本人可见。</template>
        </p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="back">
          <AppIcon name="arrow-left" />返回训练记录
        </button>
        <button
          v-if="record && record.status !== 'expired'"
          type="button"
          class="btn btn--danger"
          @click="deleteOpen = true"
        >
          删除记录
        </button>
      </div>
    </header>

    <ErrorState v-if="errorMessage" title="训练记录加载失败" :message="errorMessage" @retry="load" />
    <LoadingState v-else-if="loading" text="正在加载训练记录…" />

    <template v-else-if="record">
      <div class="stat-strip record-detail-stat-strip">
        <div class="stat">
          <div class="stat__label">状态</div>
          <div class="stat__value" style="font-size: 22px">{{ evaluationLabel(record.evaluation_status) }}</div>
          <div class="stat__meta">{{ record.status === 'expired' ? '已过期' : '仅本人可见' }}</div>
        </div>
        <div class="stat">
          <div class="stat__label">总分</div>
          <div class="stat__value stat__value--brand">{{ record.total_score ?? '—' }}</div>
          <div class="stat__meta">评测完成后生成</div>
        </div>
        <div class="stat">
          <div class="stat__label">剩余保留</div>
          <div class="stat__value">{{ record.status === 'expired' ? 0 : record.remaining_days }}</div>
          <div class="stat__meta">天</div>
        </div>
        <div class="stat">
          <div class="stat__label">到期时间</div>
          <div class="stat__value" style="font-size: 18px">{{ formatDateTime(record.expires_at) }}</div>
          <div class="stat__meta">记录清理</div>
        </div>
      </div>

      <div class="record-detail-layout">
        <div class="record-detail-main">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">训练回放</h2>
                <p class="card-sub">屏幕主画面 + 摄像头小窗 + 事件流</p>
              </div>
              <span class="badge">{{ levelLabel(record.training_level) }}</span>
            </div>
            <div class="card-body">
              <p class="field-hint">回放使用 M3 录制舞台：屏幕主画面 + 摄像头小窗 + 事件流。</p>
              <button type="button" class="btn btn--secondary" @click="openReplay">
                <AppIcon name="play" />查看回放
              </button>
            </div>
          </section>

          <section v-if="evaluating" class="card">
            <div class="card-body">
              <div class="alert alert--info">
                <AppIcon name="info" />
                <div>
                  <div class="alert__title">评测进行中</div>
                  <span>报告生成后会自动刷新；评测完成前不影响记录保留。</span>
                </div>
              </div>
            </div>
          </section>

          <section v-else-if="record.evaluation_status === 'failed'" class="card">
            <div class="card-body">
              <div class="alert alert--danger">
                <AppIcon name="alert-triangle" />
                <div>
                  <div class="alert__title">评测失败</div>
                  <span>可删除本条记录后重新训练。</span>
                </div>
              </div>
            </div>
          </section>

          <section v-else-if="record.report_available" class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">评测报告</h2>
                <p class="card-sub">维度得分、置信度、问题时间线与改进建议</p>
              </div>
              <span :class="statusClass(record)">{{ evaluationLabel(record.evaluation_status) }}</span>
            </div>
            <div class="card-body score-row">
              <span>总分</span>
              <strong>{{ record.total_score ?? '—' }}</strong>
              <button type="button" class="btn btn--primary" @click="openReport">
                查看完整评测报告
              </button>
            </div>
          </section>
        </div>

        <aside class="record-detail-aside">
          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">记录信息</h2>
              </div>
            </div>
            <div class="card-body">
              <dl class="record-meta">
                <div><dt>档位</dt><dd>{{ levelLabel(record.training_level) }}</dd></div>
                <div><dt>选中时间</dt><dd>{{ formatDateTime(record.selected_at) }}</dd></div>
                <div><dt>到期时间</dt><dd>{{ formatDateTime(record.expires_at) }}</dd></div>
                <div><dt>剩余天数</dt><dd>{{ record.status === 'expired' ? '已过期' : `${record.remaining_days} 天` }}</dd></div>
                <div><dt>最终得分</dt><dd>{{ record.total_score ?? '—' }}</dd></div>
              </dl>
            </div>
          </section>
        </aside>
      </div>
    </template>

    <AppModal
      v-model="deleteOpen"
      title="删除训练记录"
      subtitle="删除后报告与回放立即不可访问。"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>删除后报告与回放立即不可访问，记录将在后台清理。此操作不可撤销。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="deleteOpen = false">取消</button>
        <button type="button" class="btn btn--danger-solid" :disabled="deleting" @click="confirmDelete">
          {{ deleting ? '删除中…' : '删除记录' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped>
.record-detail-stat-strip {
  margin-bottom: 22px;
}

.record-detail-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 24px;
  align-items: start;
}

.record-detail-main {
  display: grid;
  gap: 14px;
}

.record-detail-aside .side-card {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-1);
}

.record-detail-aside .card-head,
.record-detail-aside .card-body {
  padding: 16px 18px;
}

.score-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.score-row > span {
  color: var(--text-3);
  font-size: 10px;
}

.score-row strong {
  color: var(--brand);
  font-family: var(--font-serif);
  font-size: 34px;
  font-weight: 600;
}

.record-meta {
  display: grid;
  gap: 8px;
  margin: 0;
}

.record-meta > div {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--line);
}

.record-meta > div:last-child {
  border-bottom: 0;
}

.record-meta dt {
  color: var(--text-3);
  font-size: 9.5px;
}

.record-meta dd {
  margin: 0;
  color: var(--text);
  font-family: var(--font-mono);
  font-size: 10px;
  text-align: right;
}

@media (max-width: 1080px) {
  .record-detail-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
