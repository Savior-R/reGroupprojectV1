<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import ImmersiveLayout from '../../layouts/ImmersiveLayout.vue'
import AppIcon from '../../components/common/AppIcon.vue'
import ReplayPage from './ReplayPage.vue'
import { getRecordings, submitSession } from '../../api/replay'
import { getSession } from '../../api/sessions'
import { ApiError } from '../../types/api'
import type { RecordingStreamView, StreamType } from '../../types/recording'
import type { SessionMode, SessionStatus, SessionView } from '../../types/session'
import { messageOf } from '../../utils/message'
import { formatClock } from '../../utils/replayFormat'

/**
 * Review / submit page (05B §7.3, 09 §6.6/§10.4).
 *
 * Uploads may still be running when the room navigates here, so the page polls
 * `GET /recordings` every 2 s and only enables submission once every stream
 * required by the mode is `uploaded`. The replay manifest itself is not
 * available before that point. After a successful submit the manifest is
 * refetched (fresh presigned URLs) and the page renders a read-only replay.
 */

const POLL_INTERVAL_MS = 2_000
/** No upload progress for this long: the recording is probably dead. */
const STALL_TIMEOUT_MS = 60_000

const REQUIRED_STREAMS: Record<SessionMode, readonly StreamType[]> = {
  free: ['camera', 'screen', 'audio'],
  scenario: ['camera', 'screen', 'audio'],
  interview: ['camera', 'audio'],
}

const STREAM_NAMES: Record<StreamType, string> = {
  camera: '摄像头',
  screen: '屏幕',
  audio: '麦克风',
}

const STREAM_STATUS_LABELS: Record<RecordingStreamView['status'] | 'missing', string> = {
  missing: '等待上传',
  uploading: '上传中',
  uploaded: '已完成',
  failed: '失败',
  deleted: '已删除',
}

const SESSION_STATUS_LABELS: Record<SessionStatus, string> = {
  selected: '训练已保留',
  evaluated: '训练已评测',
  preparing: '准备中',
  in_progress: '进行中',
  ended: '已结束',
  reviewing: '待提交',
  submitted: '已提交',
  cancelled: '已取消',
  failed: '失败',
}

const MODE_LABELS: Record<SessionMode, string> = {
  free: '自由试讲',
  scenario: '情景试讲',
  interview: '结构化面试',
}

const route = useRoute()
const router = useRouter()

const sessionId = computed(() => String(route.params.sessionId ?? ''))

/** `?t={ms}` opens the replay at a report / issue timestamp. */
const initialTimeMs = computed(() => {
  const raw = route.query.t
  const value = Array.isArray(raw) ? raw[0] : raw
  const parsed = Number(value)
  return Number.isFinite(parsed) && parsed > 0 ? parsed : 0
})

const session = ref<SessionView | null>(null)
const recordings = ref<RecordingStreamView[]>([])
const loadingSession = ref(true)
const refreshingRecordings = ref(false)
const submitting = ref(false)
const submitted = ref(false)
const uploadStalled = ref(false)
const loadError = ref('')
const recordingsError = ref('')
const submitError = ref('')

const replayPageRef = ref<InstanceType<typeof ReplayPage> | null>(null)

let pollTimer: ReturnType<typeof setInterval> | null = null
let stallTimer: ReturnType<typeof setTimeout> | null = null
let lastProgressSignature = ''
let disposed = false

const requiredTypes = computed<readonly StreamType[]>(() =>
  session.value ? REQUIRED_STREAMS[session.value.mode] : [],
)

function streamOf(type: StreamType): RecordingStreamView | null {
  return recordings.value.find((row) => row.stream_type === type) ?? null
}

const streamRows = computed(() =>
  requiredTypes.value.map((type) => {
    const row = streamOf(type)
    const status = row?.status ?? 'missing'
    return {
      type,
      name: STREAM_NAMES[type],
      status,
      statusLabel: STREAM_STATUS_LABELS[status],
      row,
    }
  }),
)

const allUploaded = computed(
  () =>
    requiredTypes.value.length > 0 &&
    requiredTypes.value.every((type) => streamOf(type)?.status === 'uploaded'),
)

const anyFailed = computed(() =>
  requiredTypes.value.some((type) => {
    const status = streamOf(type)?.status
    return status === 'failed' || status === 'deleted'
  }),
)

const canSubmitStatus = computed(
  () => session.value?.status === 'ended' || session.value?.status === 'reviewing',
)

const canSubmit = computed(
  () =>
    allUploaded.value &&
    canSubmitStatus.value &&
    !submitting.value &&
    !submitted.value,
)

/** The player only mounts once a complete manifest can exist. */
const replayVisible = computed(() => submitted.value || allUploaded.value)

const taskPath = computed(() =>
  session.value?.task_id
    ? `/student/tasks/${session.value.task_id}`
    : '/student/tasks',
)

const title = computed(() =>
  session.value ? `${MODE_LABELS[session.value.mode]}回看` : '回看与提交',
)

const subtitle = computed(() => {
  if (!session.value) {
    return ''
  }
  return `${MODE_LABELS[session.value.mode]} · 第 ${session.value.attempt_no} 次尝试`
})

const statusLabel = computed(() =>
  session.value ? SESSION_STATUS_LABELS[session.value.status] : '',
)

function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) {
    return '0 B'
  }
  if (bytes < 1024) {
    return `${bytes} B`
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function stopPolling(): void {
  if (pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
  clearStallTimer()
}

function clearStallTimer(): void {
  if (stallTimer !== null) {
    clearTimeout(stallTimer)
    stallTimer = null
  }
}

function progressSignature(rows: RecordingStreamView[]): string {
  return rows
    .map(
      (row) =>
        `${row.stream_type}:${row.status}:${row.parts_uploaded}:${row.bytes_uploaded}`,
    )
    .join('|')
}

/** Re-arms the dead-upload watchdog; only actual progress resets the clock. */
function armStallTimer(): void {
  clearStallTimer()
  if (disposed || submitted.value) {
    return
  }
  stallTimer = setTimeout(() => {
    stallTimer = null
    stopPolling()
    uploadStalled.value = true
  }, STALL_TIMEOUT_MS)
}

function startPolling(): void {
  if (pollTimer !== null || disposed) {
    return
  }
  pollTimer = setInterval(() => {
    void refreshRecordings()
  }, POLL_INTERVAL_MS)
  armStallTimer()
}

async function refreshRecordings(): Promise<void> {
  if (disposed || refreshingRecordings.value) {
    return
  }
  refreshingRecordings.value = true
  recordingsError.value = ''
  try {
    const rows = await getRecordings(sessionId.value)
    if (disposed) {
      return
    }
    const signature = progressSignature(rows)
    if (signature !== lastProgressSignature) {
      lastProgressSignature = signature
      armStallTimer()
    }
    recordings.value = rows
    if (allUploaded.value || anyFailed.value) {
      stopPolling()
    }
  } catch (value) {
    if (disposed) {
      return
    }
    stopPolling()
    recordingsError.value = messageOf(value, '录制状态加载失败，请重试。')
  } finally {
    if (!disposed) {
      refreshingRecordings.value = false
    }
  }
}

async function retryRecordings(): Promise<void> {
  uploadStalled.value = false
  lastProgressSignature = ''
  await refreshRecordings()
  if (!allUploaded.value && !anyFailed.value && !recordingsError.value) {
    startPolling()
  }
}

async function init(): Promise<void> {
  if (!sessionId.value) {
    loadError.value = '缺少会话 ID。'
    loadingSession.value = false
    return
  }

  try {
    session.value = await getSession(sessionId.value)
  } catch (value) {
    loadError.value = messageOf(value, '会话加载失败，请重试。')
    loadingSession.value = false
    return
  }
  loadingSession.value = false
  if (disposed) {
    return
  }

  if (session.value.status === 'submitted') {
    submitted.value = true
    return
  }
  if (
    session.value.status === 'preparing' ||
    session.value.status === 'in_progress'
  ) {
    loadError.value = '会话尚未结束，无法进入回看。'
    return
  }
  if (session.value.status === 'failed' || session.value.status === 'cancelled') {
    loadError.value = '该会话已结束，无法回看或提交。'
    return
  }

  await refreshRecordings()
  if (!allUploaded.value && !anyFailed.value && !recordingsError.value) {
    startPolling()
  }
}

function detailStreams(details: Record<string, unknown> | undefined, key: string): string {
  const value = details?.[key]
  return Array.isArray(value) ? value.map(String).join('、') : ''
}

async function submit(): Promise<void> {
  if (!canSubmit.value) {
    return
  }
  try {
    await ElMessageBox.confirm(
      '提交后将无法修改，且其他未提交的尝试会被删除。确认提交本次录制吗？',
      '确认提交',
      {
        confirmButtonText: '确认提交',
        cancelButtonText: '取消',
        type: 'warning',
      },
    )
  } catch {
    return
  }
  if (!canSubmit.value) {
    return
  }

  submitting.value = true
  submitError.value = ''
  try {
    await submitSession(sessionId.value)
    if (disposed) {
      return
    }
    // The backend exposes no submission-detail endpoint, so the id returned
    // here is not shown; a later reload of a submitted session behaves the same.
    submitted.value = true
    stopPolling()
    if (session.value) {
      session.value = { ...session.value, status: 'submitted' }
    }
    // Presigned URLs may have expired while the student watched; reload the
    // manifest and keep both the player state and its current position.
    await replayPageRef.value?.reload({ preservePosition: true })
  } catch (value) {
    if (disposed) {
      return
    }
    if (value instanceof ApiError) {
      const missing = detailStreams(value.details, 'missing_streams')
      const invalid = detailStreams(value.details, 'invalid_streams')
      const reasons: string[] = []
      if (missing) {
        reasons.push(`缺少：${missing}`)
      }
      if (invalid) {
        reasons.push(`无效：${invalid}`)
      }
      submitError.value = reasons.length
        ? `${value.message}（${reasons.join('；')}）`
        : value.message
      if (value.status === 422) {
        // The upload states may have changed since the last poll.
        await refreshRecordings()
      }
    } else {
      submitError.value = messageOf(value, '提交失败，请重试。')
    }
  } finally {
    if (!disposed) {
      submitting.value = false
    }
  }
}

function leaveToTask(): void {
  void router.push(taskPath.value)
}

onMounted(() => {
  void init()
})

onBeforeUnmount(() => {
  disposed = true
  stopPolling()
})
</script>

<template>
  <ImmersiveLayout
    :title="title"
    :subtitle="subtitle"
    :back-to="taskPath"
    :exit-label="'返回任务'"
    :exit-confirm="false"
    @exit="leaveToTask"
  >
    <template #status>
      <span v-if="session" class="badge" :class="submitted ? 'badge--success' : 'badge--warning'" data-testid="review-status">
        {{ statusLabel }}
      </span>
      <span v-if="session" class="stage-meta__item mono">总时长 {{ session.duration_ms ? formatClock(session.duration_ms) : '—' }}</span>
    </template>

    <div class="review-page">
      <p v-if="loadingSession" class="field-hint review-page__state" data-testid="review-loading">
        加载会话中…
      </p>

      <div v-else-if="loadError" class="alert alert--danger review-page__state" role="alert" data-testid="review-load-error">
        <AppIcon name="alert-triangle" />
        <div><div class="alert__title">{{ loadError }}</div></div>
      </div>

      <div v-else-if="session" class="stage-main">
        <div class="review-workspace">
          <div v-if="recordingsError" class="alert alert--danger review-page__inline-alert" role="alert" data-testid="recordings-error">
            <AppIcon name="alert-triangle" />
            <div>
              <div class="alert__title">{{ recordingsError }}</div>
              <button type="button" class="btn btn--secondary btn--sm" data-testid="recordings-retry" @click="retryRecordings">重试</button>
            </div>
          </div>

          <div v-if="anyFailed" class="alert alert--danger review-page__inline-alert" role="alert" data-testid="recording-failed">
            <AppIcon name="alert-triangle" />
            <div><div class="alert__title">录制上传失败，本次无法提交，请选择重做。</div></div>
          </div>

          <div v-if="uploadStalled" class="alert alert--warning review-page__inline-alert" role="alert" data-testid="upload-stalled">
            <AppIcon name="alert-triangle" />
            <div>
              <div class="alert__title">录制可能已中断，请重做。</div>
              <button type="button" class="btn btn--secondary btn--sm" data-testid="upload-stalled-retry" @click="retryRecordings">重新检查</button>
            </div>
          </div>

          <div v-if="submitError" class="alert alert--danger review-page__inline-alert" role="alert" data-testid="submit-error">
            <AppIcon name="alert-triangle" />
            <div><div class="alert__title">{{ submitError }}</div></div>
          </div>

          <ReplayPage
            v-if="replayVisible"
            ref="replayPageRef"
            :session-id="sessionId"
            :initial-time-ms="initialTimeMs"
          />

          <section v-else class="stage-panel review-page__waiting">
            <div class="card-body">
              <p class="eyebrow">UPLOADING / 录制上传</p>
              <h2>正在等待录制上传完成</h2>
              <p class="field-hint">三路录制全部上传后会自动出现回放；请保持页面打开。</p>
              <p v-if="!allUploaded && !anyFailed" class="review-page__upload-hint" data-testid="upload-pending">
                正在等待录制上传完成…
              </p>
            </div>
          </section>

          <section v-if="submitted" class="submit-card review-page__readonly" data-testid="review-submitted">
            <div class="submit-card__body">
              <span class="badge badge--success">已提交</span>
              <p class="submit-note">回放为只读，提交件可在课程结束前查看。</p>
              <button type="button" class="btn btn--primary btn--sm" @click="router.push('/student/results')">
                查看成绩
              </button>
            </div>
          </section>
        </div>

        <aside class="stage-aside">
          <div class="aside-scroll">
            <section class="submit-card" data-testid="review-streams">
              <div class="submit-card__head">
                <strong>{{ submitted ? '已提交' : '提交本次试讲' }}</strong>
                <span class="badge" :class="canSubmit ? 'badge--success' : 'badge--outline'">
                  {{ submitted ? '只读' : canSubmit ? '可提交' : '等待上传' }}
                </span>
              </div>
              <div class="submit-card__body">
                <div class="stream-list">
                  <div
                    v-for="row in streamRows"
                    :key="row.type"
                    class="stream-item"
                    :data-testid="`stream-progress-${row.type}`"
                  >
                    <AppIcon :name="row.status === 'uploaded' ? 'check-circle' : row.status === 'failed' ? 'alert-triangle' : 'upload'" />
                    <div class="stream-item__main">
                      <strong>{{ row.name }}</strong>
                      <span>
                        {{ row.statusLabel }}
                        <template v-if="row.row"> · {{ row.row.parts_uploaded }} 片 / {{ formatBytes(row.row.bytes_uploaded) }}</template>
                      </span>
                    </div>
                  </div>
                </div>
                <p class="submit-note">
                  {{ submitted ? '回放为只读，不能重做；提交件可在课程结束前查看。' : allUploaded ? '录制已完成上传，可以提交；提交后回放只读，本次进入 AI 评测队列。' : '录制上传完成后可提交；提交后回放只读，本次进入 AI 评测队列。' }}
                </p>
              </div>
              <div class="submit-card__foot">
                <button
                  v-if="!submitted"
                  type="button"
                  class="btn btn--primary btn--block"
                  data-testid="submit-session"
                  :disabled="!canSubmit"
                  :aria-busy="submitting"
                  @click="submit"
                >
                  <AppIcon name="check" />{{ submitting ? '提交中…' : '提交本次试讲' }}
                </button>
                <button
                  v-if="!submitted"
                  type="button"
                  class="btn btn--ghost btn--sm btn--block review-page__redo"
                  data-testid="redo-session"
                  :disabled="submitting"
                  @click="leaveToTask"
                >
                  重做本次试讲
                </button>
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
.review-page {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
}

.review-page__state {
  margin: 12px;
}

.review-workspace {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
  gap: 10px;
}

.review-page__inline-alert {
  flex: none;
  margin: 0;
}

.review-page__waiting {
  flex: 1;
}

.review-page__upload-hint {
  margin-top: 10px;
  color: var(--stage-amber);
  font-size: 10px;
}

.review-page__readonly {
  flex: none;
}

.review-page__redo {
  margin-top: 7px;
}

.aside-scroll {
  flex: 1;
  overflow-y: auto;
}
</style>
