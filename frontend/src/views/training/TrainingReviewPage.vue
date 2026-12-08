<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import ImmersiveLayout from '../../layouts/ImmersiveLayout.vue'
import AppIcon from '../../components/common/AppIcon.vue'
import ReplayPage from '../replay/ReplayPage.vue'
import { ApiError } from '../../types/api'
import { getTrainingSession, selectTrainingRecord } from './api'
import { formatDuration, levelLabel } from './format'
import type { TrainingSessionView } from './types'

/** Review / select (08 §12.6); at most three active records per template or free group. */

const route = useRoute()
const router = useRouter()
const sessionId = computed(() => String(route.params.sessionId ?? ''))

const session = ref<TrainingSessionView | null>(null)
const loading = ref(true)
const busy = ref(false)
const errorMessage = ref('')

const selectable = computed(() =>
  session.value?.status === 'ended' || session.value?.status === 'reviewing',
)

async function load(): Promise<void> {
  try {
    session.value = await getTrainingSession(sessionId.value)
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '训练回看加载失败。'
  } finally {
    loading.value = false
  }
}

async function keepTraining(): Promise<void> {
  busy.value = true
  errorMessage.value = ''
  try {
    await ElMessageBox.confirm(
      '保留这次训练会生成评测记录。每个模板 / 自由训练最多保留 3 条，超出将删除最旧记录。',
      '保留这次训练',
      { confirmButtonText: '保留', cancelButtonText: '取消', type: 'warning' },
    )
    const selection = await selectTrainingRecord(sessionId.value)
    if (selection.deleted_record_id) {
      ElMessage.info('已自动清理最旧的一条训练记录。')
    }
    await router.push(`/student/training/records/${selection.record.record_id}`)
  } catch (error) {
    if (error === 'cancel' || error === 'close') {
      return
    }
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '保留训练失败，请重试。'
  } finally {
    busy.value = false
  }
}

async function discard(): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '本次训练将不生成记录，临时录像按课堂临时录像规则清理。',
      '删除本次',
      { confirmButtonText: '删除本次', cancelButtonText: '取消', type: 'warning' },
    )
    ElMessage.info('本次训练未保留。')
    await router.push('/student/training')
  } catch {
    // User cancelled the confirmation.
  }
}

function backHome(): void {
  void router.push('/student/training')
}

onMounted(load)
</script>

<template>
  <ImmersiveLayout
    title="训练回看"
    :subtitle="session ? `${levelLabel(session.training_level)} · ${session.public_config.topic ?? ''}` : ''"
    :exit-label="'返回训练'"
    :exit-confirm="false"
    @exit="backHome"
  >
    <template #status>
      <span v-if="session" class="badge" :class="selectable ? 'badge--warning' : 'badge--outline'">
        {{ selectable ? '本次训练尚未保留' : session.status }}
      </span>
    </template>

    <div class="review-page training-review-page">
      <div v-if="errorMessage" class="alert alert--danger" role="alert">
        <AppIcon name="alert-triangle" />
        <div><div class="alert__title">{{ errorMessage }}</div></div>
      </div>

      <p v-if="loading" class="field-hint">加载中…</p>

      <div v-else-if="session" class="stage-main">
        <div class="review-workspace">
          <ReplayPage :session-id="sessionId" />
        </div>

        <aside class="stage-aside">
          <div class="aside-scroll">
            <section class="submit-card">
              <div class="submit-card__head">
                <strong>保留这次训练</strong>
                <span class="badge" :class="selectable ? 'badge--warning' : 'badge--outline'">
                  {{ selectable ? '待选择' : '已处理' }}
                </span>
              </div>
              <div class="submit-card__body">
                <p class="submit-note">
                  每个模板 / 自由训练最多保留 3 条，超出将删除最旧记录。
                  保留后会生成评测记录；删除本次则不生成记录。
                </p>
              </div>
              <div class="submit-card__foot">
                <button
                  type="button"
                  class="btn btn--danger btn--block"
                  :disabled="busy || !selectable"
                  @click="discard"
                >
                  删除本次
                </button>
                <button
                  type="button"
                  class="btn btn--primary btn--block training-keep"
                  :aria-busy="busy"
                  :disabled="busy || !selectable"
                  @click="keepTraining"
                >
                  <AppIcon name="check" />{{ busy ? '处理中…' : '保留这次训练' }}
                </button>
              </div>
            </section>

            <section class="side-card training-review-meta">
              <div class="card-head">
                <div class="card-head__main">
                  <h2 class="card-title">本次训练</h2>
                  <p class="card-sub">仅本人可见</p>
                </div>
              </div>
              <div class="card-body">
                <div class="start-row"><dt>档位</dt><dd>{{ levelLabel(session.training_level) }}</dd></div>
                <div class="start-row"><dt>最长时长</dt><dd>{{ formatDuration(session.max_duration_ms) }}</dd></div>
                <div class="start-row"><dt>状态</dt><dd>{{ session.status }}</dd></div>
              </div>
            </section>
          </div>
        </aside>
      </div>
    </div>
  </ImmersiveLayout>
</template>

<style src="../../styles/pages/review.css"></style>

<style scoped>
.training-review-page {
  gap: 10px;
  padding: 12px;
}

.training-keep {
  margin-top: 7px;
}

.training-review-meta {
  margin-top: 12px;
  background: var(--stage-1);
  border-color: var(--stage-line);
}

.training-review-meta .card-title,
.training-review-meta .start-row dd {
  color: var(--stage-text);
}

.training-review-meta .card-sub,
.training-review-meta .start-row dt {
  color: var(--stage-muted);
}

.start-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 0;
  border-bottom: 1px solid var(--stage-line);
  font-size: 10px;
}

.start-row:last-child {
  border-bottom: 0;
}

.start-row dt {
  margin: 0;
}

.start-row dd {
  margin: 0;
  font-family: var(--font-mono);
  font-size: 10px;
}
</style>
