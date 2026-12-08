<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { getStudentTask } from '../../api/tasks'
import type { AssignmentStatus, StudentTaskDetailView, TaskMode, TaskStatus } from '../../api/tasks'
import { createSession } from '../../api/sessions'
import type { SessionView } from '../../types/session'
import { ApiError } from '../../types/api'
import { isSupportedBrowser } from '../../utils/media'

/**
 * Student task detail / interview pre-check (09 §4.1, 05C §9.8).
 *
 * Shows only the public task projection: topic, mode, duration, question count
 * and virtual-student names. Weights, material and answer points are never
 * requested nor rendered.
 */

const route = useRoute()
const router = useRouter()

const taskId = computed(() => String(route.params.taskId ?? ''))
const task = ref<StudentTaskDetailView | null>(null)
const loading = ref(true)
const starting = ref(false)
const loadError = ref('')
const loadErrorCode = ref('')
const startError = ref('')
const startErrorCode = ref('')

type CheckState = 'idle' | 'checking' | 'ok' | 'error'
const deviceCheck = ref<CheckState>('idle')
const deviceCheckMessage = ref('')
const screenCheck = ref<CheckState>('idle')
const screenCheckMessage = ref('')

const videoEl = ref<HTMLVideoElement | null>(null)
const previewStream = ref<MediaStream | null>(null)

const confirmRead = ref(false)
const confirmDevices = ref(false)
const confirmRecording = ref(false)

const browserSupported = isSupportedBrowser(navigator.userAgent)
const networkOnline = ref(navigator.onLine)
const isChromeBrowser = /Chrome|Edg/.test(navigator.userAgent)
const isInterview = computed(() => task.value?.mode === 'interview')

function precheckLabel(state: CheckState): string {
  switch (state) {
    case 'checking':
      return '检测中…'
    case 'ok':
      return '可用'
    case 'error':
      return '不可用'
    default:
      return '未检测'
  }
}

function precheckBadge(state: CheckState): string {
  if (state === 'ok') {
    return 'badge badge--success'
  }
  return state === 'error' ? 'badge badge--danger' : 'badge badge--outline'
}

function stopPreview(): void {
  if (previewStream.value) {
    for (const track of previewStream.value.getTracks()) {
      track.stop()
    }
    previewStream.value = null
  }
  if (videoEl.value) {
    try {
      videoEl.value.srcObject = null
    } catch {
      // jsdom / older browsers may not implement srcObject.
    }
  }
}

async function attachPreview(stream: MediaStream): Promise<void> {
  stopPreview()
  previewStream.value = stream
  await nextTick()
  if (videoEl.value) {
    try {
      videoEl.value.srcObject = stream
      await videoEl.value.play().catch(() => undefined)
    } catch {
      // Preview is an enhancement; starting a session must not depend on it.
    }
  }
}

async function checkDevices(): Promise<void> {
  if (!navigator.mediaDevices?.getUserMedia) {
    deviceCheck.value = 'error'
    deviceCheckMessage.value = '当前浏览器不支持摄像头 / 麦克风检测，请使用 Chrome 或 Edge。'
    return
  }
  deviceCheck.value = 'checking'
  deviceCheckMessage.value = ''
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ video: true, audio: true })
    await attachPreview(stream)
    deviceCheck.value = 'ok'
    deviceCheckMessage.value = '摄像头与麦克风可用；开始试讲时浏览器会再次请求权限。'
  } catch {
    deviceCheck.value = 'error'
    deviceCheckMessage.value = '无法访问摄像头或麦克风，请检查浏览器权限、设备占用与系统设置。'
  }
}

async function checkScreen(): Promise<void> {
  if (isInterview.value) {
    return
  }
  if (!navigator.mediaDevices?.getDisplayMedia) {
    screenCheck.value = 'error'
    screenCheckMessage.value = '当前浏览器不支持共享窗口检测，请使用 Chrome 或 Edge。'
    return
  }
  screenCheck.value = 'checking'
  screenCheckMessage.value = ''
  try {
    const stream = await navigator.mediaDevices.getDisplayMedia({ video: true })
    for (const track of stream.getTracks()) {
      track.stop()
    }
    screenCheck.value = 'ok'
    screenCheckMessage.value = '共享窗口可用；试讲开始时请选择要共享的窗口或标签页。'
  } catch {
    screenCheck.value = 'error'
    screenCheckMessage.value = '未选择共享窗口或浏览器拒绝共享；可重新检测。'
  }
}

const submitted = computed(() => task.value?.assignment_status === 'submitted')
const closed = computed(() => task.value?.status === 'closed')

/** Why the start action is unavailable, or an empty string when it is allowed. */
const startBlockedReason = computed(() => {
  if (submitted.value) {
    return '该任务已提交，不能再次开始。'
  }
  if (closed.value) {
    return '任务已关闭，无法开始试讲。'
  }
  if (!browserSupported) {
    return '当前浏览器不支持录制，请使用 Chrome 或 Edge。'
  }
  return ''
})

const startBlocked = computed(() => startBlockedReason.value !== '')
const startDisabled = computed(() => startBlocked.value)

const MODE_LABELS: Record<TaskMode, string> = {
  free: '自由试讲',
  scenario: '情景试讲',
  interview: '结构化面试',
}

const STATUS_LABELS: Record<TaskStatus, string> = {
  published: '已发布',
  closed: '已关闭',
  deleted: '已删除',
}

const ASSIGNMENT_LABELS: Record<AssignmentStatus, string> = {
  assigned: '待开始',
  submitted: '已提交',
}

function modeLabel(mode: TaskMode): string {
  return MODE_LABELS[mode] ?? mode
}

function statusLabel(status: TaskStatus): string {
  return STATUS_LABELS[status] ?? status
}

function assignmentLabel(status: AssignmentStatus): string {
  return ASSIGNMENT_LABELS[status] ?? status
}

function formatDuration(seconds: number): string {
  if (seconds % 60 === 0) {
    return `${seconds / 60} 分钟`
  }
  const minutes = Math.floor(seconds / 60)
  const rest = seconds % 60
  return minutes > 0 ? `${minutes} 分 ${rest} 秒` : `${rest} 秒`
}

function sessionPath(session: SessionView): string {
  return session.mode === 'interview'
    ? `/student/sessions/${session.session_id}/interview`
    : `/student/sessions/${session.session_id}/classroom`
}

async function loadTask(): Promise<void> {
  loading.value = true
  loadError.value = ''
  loadErrorCode.value = ''
  try {
    task.value = await getStudentTask(taskId.value)
  } catch (error) {
    if (error instanceof ApiError) {
      loadError.value = error.message
      loadErrorCode.value = error.code
    } else {
      loadError.value = '任务加载失败，请重试。'
    }
  } finally {
    loading.value = false
  }
}

async function startTask(): Promise<void> {
  if (starting.value || startDisabled.value) {
    return
  }
  starting.value = true
  startError.value = ''
  startErrorCode.value = ''
  try {
    const session = await createSession(taskId.value)
    stopPreview()
    void router.push(sessionPath(session))
  } catch (error) {
    if (error instanceof ApiError) {
      startErrorCode.value = error.code
      startError.value =
        error.code === 'SESSION_ACTIVE_EXISTS'
          ? '已有进行中的会话。请联系教师取消或继续该会话；也可稍后重试。'
          : error.message
    } else {
      startError.value = '创建会话失败，请重试。'
    }
  } finally {
    starting.value = false
  }
}

onMounted(loadTask)
onUnmounted(stopPreview)
</script>

<template>
  <div class="page">
    <div class="back-row">
      <router-link to="/student/tasks">
        <AppIcon name="arrow-left" />我的任务
      </router-link>
      <span class="breadcrumb__sep">/</span>
      <span>{{ task?.topic ?? '任务详情' }}</span>
    </div>

    <LoadingState v-if="loading" text="正在加载任务…" />
    <ErrorState
      v-else-if="loadError"
      title="任务加载失败"
      :message="loadError"
      :code="loadErrorCode"
      @retry="loadTask"
    />

    <template v-else-if="task">
      <header class="page-head">
        <div class="page-head__main">
          <p class="eyebrow">PRE-CHECK / 课前检查</p>
          <h1 class="page-title">{{ task.topic }}</h1>
          <p class="page-lead">先确认设备与录制环境，再进入课堂。本次试讲全程录制，开始后不可暂停。</p>
        </div>
        <div class="head-actions">
          <span class="badge" :class="submitted ? 'badge--success' : 'badge--accent'">
            {{ assignmentLabel(task.assignment_status) }}
          </span>
          <span class="badge badge--outline">{{ statusLabel(task.status) }}</span>
        </div>
      </header>

      <div class="precheck-grid">
        <div class="precheck-main">
          <section class="camera-card">
            <div class="camera-card__head">
              <strong>摄像头预览</strong>
              <span>16:9 · 建议正对光源</span>
            </div>
            <div class="camera-frame">
              <video
                v-show="previewStream"
                ref="videoEl"
                class="camera-video"
                autoplay
                muted
                playsinline
                aria-label="摄像头预览"
              ></video>
              <div v-if="!previewStream" class="camera-figure" aria-hidden="true"></div>
              <span v-if="previewStream" class="camera-frame__live">预览中</span>
              <span class="camera-frame__hint">请将面部置于画面中央，保持上半身可见</span>
            </div>
            <div class="device-list">
              <div class="device-row">
                <span class="device-row__icon"><AppIcon name="camera" /></span>
                <div class="device-row__main">
                  <strong>摄像头</strong>
                  <span>{{ deviceCheck === 'ok' ? '已授权 · 预览已开启' : '录制需要摄像头权限' }}</span>
                </div>
                <span :class="precheckBadge(deviceCheck)">{{ precheckLabel(deviceCheck) }}</span>
                <button
                  type="button"
                  class="btn btn--secondary btn--xs"
                  :disabled="deviceCheck === 'checking'"
                  @click="checkDevices"
                >
                  {{ deviceCheck === 'ok' ? '重新检测' : '检测设备' }}
                </button>
              </div>
              <div class="device-row">
                <span class="device-row__icon"><AppIcon name="mic" /></span>
                <div class="device-row__main">
                  <strong>麦克风</strong>
                  <span>{{ deviceCheck === 'ok' ? '输入音量正常' : '录制需要麦克风权限' }}</span>
                </div>
                <span :class="precheckBadge(deviceCheck)">{{ precheckLabel(deviceCheck) }}</span>
              </div>
              <div class="device-row">
                <span class="device-row__icon"><AppIcon name="wifi" /></span>
                <div class="device-row__main">
                  <strong>网络</strong>
                  <span>{{ networkOnline ? '浏览器报告网络可用' : '浏览器报告网络离线' }}</span>
                </div>
                <span class="badge" :class="networkOnline ? 'badge--success' : 'badge--danger'">
                  {{ networkOnline ? '在线' : '离线' }}
                </span>
              </div>
              <div v-if="!isInterview" class="device-row">
                <span class="device-row__icon"><AppIcon name="monitor" /></span>
                <div class="device-row__main">
                  <strong>屏幕共享</strong>
                  <span>{{ screenCheckMessage || '开始录制时选择要共享的窗口或屏幕' }}</span>
                </div>
                <span :class="precheckBadge(screenCheck)">{{ precheckLabel(screenCheck) }}</span>
                <button
                  type="button"
                  class="btn btn--secondary btn--xs"
                  :disabled="screenCheck === 'checking'"
                  @click="checkScreen"
                >
                  {{ screenCheck === 'ok' ? '重新检测' : '选择窗口' }}
                </button>
              </div>
              <div class="device-row">
                <span class="device-row__icon"><AppIcon name="check-circle" /></span>
                <div class="device-row__main">
                  <strong>浏览器</strong>
                  <span>{{ isChromeBrowser ? 'Chrome / Edge · 支持 MediaRecorder 与 WebM' : '建议使用 Chrome 或 Edge' }}</span>
                </div>
                <span class="badge" :class="browserSupported ? 'badge--success' : 'badge--danger'">
                  {{ browserSupported ? '支持' : '不支持' }}
                </span>
              </div>
            </div>
          </section>

          <section class="setup-card">
            <h2>开始前请确认</h2>
            <p>点击开始后将请求摄像头、麦克风和共享窗口权限；请允许全部权限。</p>
            <div class="setup-list">
              <div class="setup-item">
                <AppIcon name="camera" />
                <div><strong>摄像头 + 麦克风</strong><span>两路权限必须允许，否则无法开始。</span></div>
              </div>
              <div class="setup-item" v-if="!isInterview">
                <AppIcon name="monitor" />
                <div><strong>共享窗口</strong><span>只共享选定窗口；共享停止会结束本次试讲。</span></div>
              </div>
              <div class="setup-item">
                <AppIcon name="wifi" />
                <div><strong>网络稳定</strong><span>录制分片会上传到云端；网络中断可能导致失败。</span></div>
              </div>
            </div>
            <div class="alert alert--note setup-note">
              <AppIcon name="shield" />
              <div><span>录像仅用于本人回看与课程老师组评分；管理员不可查看。提交前可删除并重做。</span></div>
            </div>
          </section>
        </div>

        <aside>
          <section class="brief">
            <div class="brief__head">
              <p class="eyebrow">TASK BRIEF / 任务说明</p>
              <h1>{{ task.topic }}</h1>
              <p class="brief__course">{{ task.course_name }}</p>
            </div>
            <dl class="brief__meta">
              <div><dt>模式</dt><dd>{{ modeLabel(task.mode) }}</dd></div>
              <div><dt>时长</dt><dd>{{ formatDuration(task.duration_seconds) }}</dd></div>
              <div v-if="task.mode === 'interview'"><dt>题目</dt><dd>{{ task.question_count }} 题</dd></div>
              <div v-else><dt>虚拟学生</dt><dd>{{ task.virtual_students.length }} 名</dd></div>
              <div><dt>录制</dt><dd>{{ isInterview ? '摄像头 / 麦克风' : '摄像头 / 屏幕 / 麦克风' }}</dd></div>
              <div><dt>状态</dt><dd>{{ assignmentLabel(task.assignment_status) }}</dd></div>
            </dl>
            <p v-if="isInterview" class="brief-recording-note">
              2 路录制（摄像头 + 麦克风） · 共 {{ task.question_count }} 题
            </p>
            <div v-if="task.virtual_students.length" class="brief__students">
              <span v-for="student in task.virtual_students" :key="student.virtual_student_id" class="chip">
                {{ student.name }}
              </span>
            </div>
            <div class="brief__body">
              <h2>开始前确认</h2>
              <div class="check-list">
                <label class="check-row">
                  <input v-model="confirmRead" type="checkbox" hidden>
                  <span class="check-box"><AppIcon name="check" /></span>
                  <span>我已阅读任务说明，知道本次为 {{ formatDuration(task.duration_seconds) }}{{ modeLabel(task.mode) }}。</span>
                </label>
                <label class="check-row">
                  <input v-model="confirmDevices" type="checkbox" hidden>
                  <span class="check-box"><AppIcon name="check" /></span>
                  <span>摄像头、麦克风与共享窗口均已准备好。</span>
                </label>
                <label class="check-row">
                  <input v-model="confirmRecording" type="checkbox" hidden>
                  <span class="check-box"><AppIcon name="check" /></span>
                  <span>我理解开始后不可暂停，刷新或关闭页面会丢失录制。</span>
                </label>
              </div>
              <div class="brief__note">
                <AppIcon name="alert-triangle" />
                <span>提交后本次回放只读，不能重做；请在课堂内完成完整教学环节。</span>
              </div>
            </div>
            <div class="brief__foot">
              <div v-if="startError" class="alert alert--danger brief-alert" role="alert">
                <AppIcon name="alert-triangle" />
                <div>
                  <div class="alert__title">{{ startError }}</div>
                  <span v-if="startErrorCode">错误码：{{ startErrorCode }}</span>
                  <button type="button" class="btn btn--secondary btn--sm brief-retry" data-testid="retry-start" @click="startTask">重试</button>
                </div>
              </div>
              <div v-if="startBlocked" class="alert alert--warning brief-alert" data-testid="start-blocked">
                <AppIcon name="alert-triangle" />
                <div><span>{{ startBlockedReason }}</span></div>
              </div>
              <button
                type="button"
                class="btn btn--primary btn--lg btn--block"
                data-testid="start-task-session"
                :disabled="startDisabled"
                :aria-busy="starting"
                @click="startTask"
              >
                <AppIcon name="play" />{{ starting ? '正在创建课堂…' : '开始试讲' }}
              </button>
              <p class="brief-foot-hint">点击后会请求设备权限，并开始录制</p>
            </div>
          </section>

          <section class="flow">
            <h2>本次流程</h2>
            <div class="flow-list">
              <div class="flow-step is-current">
                <span class="flow-step__mark">1</span>
                <div><strong>课前检查</strong><span>设备、任务说明与录制确认</span></div>
              </div>
              <div class="flow-step">
                <span class="flow-step__mark">2</span>
                <div>
                  <strong>{{ isInterview ? '结构化面试' : '课堂试讲' }}</strong>
                  <span>{{ formatDuration(task.duration_seconds) }} · {{ isInterview ? `${task.question_count} 题` : '虚拟学生互动' }} · {{ isInterview ? '两路录制' : '三路录制' }}</span>
                </div>
              </div>
              <div class="flow-step">
                <span class="flow-step__mark">3</span>
                <div><strong>回看与提交</strong><span>检查上传 → 提交 → 等待 AI 评测</span></div>
              </div>
            </div>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped src="../../styles/pages/student-task-detail.css"></style>

<style scoped>
.camera-video {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.setup-note {
  margin-top: 14px;
}

.brief-alert {
  margin-bottom: 12px;
  font-size: 10.5px;
}

.brief-retry {
  margin-top: 8px;
}

.brief-recording-note {
  margin-top: 10px;
  color: var(--text-3);
  font-size: 10px;
}

.brief__students {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 0 22px 12px;
}

.brief-foot-hint {
  margin-top: 9px;
  color: var(--text-3);
  font-size: 9px;
  text-align: center;
}
</style>
