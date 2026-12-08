<script setup lang="ts">
import { computed } from 'vue'
import type { VirtualStudentState } from '../../types/session'

/**
 * Public virtual-student card (09 §6.5, 09 §7).
 *
 * Only the public projection is declared/rendered: name, avatar and runtime
 * state. Personality, parameters, attention/activity values and any future
 * privileged field must never reach this component's template.
 */
const props = withDefaults(
  defineProps<{
    student: {
      virtual_student_id: string
      name: string
      avatar?: string | null
      state: VirtualStudentState
      hand_raise_reason?: string | null
    }
    selected?: boolean
    disabled?: boolean
  }>(),
  {
    selected: false,
    disabled: false,
  },
)

const emit = defineEmits<{
  select: [studentId: string]
}>()

const STATE_LABELS: Record<VirtualStudentState, string> = {
  focused: '专注',
  distracted: '走神',
  whispering: '说话',
  hand_raised: '举手',
  called_on: '被点名',
  answering: '回答中',
  dialogue: '对话中',
}

const HAND_RAISE_REASON_LABELS: Record<string, string> = {
  question: '想问问题',
}

const AVATAR_TONES = ['avatar--cinnabar', 'avatar--gold', 'avatar--blue']

const stateLabel = computed(() => STATE_LABELS[props.student.state] ?? props.student.state)
const handRaiseReasonLabel = computed(() => {
  if (props.student.state !== 'hand_raised' || !props.student.hand_raise_reason) {
    return ''
  }
  return HAND_RAISE_REASON_LABELS[props.student.hand_raise_reason]
    ?? props.student.hand_raise_reason
})
const initial = computed(() => props.student.name.trim().charAt(0) || '?')
const avatarTone = computed(() => {
  const code = Array.from(props.student.name).reduce((sum, char) => sum + char.charCodeAt(0), 0)
  return AVATAR_TONES[code % AVATAR_TONES.length]
})
const statusClass = computed(() => {
  if (props.student.state === 'hand_raised') {
    return 'student-card__status student-card__status--hand'
  }
  if (props.student.state === 'distracted' || props.student.state === 'whispering') {
    return 'student-card__status student-card__status--off'
  }
  return 'student-card__status'
})

function select(): void {
  if (props.disabled) {
    return
  }
  emit('select', props.student.virtual_student_id)
}
</script>

<template>
  <button
    type="button"
    class="student-card virtual-student-card"
    :class="{
      'is-selected': selected,
      'virtual-student-card--raised': student.state === 'hand_raised',
    }"
    :aria-pressed="selected"
    :disabled="disabled"
    :data-testid="`virtual-student-${student.virtual_student_id}`"
    @click="select"
  >
    <span class="student-card__top">
      <span class="avatar avatar--sm" :class="avatarTone">
        <img
          v-if="student.avatar"
          class="virtual-student-card__avatar-image"
          :src="student.avatar"
          :alt="student.name"
          loading="lazy"
        >
        <template v-else>{{ initial }}</template>
      </span>
      <span class="student-card__main">
        <span class="student-card__name">
          {{ student.name }}
          <span v-if="handRaiseReasonLabel" class="badge badge--plain virtual-student-card__reason">
            {{ handRaiseReasonLabel }}
          </span>
        </span>
        <span class="student-card__meta">{{ stateLabel }}</span>
      </span>
      <span :class="statusClass">{{ handRaiseReasonLabel || stateLabel }}</span>
    </span>
  </button>
</template>

<style scoped>
.virtual-student-card {
  width: 100%;
  text-align: left;
  color: inherit;
}

.virtual-student-card:disabled {
  cursor: default;
  opacity: 0.55;
}

.virtual-student-card__avatar-image {
  width: 100%;
  height: 100%;
  object-fit: cover;
  border-radius: 50%;
}

.virtual-student-card__reason {
  height: 16px;
  padding: 0 5px;
  background: rgba(224, 164, 74, 0.14);
  color: var(--stage-amber);
  font-size: 8px;
}
</style>
