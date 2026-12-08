<script setup lang="ts">
import AppIcon from '../common/AppIcon.vue'
import { formatClock } from '../../utils/replayFormat'

/**
 * Replay transport controls (05B §7.3, 09 §10.4).
 *
 * Presentational only: the player owns the media elements and turns these
 * events into play / pause / seek / rate / volume / fullscreen actions.
 */
withDefaults(
  defineProps<{
    playing: boolean
    currentTimeMs: number
    durationMs: number
    rate?: number
    volume?: number
  }>(),
  {
    rate: 1,
    volume: 1,
  },
)

const emit = defineEmits<{
  toggle: []
  seek: [timeMs: number]
  rate: [value: number]
  volume: [value: number]
  fullscreen: []
}>()

const RATES = [0.5, 1, 1.5, 2] as const

function onSeek(event: Event): void {
  emit('seek', Number((event.target as HTMLInputElement).value))
}

function onRate(event: Event): void {
  emit('rate', Number((event.target as HTMLSelectElement).value))
}

function onVolume(event: Event): void {
  emit('volume', Number((event.target as HTMLInputElement).value))
}
</script>

<template>
  <div class="player__controls replay-controls" role="toolbar" aria-label="回放控制">
    <button
      type="button"
      class="player__play replay-controls__play"
      :aria-label="playing ? '暂停' : '播放'"
      data-testid="replay-toggle"
      @click="emit('toggle')"
    >
      <AppIcon :name="playing ? 'pause' : 'play'" />
      <span class="sr-only">{{ playing ? '暂停' : '播放' }}</span>
    </button>

    <span class="player__time" data-testid="replay-time">
      {{ formatClock(currentTimeMs) }} <span>/ {{ formatClock(durationMs) }}</span>
    </span>

    <input
      class="player__seek replay-controls__seek"
      type="range"
      min="0"
      :max="Math.max(durationMs, 0)"
      step="100"
      :value="Math.min(currentTimeMs, Math.max(durationMs, 0))"
      aria-label="播放进度"
      data-testid="replay-seek"
      @input="onSeek"
    >

    <span class="spacer"></span>

    <label class="replay-controls__field">
      <select
        class="player__speed replay-controls__select"
        :value="String(rate)"
        aria-label="播放倍速"
        data-testid="replay-rate"
        @change="onRate"
      >
        <option v-for="value in RATES" :key="value" :value="String(value)">
          {{ value }}×
        </option>
      </select>
    </label>

    <label class="icon-btn replay-controls__volume-field" aria-label="音量">
      <AppIcon name="volume" />
      <input
        class="replay-controls__volume"
        type="range"
        min="0"
        max="1"
        step="0.05"
        :value="volume"
        aria-label="音量"
        data-testid="replay-volume"
        @input="onVolume"
      >
    </label>

    <button
      type="button"
      class="icon-btn replay-controls__fullscreen"
      aria-label="全屏"
      data-testid="replay-fullscreen"
      @click="emit('fullscreen')"
    >
      <AppIcon name="fullscreen" />
    </button>
  </div>
</template>

<style scoped>
.replay-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 8px 0 0;
}

.replay-controls__play {
  gap: 5px;
}

.replay-controls__play [data-icon] > svg {
  width: 14px;
  height: 14px;
}

.replay-controls__seek {
  min-width: 100px;
  flex: 1;
  accent-color: var(--stage-amber);
}

.replay-controls__field,
.replay-controls__volume-field {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.replay-controls__select {
  height: 28px;
  padding: 0 8px;
  border: 1px solid var(--stage-line-strong);
  border-radius: var(--r-xs);
  background: var(--stage-2);
  color: var(--stage-muted);
  font-size: 9.5px;
}

.replay-controls__volume {
  width: 70px;
  accent-color: var(--stage-amber);
}

.replay-controls__fullscreen {
  width: 30px;
  height: 30px;
}

.replay-controls__fullscreen [data-icon] > svg {
  width: 15px;
  height: 15px;
}
</style>
