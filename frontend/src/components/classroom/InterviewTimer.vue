<script setup lang="ts">
import { computed } from 'vue'

/**
 * Interview total-remaining-time display (05C §6.3, 09 §6.5).
 *
 * The server owns the clock: this component only formats the latest
 * `remaining_ms` from the snapshot or `session.time_tick`.
 */
const props = defineProps<{
  remainingMs: number | null
}>()

const totalSeconds = computed(() =>
  props.remainingMs === null ? null : Math.max(0, Math.ceil(props.remainingMs / 1000)),
)

const label = computed(() => {
  if (totalSeconds.value === null) {
    return '--:--'
  }
  const minutes = Math.floor(totalSeconds.value / 60)
    .toString()
    .padStart(2, '0')
  const seconds = (totalSeconds.value % 60).toString().padStart(2, '0')
  return `${minutes}:${seconds}`
})

const urgent = computed(() => totalSeconds.value !== null && totalSeconds.value <= 30)
const warning = computed(
  () => totalSeconds.value !== null && totalSeconds.value > 30 && totalSeconds.value <= 60,
)
</script>

<template>
  <div
    class="timer"
    :class="{ 'is-warning': warning || urgent }"
    data-testid="interview-timer"
    role="timer"
    aria-label="剩余总时间"
  >
    <span>{{ label }}</span>
    <small>{{ urgent ? '即将结束' : '剩余' }}</small>
  </div>
</template>
