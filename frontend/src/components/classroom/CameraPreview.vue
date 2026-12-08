<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'

/**
 * Camera preview (09 §6.5). The page owns the acquired stream; this component
 * only attaches it to a muted, inline, autoplaying `<video>`. It fills its
 * positioned wrapper (`.camera-pip` on the classroom stage, `.interview-camera`
 * in the interview room).
 */
const props = withDefaults(
  defineProps<{
    stream?: MediaStream | null
    label?: string
  }>(),
  {
    stream: null,
    label: '摄像头 · 预览',
  },
)

const video = ref<HTMLVideoElement | null>(null)

function attach(): void {
  const element = video.value
  if (!element) {
    return
  }
  try {
    if (element.srcObject !== (props.stream ?? null)) {
      element.srcObject = props.stream ?? null
    }
  } catch {
    // jsdom and some embedded browsers do not implement `srcObject`.
  }
  if (props.stream) {
    try {
      const playing = element.play?.()
      if (playing && typeof playing.catch === 'function') {
        playing.catch(() => undefined)
      }
    } catch {
      // Autoplay policies may reject a programmatic play; the attribute retries.
    }
  }
}

watch(() => props.stream, attach, { immediate: true, flush: 'post' })
onMounted(attach)
</script>

<template>
  <div class="camera-preview">
    <video
      ref="video"
      class="camera-preview__video"
      muted
      autoplay
      playsinline
      data-testid="camera-video"
    />
    <span v-if="!stream" class="camera-preview__placeholder" aria-hidden="true">
      <span class="camera-preview__head"></span>
      <span class="camera-preview__body"></span>
    </span>
    <span class="camera-preview__label">{{ stream ? label : '摄像头未就绪' }}</span>
  </div>
</template>

<style scoped>
.camera-preview {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 0;
  overflow: hidden;
  background: var(--stage-0);
}

.camera-preview__video {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.camera-preview__placeholder {
  position: absolute;
  top: 50%;
  left: 50%;
  width: 74px;
  height: 96px;
  transform: translate(-50%, -50%);
  opacity: 0.5;
}

.camera-preview__head {
  position: absolute;
  top: 0;
  left: 50%;
  width: 40px;
  height: 40px;
  border: 1px solid var(--stage-line-strong);
  border-radius: 50%;
  background: rgba(233, 238, 233, 0.07);
  transform: translateX(-50%);
}

.camera-preview__body {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  height: 52px;
  border: 1px solid var(--stage-line);
  border-radius: 40px 40px 6px 6px;
  background: rgba(233, 238, 233, 0.06);
}

.camera-preview__label {
  position: absolute;
  left: 8px;
  bottom: 6px;
  padding: 2px 7px;
  border-radius: var(--r-pill);
  background: rgba(7, 16, 14, 0.72);
  color: var(--stage-muted);
  font-size: 9px;
  white-space: nowrap;
}
</style>
