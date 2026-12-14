<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'

/**
 * Shared-screen main stage (09 §6.5). The parent positions it inside
 * `.room-screen`; this component only attaches the screen stream.
 */
const props = withDefaults(
  defineProps<{
    stream?: MediaStream | null
  }>(),
  {
    stream: null,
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
  <div class="screen-share">
    <video
      ref="video"
      class="screen-share__video"
      muted
      autoplay
      playsinline
      data-testid="screen-video"
    />
    <span v-if="!stream" class="screen-share__placeholder">等待屏幕共享…</span>
  </div>
</template>

<style scoped>
.screen-share {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  background:
    radial-gradient(ellipse at 50% 20%, rgba(224, 164, 74, 0.08), transparent 55%),
    var(--stage-0);
}

.screen-share__video {
  width: 100%;
  height: 100%;
  /* 课堂舞台按容器铺满；共享画面比例不一致时裁切而不是留黑边。 */
  object-fit: cover;
}

.screen-share__placeholder {
  position: absolute;
  color: var(--stage-muted);
  font-size: 11px;
}
</style>
