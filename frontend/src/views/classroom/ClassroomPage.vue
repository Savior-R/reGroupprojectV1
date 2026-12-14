<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import ImmersiveLayout from '../../layouts/ImmersiveLayout.vue'
import AppIcon from '../../components/common/AppIcon.vue'
import CameraPreview from '../../components/classroom/CameraPreview.vue'
import ClassroomControls from '../../components/classroom/ClassroomControls.vue'
import DialoguePanel from '../../components/classroom/DialoguePanel.vue'
import RecordingStatus from '../../components/classroom/RecordingStatus.vue'
import ScreenShare from '../../components/classroom/ScreenShare.vue'
import VirtualStudentGrid from '../../components/classroom/VirtualStudentGrid.vue'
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
import { ScreenSampler } from '../../utils/screenSampler'
import { createWsClient, WS_GRACE_MS } from '../../utils/wsClient'
import type { WsClient, WsStatus as WsConnectionStatus } from '../../utils/wsClient'
import { createLogger } from '../../utils/logger'

const log = createLogger('classroom')

/**
 * Classroom room (05A §6-§8, 05B §3-§4, 09 §6.5).
 *
 * Flow: load the session, show an explicit start gate (a click is the user
 * gesture Chrome/Edge require before `getDisplayMedia`), acquire
 * camera/screen/audio, create one recorder and uploader per stream, connect the
 * control channel and report `recording.ready` on the first snapshot.
 * Multipart uploads start only after `recording.ready_ack.ok`; `session.start`
 * follows once they are running. All classroom state comes from the reducer;
 * the components only emit commands.
 */

type Correctness = 'correct' | 'partial' | 'wrong'

const STREAM_ORDER: readonly StreamType[] = ['camera', 'screen', 'audio']
const END_CONFIRM_TIMEOUT_MS = 10_000

const WS_FAILURE_MESSAGES: Record<'recording_lost' | 'reconnect_timeout' | 'connect_failed', string> = {
  recording_lost: '录制已中断，无法重连。',
  reconnect_timeout: '连接重连超时，本次试讲已中断。',
  connect_failed: '无法连接课堂服务，请检查网络后重试。',
}

const route = useRoute()
const router = useRouter()

const sessionId = computed(() => String(route.params.sessionId ?? ''))

const session = ref<SessionView | null>(null)
const isTraining = computed(() => session.value?.session_type === 'training')
const reviewPath = computed(() =>
  isTraining.value
    ? `/student/training/sessions/${sessionId.value}/review`
    : `/student/sessions/${sessionId.value}/review`,
)
const homePath = computed(() => (isTraining.value ? '/student/training' : '/student/tasks'))
const classroom = ref<ClassroomState>(createInitialClassroomState())
const wsStatus = ref<WsConnectionStatus | null>(null)
const media = shallowRef<AcquiredMedia | null>(null)
const progress = ref<Partial<Record<StreamType, UploadProgress>>>({})
const selectedStudentId = ref<string | null>(null)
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
let screenSampler: ScreenSampler | null = null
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
  const topic = classroom.value.publicConfig.topic
  return typeof topic === 'string' && topic.trim() ? topic : '课堂试讲'
})

const students = computed(() =>
  Object.values(classroom.value.students).sort((left, right) => {
    const leftOrder = left.seat_no ?? left.sort_order ?? Number.MAX_SAFE_INTEGER
    const rightOrder = right.seat_no ?? right.sort_order ?? Number.MAX_SAFE_INTEGER
    if (leftOrder !== rightOrder) {
      return leftOrder - rightOrder
    }
    return left.name.localeCompare(right.name)
  }),
)

const selectedStudent = computed(() => {
  const id = selectedStudentId.value
  return id ? (classroom.value.students[id] ?? null) : null
})

const answerId = computed(() => {
  const activity = classroom.value.lastStudentActivity
  if (!activity || (activity.type !== 'student.answer' && activity.type !== 'student.follow_up')) {
    return null
  }
  return activity.answerId
})

const dialogueActive = computed(() => classroom.value.dialogue !== null)

const suggestedConfidence = computed(
  () => classroom.value.classroom.questionSuggestedConfidence,
)
const showIntentHint = computed(
  () => suggestedConfidence.value !== null && !dialogueActive.value,
)
const showIntentDebug = import.meta.env.DEV
const intentDebug = computed(() => classroom.value.lastIntentClassification)
const controlsFailed = computed(
  () => failure.value !== null || loadError.value !== '' || resumeLostMode.value,
)

const selectedStudentName = computed(() => selectedStudent.value?.name ?? '')
const maxSessionMs = computed(() => {
  const seconds = Number(classroom.value.publicConfig.max_seconds ?? 0)
  return Number.isFinite(seconds) && seconds > 0 ? seconds * 1000 : 0
})
const elapsedLabel = computed(() => formatClock(classroom.value.elapsedMs))
const maxLabel = computed(() => (maxSessionMs.value > 0 ? formatClock(maxSessionMs.value) : '--:--'))
const modeLabel = computed(() => {
  switch (session.value?.mode) {
    case 'interview':
      return '结构化面试'
    case 'scenario':
      return '情景试讲'
    default:
      return '自由试讲'
  }
})
const stageSubtitle = computed(() => modeLabel.value)
const captionLabel = computed(() => {
  if (ending.value) {
    return '正在结束试讲 · 上传录制中'
  }
  if (classroom.value.status === 'in_progress') {
    return `正在讲解 · ${classroom.value.classroom.macroState || '课堂进行中'}`
  }
  return '等待课堂开始'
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
  // All recorders share the earliest start as t0 so per-stream offsets stay non-negative.
  const offsetBaseMs = Date.now()
  addRecorder('camera', acquired.camera, offsetBaseMs)
  if (acquired.screen) {
    addRecorder('screen', acquired.screen, offsetBaseMs)
  }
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
      '录制正在进行，离开将中断本次试讲且当前录制会丢失，确定离开吗？',
      '离开确认',
      {
        confirmButtonText: '离开',
        cancelButtonText: '继续录制',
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
  if (classroom.value.lastError) {
    classroom.value = { ...classroom.value, lastError: null }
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
  handleRecordingFailure('无法开始试讲：与课堂服务的连接已断开。')
}

function markStartAttempted(): void {
  startAttempted = true
  sessionPreparing = false
}

function handleSnapshot(): void {
  if (readySent || classroom.value.status !== 'preparing' || uploaders.size === 0) {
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
      '结束试讲超时：服务器未确认结束，录制已停止并继续上传，请检查网络后重试。'
    ending.value = false
    media.value?.stop()
  }, END_CONFIRM_TIMEOUT_MS)
}

/** Starts the single upload-and-navigate finish flow once `session.ended` arrives. */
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
  const acquired = media.value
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
  void pcmCapture.start(acquired.audio)

  if (acquired.screen) {
    screenSampler = new ScreenSampler({
      sessionId: sessionId.value,
      stream: acquired.screen,
      atMs: () => classroom.value.elapsedMs,
      isActive: () => classroom.value.status === 'in_progress',
      onError: (error) => {
        log.warn('screen_perception_failed', { error })
      },
    })
    void screenSampler.start()
  }
}

async function stopPerception(): Promise<void> {
  pcmCapture?.stop()
  pcmCapture = null
  screenSampler?.stop()
  screenSampler = null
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
  classroom.value = classroomReducer(classroom.value, event)
  if (classroom.value.status === 'in_progress') {
    startPerception()
  }
  if (
    event.type === 'student.answer' ||
    event.type === 'student.follow_up' ||
    event.type === 'student.question' ||
    event.type === 'classroom.question_asked' ||
    event.type === 'dialogue.started' ||
    event.type === 'dialogue.ended'
  ) {
    dialogueRefreshToken.value += 1
  }
  if (classroom.value.status !== null && classroom.value.status !== 'preparing') {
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
        handleRecordingFailure('录制流未全部就绪，无法开始试讲。')
      }
      return

    case 'session.ended':
      stopPerception()
      ws?.close()
      ensureFinish()
      return

    case 'session.failed': {
      // A failed session is terminal; release the end flow as well so an
      // in-flight “结束试讲” cannot wait forever.
      stopPerception()
      endCommandPending = false
      clearEndWatchdog()
      const code =
        typeof event.payload.error_code === 'string' ? `（${event.payload.error_code}）` : ''
      handleRecordingFailure(`会话失败${code}，本次试讲无法继续。`)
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
        endError.value = `结束试讲失败（${code}）：${message}`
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

async function endSession(): Promise<void> {
  if (ending.value || failure.value || classroom.value.status !== 'in_progress') {
    return
  }
  ending.value = true
  endError.value = null

  // Drain the final ASR segment while the session is still in progress, then
  // stop the recorders and ask the server to end; the final media parts keep
  // uploading over REST while the control channel delivers `session.ended`.
  await stopPerception()
  stopAllUploaders()

  // A reconnect may be in progress: wait inside the 30 s grace instead of
  // aborting the recording data. The uploads keep running meanwhile.
  const connected = await waitForConnection(WS_GRACE_MS)
  if (disposed) {
    return
  }
  if (finishStarted || classroom.value.status !== 'in_progress') {
    // `session.ended` already arrived (for example a server timeout) and the
    // finish flow owns the remaining work.
    return
  }
  if (failure.value) {
    ending.value = false
    return
  }
  if (!connected) {
    endError.value =
      '无法连接课堂服务，结束指令未发送；录制已停止并继续上传，请恢复网络后重试。'
    ending.value = false
    media.value?.stop()
    return
  }

  if (!sendCommand('teacher.end_session')) {
    endError.value = '结束指令发送失败；录制已停止并继续上传，请重试。'
    ending.value = false
    media.value?.stop()
    return
  }
  endCommandPending = true
  armEndWatchdog()
}

function selectStudent(studentId: string): void {
  selectedStudentId.value = studentId
}

function askClass(): void {
  sendCommand('teacher.ask_class')
}

function askStudentQuestion(): void {
  sendCommand('teacher.ask_student_question')
}

function callOn(): void {
  const student = selectedStudent.value
  if (!student) {
    return
  }
  const payload: EventPayload = { student_id: student.virtual_student_id }
  if (student.hand_raise_id) {
    payload.hand_raise_id = student.hand_raise_id
  }
  sendCommand('teacher.call_on', payload)
}

function remind(): void {
  const student = selectedStudent.value
  if (!student) {
    return
  }
  sendCommand('teacher.manage_student', {
    student_id: student.virtual_student_id,
    action: 'remind',
  })
}

function mark(correctness: Correctness): void {
  const id = answerId.value
  if (!id) {
    return
  }
  sendCommand('teacher.mark_answer', { answer_id: id, correctness })
}

function endDialogue(): void {
  const dialogue = classroom.value.dialogue
  if (!dialogue) {
    return
  }
  sendCommand('teacher.end_dialogue', { dialogue_id: dialogue.dialogueId })
}

function endQa(): void {
  sendCommand('teacher.end_qa')
}

async function confirmExit(): Promise<void> {
  if (ending.value) {
    return
  }
  if (failure.value || endError.value || classroom.value.status !== 'in_progress') {
    await router.push(homePath.value)
    return
  }
  try {
    await ElMessageBox.confirm('结束本次试讲并上传录制吗？', '结束试讲', {
      confirmButtonText: '结束并上传',
      cancelButtonText: '继续试讲',
      type: 'warning',
    })
  } catch {
    return
  }
  await endSession()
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
    recordingState: () =>
      recordingLost || resumeLostMode.value ? 'lost' : 'active',
  })
  void ws.connect()
}

/**
 * Entry point from the start gate. The click provides the transient activation
 * Chrome/Edge require for `getDisplayMedia`; media is never captured on mount.
 */
async function startRoom(): Promise<void> {
  if (!gateVisible.value || roomStarting.value || !session.value) {
    return
  }
  roomStarting.value = true
  gateVisible.value = false

  try {
    media.value = await acquireMedia(session.value.mode)
  } catch (error) {
    failure.value = messageOf(
      error,
      '无法获取摄像头、麦克风或屏幕共享，请检查设备权限后重试。',
    )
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
    failure.value = '该会话已结束，无法继续试讲。'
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

  // `preparing`: wait for the user gesture. `acquireMedia` (and its
  // `getDisplayMedia` call) must only run from the start click.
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
    :subtitle="stageSubtitle"
    :exit-label="'结束试讲'"
    :exit-confirm="false"
    @back="handleBack"
    @exit="confirmExit"
  >
    <template #status>
      <WsStatus :status="wsStatus" />
      <RecordingStatus :streams="progress" />
      <span class="stage-meta__item mono">{{ elapsedLabel }} / {{ maxLabel }}</span>
    </template>

    <div class="classroom-page">
      <div
        v-if="loadError || failure || endError || (classroom.lastError && !endError)"
        class="classroom-page__alerts"
      >
        <div v-if="loadError" class="alert alert--danger" role="alert" data-testid="classroom-load-error">
          <AppIcon name="alert-triangle" />
          <div><div class="alert__title">{{ loadError }}</div></div>
        </div>

        <div v-if="failure" class="alert alert--danger" role="alert" data-testid="classroom-failure">
          <AppIcon name="alert-triangle" />
          <div>
            <div class="alert__title">录制或会话失败</div>
            <span>{{ failure }}</span>
          </div>
        </div>

        <div v-if="endError" class="alert alert--warning" role="alert" data-testid="classroom-end-error">
          <AppIcon name="alert-triangle" />
          <div>
            <div class="alert__title">结束试讲未完成</div>
            <span>{{ endError }}</span>
          </div>
        </div>

        <div
          v-if="classroom.lastError && !endError"
          class="alert alert--danger"
          role="alert"
          data-testid="classroom-command-error"
        >
          <AppIcon name="alert-triangle" />
          <div>
            <div class="alert__title">指令失败（{{ classroom.lastError.code }}）</div>
            <span>{{ classroom.lastError.message }}</span>
          </div>
        </div>
      </div>

      <section v-if="gateVisible" class="stage-gate" data-testid="classroom-gate">
        <div class="stage-gate__panel stage-panel">
          <div class="stage-gate__body">
            <p class="eyebrow">READY / 开始录制</p>
            <h1>准备进入课堂</h1>
            <p>
              本次试讲需要录制摄像头、屏幕共享和麦克风三路媒体。点击“开始录制”后，
              浏览器会请求设备与共享屏幕权限，请选择要共享的窗口或屏幕。
            </p>
            <p>录制一旦开始，请勿刷新或关闭页面，否则本次录制将丢失。</p>
            <div class="stage-gate__checks">
              <span class="check-item"><AppIcon name="check-circle" />摄像头 + 麦克风</span>
              <span class="check-item"><AppIcon name="check-circle" />屏幕共享</span>
              <span class="check-item"><AppIcon name="check-circle" />三路录制</span>
            </div>
            <button
              type="button"
              class="btn btn--primary btn--lg"
              data-testid="start-recording"
              :aria-busy="roomStarting"
              :disabled="roomStarting"
              @click="startRoom"
            >
              <AppIcon name="play" />{{ roomStarting ? '正在准备…' : '开始录制' }}
            </button>
          </div>
        </div>
      </section>

      <div v-else class="stage-main">
        <div class="stage-workspace">
          <section class="stage-panel stage-panel--stage" aria-label="共享屏幕">
            <div class="room-screen">
              <ScreenShare :stream="media?.screen ?? null" />
              <span class="room-screen__label"><AppIcon name="monitor" />共享窗口 · 课件</span>
              <div class="camera-pip">
                <CameraPreview :stream="media?.camera ?? null" label="摄像头 · 预览" />
              </div>
            </div>
            <div class="stage-caption">
              <AppIcon name="mic" /><strong>{{ captionLabel }}</strong>
              <span> · 课堂仍在进行，结束前请保持录制</span>
            </div>
            <p v-if="ending" class="classroom-page__ending" data-testid="classroom-ending">
              正在进入回看与提交…
            </p>
          </section>

          <ClassroomControls
            :status="classroom.status"
            :dialogue-active="dialogueActive"
            :answer-id="answerId"
            :selected-student-id="selectedStudentId"
            :selected-student-name="selectedStudentName"
            :macro-state="classroom.classroom.macroState"
            :qa-phase="classroom.classroom.qaPhase"
            :failed="controlsFailed"
            :ending="ending"
            :recording-active="recordersActive"
            @ask-class="askClass"
            @ask-student-question="askStudentQuestion"
            @call-on="callOn"
            @mark="mark"
            @remind="remind"
            @end-dialogue="endDialogue"
            @end-qa="endQa"
            @end-session="endSession"
          />
        </div>

        <aside class="stage-aside">
          <section class="stage-panel classroom-aside-panel">
            <div class="classroom-aside__stack">
              <section class="classroom-aside__section classroom-aside__section--students">
                <div class="stage-aside__head">
                  <span class="stage-aside__title">虚拟学生</span>
                  <span class="badge badge--outline">{{ students.length }} 名</span>
                </div>
                <div class="classroom-aside__body">
                  <VirtualStudentGrid
                    :students="students"
                    :selected-id="selectedStudentId"
                    :disabled="controlsFailed || classroom.status !== 'in_progress'"
                    @select="selectStudent"
                  />
                </div>
              </section>

              <section class="classroom-aside__section classroom-aside__section--dialogue">
                <div class="stage-aside__head">
                  <span class="stage-aside__title">实时识别 · 课堂对话</span>
                  <span class="badge badge--warning">实时</span>
                </div>
                <div class="classroom-aside__body classroom-aside__body--dialogue">
                  <DialoguePanel
                    :session-id="sessionId"
                    :students="classroom.students"
                    :live-text="liveAsrText"
                    :refresh-token="dialogueRefreshToken"
                  />

                  <div v-if="showIntentHint" class="alert alert--warning classroom-page__intent-hint" data-testid="intent-suggested-hint">
                    <AppIcon name="alert-triangle" />
                    <div>
                      <div class="alert__title">
                        识别到可能的提问（置信度 {{ Math.round((suggestedConfidence ?? 0) * 100) }}%）
                      </div>
                      <span>请点击底部「提问」按钮确认；系统不会自动执行。</span>
                    </div>
                  </div>

                  <section v-if="showIntentDebug && intentDebug" class="card classroom-page__intent-debug">
                    <div class="card-body">
                      <h3>意图调试（dev）</h3>
                      <p>
                        规则 / 模型主意图：
                        <strong>{{ intentDebug.primaryIntent ?? '—' }}</strong>
                        <span v-if="intentDebug.confidence !== null">
                          （{{ Math.round(intentDebug.confidence * 100) }}%）
                        </span>
                      </p>
                      <ul v-if="intentDebug.intents.length">
                        <li v-for="hit in intentDebug.intents" :key="hit.label">
                          {{ hit.label }} · {{ Math.round(hit.confidence * 100) }}%
                        </li>
                      </ul>
                      <p v-if="intentDebug.modelVersion">模型：{{ intentDebug.modelVersion }}</p>
                      <p v-if="intentDebug.studentName">学生：{{ intentDebug.studentName }}</p>
                    </div>
                  </section>
                </div>
              </section>
            </div>
          </section>
        </aside>
      </div>
    </div>
  </ImmersiveLayout>
</template>

<style src="../../styles/pages/classroom.css"></style>

<style scoped>
.classroom-page {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
}

.classroom-page__alerts {
  display: grid;
  flex: none;
  gap: 8px;
  padding: 10px 12px 0;
}

.classroom-aside-panel {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
}

.classroom-aside__stack {
  display: grid;
  min-height: 0;
  flex: 1;
  grid-template-rows: minmax(0, 0.9fr) minmax(0, 1.1fr);
}

.classroom-aside__section {
  display: flex;
  min-height: 0;
  flex-direction: column;
  overflow: hidden;
}

.classroom-aside__section--students {
  border-bottom: 1px solid var(--stage-line);
}

.classroom-aside__body {
  min-height: 0;
  flex: 1;
  padding: 12px 14px;
  overflow-y: auto;
}

.classroom-aside__body--dialogue {
  display: flex;
  flex-direction: column;
  gap: 8px;
  overflow: hidden;
}

.classroom-aside__body--dialogue :deep(.dialogue-panel) {
  min-height: 0;
  flex: 1;
}

.classroom-page__ending {
  position: absolute;
  left: 50%;
  bottom: 48px;
  z-index: 3;
  margin: 0;
  padding: 6px 14px;
  transform: translateX(-50%);
  border-radius: var(--r-pill);
  background: rgba(7, 16, 14, 0.86);
  color: var(--stage-muted);
  font-size: 10.5px;
}

.class-gate,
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

.classroom-page__intent-hint {
  margin-top: 10px;
  padding: 10px 12px;
}

.classroom-page__intent-hint :deep(span) {
  font-size: 9.5px;
}

.classroom-page__intent-debug {
  margin-top: 10px;
  background: var(--stage-1);
  border-color: var(--stage-line);
}

.classroom-page__intent-debug h3 {
  margin: 0 0 6px;
  color: var(--stage-text);
  font-size: 11px;
}

.classroom-page__intent-debug p,
.classroom-page__intent-debug ul {
  margin: 4px 0;
  color: var(--stage-muted);
  font-size: 9.5px;
}

.classroom-page__intent-debug ul {
  padding-left: 16px;
}
</style>
