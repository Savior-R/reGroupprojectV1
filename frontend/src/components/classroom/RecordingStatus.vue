<script setup lang="ts">
import { computed } from 'vue'
import type { StreamType } from '../../types/recording'
import type { UploadProgress } from '../../utils/recorderUploader'

/**
 * Per-stream recording/upload indicator (05B §4, 09 §6.5).
 *
 * Rendered as prototype stage-meta items. The page owns uploader progress;
 * interview pages pass `['camera', 'audio']` because no screen is acquired.
 */
const props = withDefaults(
  defineProps<{
    streams: Partial<Record<StreamType, UploadProgress>>
    streamTypes?: readonly StreamType[]
  }>(),
  {
    streamTypes: () => ['camera', 'screen', 'audio'],
  },
)

const STREAM_META: ReadonlyArray<{ type: StreamType; name: string }> = [
  { type: 'camera', name: '摄像头' },
  { type: 'screen', name: '屏幕' },
  { type: 'audio', name: '麦克风' },
]

const STATUS_LABELS: Record<UploadProgress['status'] | 'idle', string> = {
  idle: '未开始',
  uploading: '上传中',
  completed: '已完成',
  failed: '失败',
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) {
    return `${bytes} B`
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(0)} KB`
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

const rows = computed(() =>
  STREAM_META.filter((meta) => props.streamTypes.includes(meta.type)).map((meta) => {
    const progress = props.streams[meta.type] ?? null
    const status = progress?.status ?? 'idle'
    const percent =
      progress && progress.totalBytes > 0
        ? Math.min(100, Math.round((progress.uploadedBytes / progress.totalBytes) * 100))
        : null
    const buffered = progress?.bufferedBytes ?? 0
    const captureOnly = status === 'uploading' && buffered > 0 && (progress?.uploadedBytes ?? 0) === 0
    return {
      ...meta,
      status,
      statusLabel: captureOnly ? '录制中' : STATUS_LABELS[status],
      percent: captureOnly ? null : percent,
      bufferedLabel: buffered > 0 ? `已缓存 ${formatBytes(buffered)}` : null,
    }
  }),
)
</script>

<template>
  <div class="recording-status" data-testid="recording-status">
    <span
      v-for="row in rows"
      :key="row.type"
      class="stage-meta__item recording-status__item"
      :class="{
        'stage-meta__item--ok': row.status === 'completed',
        'recording-status__item--failed': row.status === 'failed',
      }"
      :data-testid="`recording-${row.type}`"
    >
      <span class="recording-status__dot" aria-hidden="true"></span>
      <span class="recording-status__label">{{ row.name }}</span>
      <span class="recording-status__state">{{ row.statusLabel }}</span>
      <span v-if="row.percent !== null" class="recording-status__percent">{{ row.percent }}%</span>
      <span v-if="row.bufferedLabel" class="recording-status__buffered">{{ row.bufferedLabel }}</span>
    </span>
  </div>
</template>

<style scoped>
.recording-status {
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.recording-status__item {
  gap: 5px;
  font-size: 10.5px;
}

.recording-status__dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--stage-amber);
}

.recording-status__item--failed {
  color: var(--stage-red);
}

.recording-status__item--failed .recording-status__dot {
  background: var(--stage-red);
}

.recording-status__percent,
.recording-status__buffered {
  color: var(--stage-faint);
  font-family: var(--font-mono);
  font-size: 8.5px;
}
</style>
