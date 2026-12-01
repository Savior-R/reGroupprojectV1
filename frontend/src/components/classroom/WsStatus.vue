<script setup lang="ts">
import { computed } from 'vue'
import type { WsFailureReason, WsStatus as WsConnectionStatus } from '../../utils/wsClient'

/**
 * Control-channel connection indicator (05A §8, 09 §6.5).
 *
 * `reconnecting` already carries the seconds left in the grace window, so the
 * component renders the countdown without owning a timer.
 */
const props = defineProps<{
  status: WsConnectionStatus | null
}>()

const FAILURE_LABELS: Record<WsFailureReason, string> = {
  recording_lost: '录制已中断，无法重连',
  reconnect_timeout: '重连超时，连接已断开',
  connect_failed: '连接失败',
}

const label = computed(() => {
  const status = props.status
  if (!status) {
    return '未连接'
  }
  switch (status.status) {
    case 'connecting':
      return '连接中…'
    case 'connected':
      return 'WS 已连接'
    case 'reconnecting':
      return `重连中，剩余 ${status.secondsLeft} 秒`
    case 'failed':
      return `连接失败：${FAILURE_LABELS[status.reason]}`
    default:
      return '未连接'
  }
})

const phase = computed(() => props.status?.status ?? 'idle')
</script>

<template>
  <span
    class="stage-meta__item ws-status"
    :class="{
      'stage-meta__item--ok': phase === 'connected',
      'ws-status--failed': phase === 'failed',
      'ws-status--reconnecting': phase === 'reconnecting',
    }"
    data-testid="ws-status"
    role="status"
  >
    <span class="ws-status__dot" aria-hidden="true" />
    {{ label }}
  </span>
</template>

<style scoped>
.ws-status {
  font-size: 10.5px;
}

.ws-status__dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--stage-muted);
}

.stage-meta__item--ok .ws-status__dot {
  background: var(--stage-green);
}

.ws-status--reconnecting {
  color: var(--stage-amber);
}

.ws-status--reconnecting .ws-status__dot {
  background: var(--stage-amber);
}

.ws-status--failed {
  color: var(--stage-red);
}

.ws-status--failed .ws-status__dot {
  background: var(--stage-red);
}
</style>
