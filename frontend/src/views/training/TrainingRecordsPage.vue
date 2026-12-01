<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import { deleteTrainingRecord, listTrainingRecords } from './api'
import { evaluationLabel, formatDateTime, levelLabel } from './format'
import type { TrainingRecordView } from './types'

/** Training records (08 §12.7): all / evaluating / completed / expired. */

type RecordTab = 'all' | 'pending' | 'completed' | 'expired'

const router = useRouter()
const records = ref<TrainingRecordView[]>([])
const activeTab = ref<RecordTab>('all')
const loading = ref(true)
const errorMessage = ref('')
const deleteTarget = ref<TrainingRecordView | null>(null)
const deleting = ref(false)

const READY = new Set(['completed', 'partial'])
const TERMINAL = new Set(['completed', 'partial', 'failed'])

const filtered = computed(() => {
  switch (activeTab.value) {
    case 'pending':
      return records.value.filter(
        (record) => record.status !== 'expired' && !TERMINAL.has(record.evaluation_status),
      )
    case 'completed':
      return records.value.filter((record) => READY.has(record.evaluation_status))
    case 'expired':
      return records.value.filter((record) => record.status === 'expired')
    default:
      return records.value.filter((record) => record.status !== 'expired')
  }
})

const counts = computed(() => ({
  all: records.value.filter((record) => record.status !== 'expired').length,
  pending: records.value.filter(
    (record) => record.status !== 'expired' && !TERMINAL.has(record.evaluation_status),
  ).length,
  completed: records.value.filter((record) => READY.has(record.evaluation_status)).length,
  expired: records.value.filter((record) => record.status === 'expired').length,
}))

function statusClass(record: TrainingRecordView): string {
  if (record.status === 'expired') {
    return 'badge badge--outline'
  }
  if (READY.has(record.evaluation_status)) {
    return 'badge badge--success'
  }
  if (record.evaluation_status === 'failed') {
    return 'badge badge--danger'
  }
  return 'badge badge--warning'
}

function statusText(record: TrainingRecordView): string {
  return record.status === 'expired' ? '已过期' : evaluationLabel(record.evaluation_status)
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const page = await listTrainingRecords(1, 50)
    records.value = page.items
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '训练记录加载失败，请重试。'
  } finally {
    loading.value = false
  }
}

function openDetail(record: TrainingRecordView): void {
  void router.push(`/student/training/records/${record.record_id}`)
}

function openReport(record: TrainingRecordView): void {
  void router.push(`/student/training/records/${record.record_id}/report`)
}

function backHome(): void {
  void router.push('/student/training')
}

function openDelete(record: TrainingRecordView): void {
  deleteTarget.value = record
}

async function confirmDelete(): Promise<void> {
  const target = deleteTarget.value
  if (!target) {
    return
  }
  deleting.value = true
  try {
    await deleteTrainingRecord(target.record_id)
    ElMessage.success('记录已删除')
    deleteTarget.value = null
    await load()
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '删除失败，请重试。'
  } finally {
    deleting.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TRAINING RECORDS / 训练记录</p>
        <h1 class="page-title">训练记录</h1>
        <p class="page-lead">仅本人可见；每条记录保留 1 个月。评测完成后可查看报告与回放。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="backHome">
          <AppIcon name="arrow-left" />返回训练
        </button>
        <button type="button" class="btn btn--secondary" @click="load">
          <AppIcon name="refresh" />刷新
        </button>
      </div>
    </header>

    <div class="stat-strip training-record-stat-strip">
      <div class="stat"><div class="stat__label">全部</div><div class="stat__value">{{ counts.all }}</div><div class="stat__meta">未过期</div></div>
      <div class="stat"><div class="stat__label">评测中</div><div class="stat__value stat__value--accent">{{ counts.pending }}</div><div class="stat__meta">等待结果</div></div>
      <div class="stat"><div class="stat__label">已完成</div><div class="stat__value">{{ counts.completed }}</div><div class="stat__meta">报告可用</div></div>
      <div class="stat"><div class="stat__label">已过期</div><div class="stat__value">{{ counts.expired }}</div><div class="stat__meta">只读保留</div></div>
    </div>

    <ErrorState v-if="errorMessage" title="训练记录加载失败" :message="errorMessage" @retry="load" />
    <LoadingState v-else-if="loading" text="正在加载训练记录…" />

    <template v-else>
      <div class="tabs-line" role="tablist" aria-label="训练记录状态">
        <button type="button" role="tab" :aria-selected="activeTab === 'all'" @click="activeTab = 'all'">
          全部 <span class="count">{{ counts.all }}</span>
        </button>
        <button type="button" role="tab" :aria-selected="activeTab === 'pending'" @click="activeTab = 'pending'">
          评测中 <span class="count">{{ counts.pending }}</span>
        </button>
        <button type="button" role="tab" :aria-selected="activeTab === 'completed'" @click="activeTab = 'completed'">
          已完成 <span class="count">{{ counts.completed }}</span>
        </button>
        <button type="button" role="tab" :aria-selected="activeTab === 'expired'" @click="activeTab = 'expired'">
          已过期 <span class="count">{{ counts.expired }}</span>
        </button>
      </div>

      <section class="card training-record-card">
        <EmptyState v-if="filtered.length === 0" description="当前筛选下暂无训练记录" icon="clock" />
        <template v-else>
          <div class="table-wrap">
            <table class="table">
              <thead>
                <tr>
                  <th>训练</th>
                  <th>档位</th>
                  <th>选中时间</th>
                  <th>状态</th>
                  <th class="num">总分</th>
                  <th>剩余</th>
                  <th class="actions">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="record in filtered" :key="record.record_id">
                  <td>
                    <div class="task-cell">
                      <strong>{{ record.topic }}</strong>
                      <span>{{ record.record_id.slice(0, 8) }}</span>
                    </div>
                  </td>
                  <td><span class="badge badge--outline">{{ levelLabel(record.training_level) }}</span></td>
                  <td class="score-mono">{{ formatDateTime(record.selected_at) }}</td>
                  <td><span :class="statusClass(record)">{{ statusText(record) }}</span></td>
                  <td class="num">
                    <span class="final-score" :class="{ 'final-score--muted': record.total_score == null }">
                      {{ record.total_score ?? '—' }}
                    </span>
                  </td>
                  <td>{{ record.status === 'expired' ? '已过期' : `${record.remaining_days} 天` }}</td>
                  <td class="actions">
                    <button type="button" class="btn btn--ghost btn--xs" @click="openDetail(record)">详情</button>
                    <button
                      v-if="record.report_available"
                      type="button"
                      class="btn btn--ghost btn--xs"
                      @click="openReport(record)"
                    >
                      报告
                    </button>
                    <button
                      v-if="record.status !== 'expired'"
                      type="button"
                      class="btn btn--ghost btn--xs action-danger"
                      @click="openDelete(record)"
                    >
                      删除
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="list-foot">
            <span class="list-foot__info">共 {{ filtered.length }} 条记录 · 按选中时间排序</span>
          </div>
        </template>
      </section>
    </template>

    <AppModal
      :model-value="deleteTarget !== null"
      title="删除训练记录"
      subtitle="删除后报告与回放立即不可访问。"
      @update:model-value="deleteTarget = null"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>删除「<strong>{{ deleteTarget?.topic }}</strong>」后，报告与回放立即不可访问，记录将在后台清理。此操作不可撤销。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="deleteTarget = null">取消</button>
        <button type="button" class="btn btn--danger-solid" :disabled="deleting" @click="confirmDelete">
          {{ deleting ? '删除中…' : '删除记录' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped>
.training-record-stat-strip {
  margin-bottom: 22px;
}

.training-record-card {
  margin-top: 16px;
}

.task-cell {
  display: grid;
  gap: 2px;
}

.task-cell strong {
  color: var(--text);
  font-size: 11.5px;
  font-weight: 600;
}

.task-cell span {
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 8.5px;
}
</style>
