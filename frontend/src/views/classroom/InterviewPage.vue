<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import ImmersiveLayout from '../../layouts/ImmersiveLayout.vue'
import AppIcon from '../../components/common/AppIcon.vue'
import CameraPreview from '../../components/classroom/CameraPreview.vue'
import DialoguePanel from '../../components/classroom/DialoguePanel.vue'
import InterviewTimer from '../../components/classroom/InterviewTimer.vue'
import QuestionPanel from '../../components/classroom/QuestionPanel.vue'
import RecordingStatus from '../../components/classroom/RecordingStatus.vue'
import WsStatus from '../../components/classroom/WsStatus.vue'
import { recordingsApi } from '../../api/recordings'
import { cancelSession, getSession } from '../../api/sessions'
import { fetchWsTicket } from '../../api/wsTicket'
import type { ClientCommandType, EventPayload } from '../../types/event'
import type { StreamType } from '../../types/recording'
import type { ServerEvent, SessionStatus, SessionView } from '../../types/session'
import { classroomReducer, createInitialClassroomState } from '../../utils/classroomReducer'
import type { ClassroomState } from '../../utils/classroomReducer'
import { acquireMedia, createRecorder, STREAM_MIME } from '../../utils/media'
import type { AcquiredMedia } from '../../utils/media'
import { messageOf } from '../../utils/message'
import { formatClock } from '../../utils/replayFormat'
import { PcmCapture } from '../../utils/pcmCapture'
import { PerceptionClient } from '../../utils/perceptionClient'
import type { PerceptionMessage } from '../../utils/perceptionClient'
import { RecorderUploader } from '../../utils/recorderUploader'
import type { UploadProgress } from '../../utils/recorderUploader'
import { createWsClient, WS_GRACE_MS } from '../../utils/wsClient'
import type { WsClient, WsStatus as WsConnectionStatus } from '../../utils/wsClient'
import { createLogger } from '../../utils/logger'
// 共享课堂样式通过脚本导入，避免同一 CSS 被多个 SFC 以不同 style 索引引用时
// 触发 vite:vue 的 src style 描述符缓存冲突。
import '../../styles/pages/classroom.css'

const log = createLogger('classroom')

/**
 * Structured interview room (05C §6-§7, 05B §3, 09 §6.5).
 *
 * Flow: load the session, show an explicit start gate, then acquire camera +
 * microphone only (the server rejects a screen stream for interviews), create
 * one recorder/uploader per stream, connect the control channel and report
 * `recording.ready` with the two streams on the first snapshot. Multipart
 * uploads start only after
 * `recording.ready_ack.ok`; `session.start` follows once they are running.
 *
 * Question text, order/total and the total remaining time come exclusively
 * from the reducer (snapshot / `interview.*` events / `session.time_tick`).
 * There is no local business countdown, no virtual-student grid, no discipline
 * UI and no answer points: examiner text and all privileged data stay on the
 * server.
 */

const STREAM_ORDER: readonly StreamType[] = ['camera', 'audio']
const END_CONFIRM_TIMEOUT_MS = 10_000

const WS_FAILURE_MESSAGES: Record<'recording_lost' | 'reconnect_timeout' | 'connect_failed', string> = {
  recording_lost: '录制已中断，无法重连。',
  reconnect_timeout: '连接重连超时，本次面试已中断。',
  connect_failed: '无法连接面试服务，请检查网络后重试。',
}

const route = useRoute()
const router = useRouter()

const sessionId = computed(() => String(route.params.sessionId ?? ''))
const reviewPath = computed(() => `/student/sessions/${sessionId.value}/review`)

const session = ref<SessionView | null>(null)
const room = ref<ClassroomState>(createInitialClassroomState())
const wsStatus = ref<WsConnectionStatus | null>(null)
const media = shallowRef<AcquiredMedia | null>(null)
const progress = ref<Partial<Record<StreamType, UploadProgress>>>({})
const loadError = ref('')
const failure = ref<string | null>(null)
const endError = ref<string | null>(null)
const ending = ref(false)
/** Loaded an `in_progress` session: no local recorders exist for it. */
const resumeLostMode = ref(false)
/** `preparing` session loaded: wait for an explicit start click before capture. */
const gateVisible = ref(false)
const roomStarting = ref(false)
/** Recorders are running: guard unload / route changes until they stop. */
const recordersActive = ref(false)

const uploaders = new Map<StreamType, RecorderUploader>()
const liveAsrText = ref('')
const dialogueRefreshToken = ref(0)
let perceptionClient: PerceptionClient | null = null
let pcmCapture: PcmCapture | null = null
let perceptionStarted = false
let ws: WsClient | null = null
let disposed = false
let recordingLost = false
let readySent = false
let resumeSent = false
let startRequested = false
let startAttempted = false
let sessionPreparing = false
let cancelRequested = false
let endCommandPending = false
let finishStarted = false
/** Normal end: uploads continue after the stage unmounts; ReviewPage polls them. */
let handoffUploads = false
let endWatchdog: ReturnType<typeof setTimeout> | null = null
let uploadsPromise: Promise<boolean> | null = null
let connectionWaiter: ((connected: boolean) => void) | null = null
let connectionTimeout: ReturnType<typeof setTimeout> | null = null

const title = computed(() => {
  const topic = room.value.publicConfig.topic
  return typeof topic === 'string' && topic.trim() ? topic : '结构化面试'
})

const question = computed(() => room.value.interview.current)
const remainingMs = computed(() => room.value.interview.remainingMs)
const controlsFailed = computed(
  () => failure.value !== null || loadError.value !== '' || resumeLostMode.value,
)
const baseDisabled = computed(
  () => controlsFailed.value || ending.value || room.value.status !== 'in_progress',
)

const questionDots = computed(() => {
  const total = question.value?.total ?? 0
  return Array.from({ length: Math.max(0, total) }, (_, index) => index + 1)
})
const flowItems = computed(() => {
  const current = question.value
  if (!current) {
    return []
  }
  return Array.from({ length: current.total }, (_, index) => {
    const order = index + 1
    return {
      order,
      label: `题目 ${order}`,
      active: order === current.order,
      done: order < current.order,
    }
  })
})
const remainingLabel = computed(() => formatClock(remainingMs.value ?? 0))
/** The last question (order === total) has no successor. */
const nextDisabled = computed(() => {
  const current = question.value
  return baseDisabled.value || !current || current.order >= current.total
})

function isTerminal(status: SessionStatus): boolean {
  return status === 'ended'
    || status === 'reviewing'
    || status === 'submitted'
    || status === 'selected'
    || status === 'evaluated'
}

function addRecorder(type: StreamType, stream: MediaStream, offsetBaseMs: number): void {
  const recorder = createRecorder(stream, STREAM_MIME[type])
  const uploader = new RecorderUploader(recordingsApi, sessionId.value, type, recorder, {
    offsetBaseMs,
    onProgress: (next) => {
      progress.value = { ...progress.value, [type]: next }
    },
    onError: (error) => {
      handleRecordingFailure(messageOf(error, '录制失败，请检查设备后重试。'))
    },
  })
  uploaders.set(type, uploader)
}

function prepareRecorders(): void {
  const acquired = media.value
  if (!acquired) {
    throw new Error('媒体流未就绪')
  }
  // Interviews record camera + microphone only; a screen stream is never
  // acquired for this mode and must not be reported to the server.
  const offsetBaseMs = Date.now()
  addRecorder('camera', acquired.camera, offsetBaseMs)
  addRecorder('audio', acquired.audio, offsetBaseMs)
  setRecordersActive(true)
}

function setRecordersActive(active: boolean): void {
  if (recordersActive.value === active) {
    return
  }
  recordersActive.value = active
  if (active) {
    window.addEventListener('beforeunload', handleBeforeUnload)
  } else {
    window.removeEventListener('beforeunload', handleBeforeUnload)
  }
}

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  event.preventDefault()
  event.returnValue = ''
}

/**
 * A `preparing` session that never reached `session.start` would keep blocking
 * new attempts, so every pre-start exit path (failure, navigation, unmount)
 * cancels it best-effort. Once `session.start` has been sent the server owns
 * the lifecycle and cancellation would be destructive.
 */
function cancelPreparingSession(): void {
  if (!sessionPreparing || startAttempted || cancelRequested) {
    return
  }
  cancelRequested = true
  const targetId = session.value?.session_id ?? sessionId.value
  try {
    void Promise.resolve(cancelSession(targetId)).catch(() => undefined)
  } catch {
    // Best effort: the page is already leaving or showing a failure.
  }
}

onBeforeRouteLeave(async () => {
  if (!recordersActive.value) {
    return true
  }
  try {
    await ElMessageBox.confirm(
      '录制正在进行，离开将中断本次面试且当前录制会丢失，确定离开吗？',
      '离开确认',
      {
        confirmButtonText: '离开',
        cancelButtonText: '继续面试',
        type: 'warning',
      },
    )
    return true
  } catch {
    return false
  }
})

async function startUploaders(): Promise<void> {
  const results = await Promise.allSettled(
    [...uploaders.values()].map((uploader) => uploader.start()),
  )
  const rejected = results.find(
    (result): result is PromiseRejectedResult => result.status === 'rejected',
  )
  if (rejected) {
    throw rejected.reason
  }
}

function streamStatuses(): Array<{ stream_type: StreamType; status: 'ready' | 'unavailable' }> {
  // Recorders are created (and already recording) before `recording.ready`;
  // uploaders only start after the backend acknowledges the stream report.
  return STREAM_ORDER.map((type) => ({
    stream_type: type,
    status: uploaders.has(type) ? 'ready' : 'unavailable',
  }))
}

function sendCommand(type: ClientCommandType, payload: EventPayload = {}): boolean {
  if (room.value.lastError) {
    room.value = { ...room.value, lastError: null }
  }
  return ws?.send(type, payload) ?? false
}

async function beginRecordingStart(): Promise<void> {
  if (startRequested) {
    return
  }
  startRequested = true
  try {
    await startUploaders()
  } catch (error) {
    handleRecordingFailure(messageOf(error, '录制启动失败，请检查设备后重试。'))
    return
  }
  if (disposed) {
    for (const uploader of uploaders.values()) {
      void uploader.abort()
    }
    media.value?.stop()
    return
  }
  if (failure.value) {
    return
  }

  if (sendCommand('session.start')) {
    markStartAttempted()
    return
  }

  // The control channel may have dropped while multipart uploads were
  // starting. Wait inside the reconnect grace and retry once before failing.
  const connected = await waitForConnection(WS_GRACE_MS)
  if (disposed) {
    for (const uploader of uploaders.values()) {
      void uploader.abort()
    }
    media.value?.stop()
    return
  }
  if (failure.value) {
    return
  }
  if (connected && sendCommand('session.start')) {
    markStartAttempted()
    return
  }
  handleRecordingFailure('无法开始面试：与面试服务的连接已断开。')
}

function markStartAttempted(): void {
  startAttempted = true
  sessionPreparing = false
}

function handleSnapshot(): void {
  if (readySent || room.value.status !== 'preparing' || uploaders.size === 0) {
    return
  }
  readySent = true
  sendCommand('recording.ready', { streams: streamStatuses() })
}

function clearEndWatchdog(): void {
  if (endWatchdog !== null) {
    clearTimeout(endWatchdog)
    endWatchdog = null
  }
}

function armEndWatchdog(): void {
  clearEndWatchdog()
  endWatchdog = setTimeout(() => {
    endWatchdog = null
    if (disposed || finishStarted) {
      return
    }
    endCommandPending = false
    endError.value =
      '结束面试超时：服务器未确认结束，录制已停止并继续上传，请检查网络后重试。'
    ending.value = false
    media.value?.stop()
  }, END_CONFIRM_TIMEOUT_MS)
}

/** Starts the single upload-and-navigate finish flow once the interview ends. */
function ensureFinish(): void {
  if (finishStarted) {
    return
  }
  finishStarted = true
  clearEndWatchdog()
  settleConnectionWait(false)
  endCommandPending = false
  endError.value = null
  ending.value = true
  finishAndOpenReview(stopAllUploaders())
}

function startPerception(): void {
  if (perceptionStarted || ending.value || failure.value || !media.value || !sessionId.value) {
    return
  }
  perceptionStarted = true
  perceptionClient = new PerceptionClient({
    sessionId: sessionId.value,
    ticketProvider: () => fetchWsTicket(sessionId.value),
    onMessage: handlePerceptionMessage,
  })
  void perceptionClient.connect()
  pcmCapture = new PcmCapture({
    onChunk: (chunk) => {
      perceptionClient?.sendAudio(chunk)
    },
    onError: (error) => {
      log.warn('microphone_perception_failed', { error })
    },
  })
  void pcmCapture.start(media.value.audio)
}

async function stopPerception(): Promise<void> {
  pcmCapture?.stop()
  pcmCapture = null
  if (perceptionClient) {
    await perceptionClient.stop()
    perceptionClient = null
  }
  perceptionStarted = false
  liveAsrText.value = ''
}

function handlePerceptionMessage(message: PerceptionMessage): void {
  if (message.type === 'asr.partial') {
    liveAsrText.value = message.text
    return
  }
  if (message.type === 'asr.final') {
    liveAsrText.value = ''
    dialogueRefreshToken.value += 1
    return
  }
  if (message.type === 'error') {
    log.warn('perception_error', { code: message.code, message: message.message })
  }
}

function handleServerEvent(event: ServerEvent): void {
  room.value = classroomReducer(room.value, event)
  if (room.value.status === 'in_progress') {
    startPerception()
  }
  if (event.type === 'interview.question_shown' || event.type === 'interview.ended') {
    dialogueRefreshToken.value += 1
  }
  if (room.value.status !== null && room.value.status !== 'preparing') {
    // The server owns the session now (started/terminal); never cancel it.
    sessionPreparing = false
  }

  switch (event.type) {
    case 'session.snapshot':
      handleSnapshot()
      return

    case 'recording.ready_ack':
      if (event.payload.ok === true) {
        void beginRecordingStart()
      } else {
        handleRecordingFailure('录制流未全部就绪，无法开始面试。')
      }
      return

    case 'interview.ended':
      // The server emits `interview.ended` immediately before `session.ended`;
      // either one is terminal for the room, so the finish flow starts here
      // without waiting for the follow-up event.
      stopPerception()
      ensureFinish()
      return

    case 'session.ended':
      stopPerception()
      ws?.close()
      ensureFinish()
      return

    case 'session.failed': {
      // A failed session is terminal; release the end flow as well so an
      // in-flight “结束面试” cannot wait forever.
      stopPerception()
      endCommandPending = false
      clearEndWatchdog()
      const code =
        typeof event.payload.error_code === 'string' ? `（${event.payload.error_code}）` : ''
      handleRecordingFailure(`会话失败${code}，本次面试无法继续。`)
      return
    }

    case 'error': {
      // The reducer stores the server error for the visible banner. While an
      // end command is pending, the same error terminates the end flow so the
      // page cannot stay stuck on “结束中…”.
      if (endCommandPending) {
        endCommandPending = false
        clearEndWatchdog()
        const code = typeof event.payload.code === 'string' ? event.payload.code : 'ERROR'
        const message =
          typeof event.payload.message === 'string' ? event.payload.message : '指令执行失败'
        endError.value = `结束面试失败（${code}）：${message}`
        ending.value = false
        media.value?.stop()
      }
      return
    }

    default:
  }
}

function settleConnectionWait(connected: boolean): void {
  if (connectionTimeout !== null) {
    clearTimeout(connectionTimeout)
    connectionTimeout = null
  }
  const waiter = connectionWaiter
  connectionWaiter = null
  waiter?.(connected)
}

/**
 * Resolves once the control channel can send commands, bounded by the 30 s
 * reconnect grace. Returns immediately when already connected or failed.
 */
function waitForConnection(timeoutMs: number): Promise<boolean> {
  const current = wsStatus.value?.status
  if (current === 'connected') {
    return Promise.resolve(true)
  }
  if (current === 'failed') {
    return Promise.resolve(false)
  }
  settleConnectionWait(false)
  return new Promise<boolean>((resolve) => {
    connectionWaiter = resolve
    connectionTimeout = setTimeout(() => {
      connectionWaiter = null
      connectionTimeout = null
      resolve(false)
    }, timeoutMs)
  })
}

function handleConnectionStatus(status: WsConnectionStatus): void {
  wsStatus.value = status
  if (status.status === 'failed') {
    settleConnectionWait(false)
    handleRecordingFailure(WS_FAILURE_MESSAGES[status.reason])
    return
  }
  if (status.status !== 'connected') {
    return
  }
  // A fresh page load cannot own the previous page's recorders: report the
  // recording as lost so the server fails the session instead of accepting a
  // half-resumed session (05A §8, brief: refresh => recording_state=lost).
  if (resumeLostMode.value && !resumeSent) {
    resumeSent = true
    ws?.resume()
  }
  // Resolve after the ws client has sent its own `session.resume` for a
  // reconnect, so an end command is never ordered before it.
  queueMicrotask(() => settleConnectionWait(true))
}

function handleRecordingFailure(message: string): void {
  if (failure.value) {
    return
  }
  failure.value = message
  recordingLost = true
  stopPerception()
  ending.value = false
  endCommandPending = false
  clearEndWatchdog()
  settleConnectionWait(false)
  cancelPreparingSession()
  setRecordersActive(false)
  for (const uploader of uploaders.values()) {
    void uploader.abort()
  }
  media.value?.stop()
  ws?.close()
}

function stopAllUploaders(): Promise<boolean> {
  setRecordersActive(false)
  if (!uploadsPromise) {
    uploadsPromise = (async () => {
      const results = await Promise.allSettled(
        [...uploaders.values()].map((uploader) => uploader.stop()),
      )
      const rejected = results.find(
        (result): result is PromiseRejectedResult => result.status === 'rejected',
      )
      if (rejected) {
        // Same cleanup as a live recording failure: abort the remaining
        // uploads, stop the tracks and close the control channel.
        handleRecordingFailure(messageOf(rejected.reason, '录制上传失败，请重试。'))
        return false
      }
      return true
    })()
  }
  return uploadsPromise
}

function finishAndOpenReview(stopPromise: Promise<boolean>): void {
  // Start the final upload but do not wait for it here: ReviewPage polls the
  // server and shows per-stream progress while the uploader keeps running.
  handoffUploads = true
  media.value?.stop()
  void stopPromise.catch(() => undefined)
  void router.push(reviewPath.value)
}

async function endInterview(): Promise<void> {
  if (ending.value || failure.value || room.value.status !== 'in_progress') {
    return
  }
  ending.value = true
  endError.value = null

  // Drain the final ASR segment while the session is still in progress, then
  // stop the recorders and ask the server to end; the final media parts keep
  // uploading over REST while the control channel delivers `interview.ended`
  // and `session.ended`.
  await stopPerception()
  stopAllUploaders()

  // A reconnect may be in progress: wait inside the 30 s grace instead of
  // aborting the recording data. The uploads keep running meanwhile.
  const connected = await waitForConnection(WS_GRACE_MS)
  if (disposed) {
    return
  }
  if (finishStarted || room.value.status !== 'in_progress') {
    // A terminal event already arrived and the finish flow owns the rest.
    return
  }
  if (failure.value) {
    ending.value = false
    return
  }
  if (!connected) {
    endError.value =
      '无法连接面试服务，结束指令未发送；录制已停止并继续上传，请恢复网络后重试。'
    ending.value = false
    media.value?.stop()
    return
  }

  if (!sendCommand('interview.end')) {
    endError.value = '结束指令发送失败；录制已停止并继续上传，请重试。'
    ending.value = false
    media.value?.stop()
    return
  }
  endCommandPending = true
  armEndWatchdog()
}

function nextQuestion(): void {
  if (nextDisabled.value) {
    return
  }
  sendCommand('interview.next_question')
}

async function confirmExit(): Promise<void> {
  if (ending.value) {
    return
  }
  if (failure.value || endError.value || room.value.status !== 'in_progress') {
    await router.push('/student/tasks')
    return
  }
  try {
    await ElMessageBox.confirm('结束本次面试并上传录制吗？', '结束面试', {
      confirmButtonText: '结束并上传',
      cancelButtonText: '继续面试',
      type: 'warning',
    })
  } catch {
    return
  }
  await endInterview()
}

function handleBack(): void {
  void confirmExit()
}

function connectControlChannel(): void {
  ws = createWsClient({
    sessionId: sessionId.value,
    ticketProvider: () => fetchWsTicket(sessionId.value),
    onEvent: handleServerEvent,
    onStatus: handleConnectionStatus,
    recordingState: () => (recordingLost || resumeLostMode.value ? 'lost' : 'active'),
  })
  void ws.connect()
}

/**
 * Entry point from the start gate. The click is the user gesture browsers
 * require before media capture; nothing is acquired on mount.
 */
async function startRoom(): Promise<void> {
  if (!gateVisible.value || roomStarting.value || !session.value) {
    return
  }
  roomStarting.value = true
  gateVisible.value = false

  try {
    // Interview sessions require camera + microphone only; `acquireMedia`
    // never requests screen sharing for this mode.
    media.value = await acquireMedia('interview')
  } catch (error) {
    failure.value = messageOf(error, '无法获取摄像头或麦克风，请检查设备权限后重试。')
    cancelPreparingSession()
    return
  }
  if (disposed) {
    media.value?.stop()
    media.value = null
    return
  }

  try {
    prepareRecorders()
  } catch (error) {
    handleRecordingFailure(messageOf(error, '录制启动失败，请检查设备后重试。'))
    return
  }
  if (disposed || failure.value) {
    return
  }

  connectControlChannel()
}

async function init(): Promise<void> {
  if (!sessionId.value) {
    loadError.value = '缺少会话 ID。'
    return
  }

  try {
    session.value = await getSession(sessionId.value)
  } catch (error) {
    loadError.value = messageOf(error, '会话加载失败，请重试。')
    return
  }
  if (disposed) {
    // The page was left while the session was still loading: a `preparing`
    // session would otherwise block the next attempt.
    if (session.value.status === 'preparing') {
      sessionPreparing = true
      cancelPreparingSession()
    }
    return
  }

  if (isTerminal(session.value.status)) {
    // `session.ended` normally navigates here; a refresh on an already ended
    // session goes straight to the review room.
    await router.replace(reviewPath.value)
    return
  }
  if (session.value.status === 'failed' || session.value.status === 'cancelled') {
    failure.value = '该会话已结束，无法继续面试。'
    return
  }

  if (session.value.status === 'in_progress') {
    // A page reload cannot own the recorders of the previous page. Do not
    // capture media or create uploaders; connect and report the lost recording
    // so the server decides the terminal state.
    resumeLostMode.value = true
    connectControlChannel()
    return
  }

  // `preparing`: wait for the user gesture before requesting media.
  sessionPreparing = true
  gateVisible.value = true
}

onMounted(() => {
  handoffUploads = false
  void init()
})

onBeforeUnmount(() => {
  disposed = true
  stopPerception()
  cancelPreparingSession()
  setRecordersActive(false)
  clearEndWatchdog()
  settleConnectionWait(false)
  ws?.close()
  media.value?.stop()
  if (!handoffUploads) {
    for (const uploader of uploaders.values()) {
      void uploader.abort()
    }
  }
})
</script>

<template>
  <ImmersiveLayout
    :title="title"
    :subtitle="''"
    :exit-label="'结束面试'"
    :exit-confirm="false"
    @back="handleBack"
    @exit="confirmExit"
  >
    <template #status>
      <span class="stage-meta__item">
        第 {{ question?.order ?? '—' }} / {{ question?.total ?? '—' }} 题
      </span>
      <WsStatus :status="wsStatus" />
      <RecordingStatus :streams="progress" :stream-types="STREAM_ORDER" />
      <span class="stage-meta__item mono">{{ remainingLabel }}</span>
    </template>

    <div class="interview-page">
      <div
        v-if="loadError || failure || endError || (room.lastError && !endError)"
        class="interview-page__alerts"
      >
        <div v-if="loadError" class="alert alert--danger" role="alert" data-testid="interview-load-error">
          <AppIcon name="alert-triangle" />
          <div><div class="alert__title">{{ loadError }}</div></div>
        </div>
        <div v-if="failure" class="alert alert--danger" role="alert" data-testid="interview-failure">
          <AppIcon name="alert-triangle" />
          <div><div class="alert__title">录制或会话失败</div><span>{{ failure }}</span></div>
        </div>
        <div v-if="endError" class="alert alert--warning" role="alert" data-testid="interview-end-error">
          <AppIcon name="alert-triangle" />
          <div><div class="alert__title">结束面试未完成</div><span>{{ endError }}</span></div>
        </div>
        <div
          v-if="room.lastError && !endError"
          class="alert alert--danger"
          role="alert"
          data-testid="interview-command-error"
        >
          <AppIcon name="alert-triangle" />
          <div>
            <div class="alert__title">指令失败（{{ room.lastError.code }}）</div>
            <span>{{ room.lastError.message }}</span>
          </div>
        </div>
      </div>

      <section v-if="gateVisible" class="stage-gate" data-testid="interview-gate">
        <div class="stage-gate__panel stage-panel">
          <div class="stage-gate__body">
            <p class="eyebrow">READY / 开始面试</p>
            <h1>准备进入面试</h1>
            <p>本次面试需要录制摄像头和麦克风两路媒体。点击“开始面试”后，浏览器会请求摄像头与麦克风权限，请允许后进入面试。</p>
            <p>录制一旦开始，请勿刷新或关闭页面，否则本次录制将丢失。</p>
            <div class="stage-gate__checks">
              <span class="check-item"><AppIcon name="check-circle" />摄像头</span>
              <span class="check-item"><AppIcon name="check-circle" />麦克风</span>
              <span class="check-item"><AppIcon name="check-circle" />两路录制</span>
            </div>
            <button
              type="button"
              class="btn btn--primary btn--lg"
              data-testid="start-interview"
              :aria-busy="roomStarting"
              :disabled="roomStarting"
              @click="startRoom"
            >
              <AppIcon name="play" />{{ roomStarting ? '正在准备…' : '开始面试' }}
            </button>
          </div>
        </div>
      </section>

      <div v-else class="stage-main stage-main--interview">
        <div class="interview-workspace">
          <section class="interview-camera" aria-label="面试摄像头主画面">
            <CameraPreview :stream="media?.camera ?? null" label="摄像头 · 主画面" />
            <span class="interview-camera__label"><AppIcon name="camera" />摄像头 · 主画面</span>
            <span v-if="recordersActive" class="interview-camera__rec">REC</span>
            <span class="interview-camera__hint">请正视摄像头，保持上半身可见</span>
          </section>

          <section class="interview-transcript">
            <div class="interview-transcript__head">
              <span>实时转写 · 仅本人可见</span>
              <span v-if="liveAsrText" class="interview-transcript__live">识别中</span>
              <span v-else class="interview-transcript__live">等待发言</span>
            </div>
            <p class="interview-transcript__text">
              {{ liveAsrText || '开始作答后，实时转写会显示在这里；只有本人与课程老师组可见。' }}
            </p>
          </section>

          <footer class="stage-dock interview-dock" role="toolbar" aria-label="面试控制">
            <div class="stage-dock__group">
              <span class="device-pill device-pill--ok"><AppIcon name="mic" /><span class="mic-level" aria-hidden="true"><i></i><i></i><i></i><i></i><i></i></span></span>
              <span class="device-pill device-pill--ok"><AppIcon name="camera" />摄像头正常</span>
              <span class="device-pill device-pill--ok"><AppIcon name="wifi" />网络稳定</span>
            </div>
            <span class="stage-dock__selected">
              剩余 <strong>{{ remainingLabel }}</strong>
            </span>
            <div class="stage-dock__status">
              <button
                type="button"
                class="btn btn--secondary btn--sm"
                data-testid="next-question"
                :disabled="nextDisabled"
                @click="nextQuestion"
              >
                <AppIcon name="skip-forward" />下一题
              </button>
              <button
                type="button"
                class="btn btn--danger btn--sm"
                data-testid="end-interview"
                :disabled="baseDisabled"
                @click="endInterview"
              >
                {{ ending ? '结束中…' : '结束面试' }}
              </button>
            </div>
          </footer>
        </div>

        <aside class="stage-aside interview-aside-scroll">
          <section class="question-card">
            <div class="question-card__head">
              <strong>{{ question ? `第 ${question.order} 题` : '面试题目' }}</strong>
              <div class="question-dots">
                <span
                  v-for="dot in questionDots"
                  :key="dot"
                  class="question-dot"
                  :class="{ 'is-active': dot === question?.order }"
                ></span>
              </div>
            </div>
            <QuestionPanel :question="question" />
            <div class="question-card__foot">
              <InterviewTimer :remaining-ms="remainingMs" />
              <div class="device-strip">
                <span><AppIcon name="check-circle" />摄像头</span>
                <span><AppIcon name="check-circle" />麦克风</span>
                <span><AppIcon name="check-circle" />网络</span>
              </div>
            </div>
          </section>

          <section class="interview-flow">
            <div class="interview-flow__head">
              <span>面试流程</span>
              <span>{{ question?.total ?? 0 }} 题</span>
            </div>
            <div class="interview-flow__list">
              <div
                v-for="item in flowItems"
                :key="item.order"
                class="interview-flow__item"
                :class="{ 'is-active': item.active, 'is-done': item.done }"
              >
                <span class="interview-flow__num">{{ item.order }}</span>
                <span>{{ item.label }} · {{ item.active ? '作答中' : item.done ? '已完成' : '待开始' }}</span>
              </div>
              <div v-if="flowItems.length === 0" class="field-hint">等待题目加载…</div>
            </div>
          </section>

          <section class="stage-panel interview-dialogue-panel">
            <DialoguePanel
              :session-id="sessionId"
              :students="room.students"
              :live-text="liveAsrText"
              :refresh-token="dialogueRefreshToken"
            />
          </section>

          <p v-if="ending" class="interview-page__ending" data-testid="interview-ending">
            正在进入回看与提交…
          </p>
        </aside>
      </div>
    </div>
  </ImmersiveLayout>
</template>

<style src="../../styles/pages/interview.css"></style>

<style scoped>
.interview-page {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
}

.interview-page__alerts {
  display: grid;
  flex: none;
  gap: 8px;
  padding: 10px 12px 0;
}

.interview-aside-scroll {
  overflow-y: auto;
}

.interview-dialogue-panel {
  padding: 12px 14px;
}

.interview-page__ending {
  margin: 0;
  padding: 6px 12px;
  border-radius: var(--r-pill);
  background: rgba(7, 16, 14, 0.86);
  color: var(--stage-muted);
  font-size: 10.5px;
  text-align: center;
}

.stage-gate {
  display: flex;
  min-height: 0;
  flex: 1;
  align-items: center;
  justify-content: center;
  padding: 24px;
}

.stage-gate__panel {
  width: min(620px, 100%);
}

.stage-gate__body {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 12px;
  padding: 30px;
}

.stage-gate__body h1 {
  margin: 0;
  color: var(--stage-text);
  font-size: 28px;
}

.stage-gate__body p {
  margin: 0;
  color: var(--stage-muted);
  font-size: 11.5px;
  line-height: 1.7;
}

.stage-gate__checks {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 18px;
  margin: 4px 0 8px;
}
</style>
