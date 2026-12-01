<script setup lang="ts">
import { computed } from 'vue'
import AppIcon from '../common/AppIcon.vue'
import type { SessionStatus } from '../../types/session'

/**
 * Classroom command dock (05A §6, 09 §6.5).
 *
 * The component owns no business state: it receives the reducer-derived status
 * and emits commands. Every control is disabled unless the session is
 * `in_progress`; dialogue controls additionally require an active dialogue.
 */
type Correctness = 'correct' | 'partial' | 'wrong'

const props = withDefaults(
  defineProps<{
    status: SessionStatus | null
    dialogueActive?: boolean
    answerId?: string | null
    selectedStudentId?: string | null
    selectedStudentName?: string | null
    macroState?: string | null
    qaPhase?: string | null
    failed?: boolean
    ending?: boolean
    recordingActive?: boolean
  }>(),
  {
    dialogueActive: false,
    answerId: null,
    selectedStudentId: null,
    selectedStudentName: '',
    macroState: null,
    qaPhase: null,
    failed: false,
    ending: false,
    recordingActive: false,
  },
)

const emit = defineEmits<{
  askClass: []
  askStudentQuestion: []
  callOn: []
  mark: [correctness: Correctness]
  remind: []
  endDialogue: []
  endQa: []
  endSession: []
}>()

const baseDisabled = computed(
  () => props.failed || props.ending || props.status !== 'in_progress',
)
const inQa = computed(() => props.macroState === 'qa')
const askDisabled = computed(() => baseDisabled.value || inQa.value)
const callOnDisabled = computed(
  () =>
    baseDisabled.value ||
    !props.selectedStudentId ||
    !inQa.value ||
    props.qaPhase !== 'waiting_hands',
)
const remindDisabled = computed(() => baseDisabled.value || !props.selectedStudentId)
const markDisabled = computed(() => baseDisabled.value || !props.answerId)
const dialogueDisabled = computed(() => baseDisabled.value || !props.dialogueActive)
const endQaDisabled = computed(() => baseDisabled.value || !inQa.value)
</script>

<template>
  <footer class="stage-dock classroom-controls" role="toolbar" aria-label="课堂控制">
    <div class="stage-dock__group classroom-controls__group">
      <button
        type="button"
        class="btn btn--primary btn--sm"
        data-testid="ask-class"
        :disabled="askDisabled"
        @click="emit('askClass')"
      >
        <AppIcon name="message" />向全班提问
      </button>
      <button
        type="button"
        class="btn btn--secondary btn--sm"
        data-testid="ask-student-question"
        :disabled="askDisabled"
        @click="emit('askStudentQuestion')"
      >
        <AppIcon name="hand" />让学生提问
      </button>
      <button
        type="button"
        class="btn btn--ghost btn--sm"
        data-testid="call-on"
        :disabled="callOnDisabled"
        @click="emit('callOn')"
      >
        点名回答
      </button>
      <button
        type="button"
        class="btn btn--ghost btn--sm"
        data-testid="remind"
        :disabled="remindDisabled"
        @click="emit('remind')"
      >
        <AppIcon name="alert-triangle" />提醒纪律
      </button>
      <button
        type="button"
        class="btn btn--ghost btn--sm"
        data-testid="end-qa"
        :disabled="endQaDisabled"
        @click="emit('endQa')"
      >
        结束问答
      </button>
    </div>

    <div class="stage-dock__group classroom-controls__group">
      <button
        type="button"
        class="btn btn--ghost btn--xs"
        data-testid="mark-correct"
        :disabled="markDisabled"
        @click="emit('mark', 'correct')"
      >
        对
      </button>
      <button
        type="button"
        class="btn btn--ghost btn--xs"
        data-testid="mark-partial"
        :disabled="markDisabled"
        @click="emit('mark', 'partial')"
      >
        不完整
      </button>
      <button
        type="button"
        class="btn btn--ghost btn--xs"
        data-testid="mark-wrong"
        :disabled="markDisabled"
        @click="emit('mark', 'wrong')"
      >
        错
      </button>
      <button
        type="button"
        class="btn btn--ghost btn--sm"
        data-testid="end-dialogue"
        :disabled="dialogueDisabled"
        @click="emit('endDialogue')"
      >
        结束对话
      </button>
    </div>

    <span class="stage-dock__selected">
      已选：<strong>{{ selectedStudentName || '未选择' }}</strong>
    </span>

    <div class="stage-dock__status classroom-controls__status">
      <span class="device-pill device-pill--ok"><AppIcon name="mic" /><span class="mic-level" aria-hidden="true"><i></i><i></i><i></i><i></i><i></i></span></span>
      <span class="device-pill device-pill--ok"><AppIcon name="camera" />摄像头</span>
      <span class="device-pill device-pill--ok"><AppIcon name="monitor" />屏幕</span>
      <span v-if="recordingActive" class="badge badge--live">录制中</span>
      <span v-else class="badge badge--outline">未录制</span>
    </div>

    <button
      type="button"
      class="btn btn--danger btn--sm classroom-controls__end"
      data-testid="end-session"
      :disabled="baseDisabled"
      @click="emit('endSession')"
    >
      {{ ending ? '结束中…' : '结束试讲' }}
    </button>
  </footer>
</template>

<style scoped>
.classroom-controls {
  gap: 8px;
  min-height: 62px;
  padding: 9px 12px;
  border-radius: var(--r-md);
}

.classroom-controls__group {
  gap: 4px;
  padding-right: 8px;
}

.classroom-controls__group .btn {
  white-space: nowrap;
}

.classroom-controls__status {
  gap: 7px;
  margin-left: auto;
}

.classroom-controls__end {
  flex: none;
}

@media (max-width: 1100px) {
  .classroom-controls {
    flex-wrap: wrap;
  }

  .classroom-controls__status {
    margin-left: 0;
  }
}
</style>
