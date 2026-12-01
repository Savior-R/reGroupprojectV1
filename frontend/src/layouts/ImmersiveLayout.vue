<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import AppIcon from '../components/common/AppIcon.vue'

/**
 * Immersive shell for classroom / interview / replay pages, matching the
 * prototype `stage-shell` / `stage-bar` markup. The stage theme is activated by
 * putting `stage` on `<body>`; removing it on unmount restores the paper theme.
 */
const props = withDefaults(
  defineProps<{
    title: string
    subtitle?: string
    /** Navigate here after emitting `back`; omit to let the page handle it. */
    backTo?: string
    backLabel?: string
    exitLabel?: string
    exitConfirm?: boolean
    exitConfirmText?: string
  }>(),
  {
    subtitle: '',
    backLabel: '返回',
    exitLabel: '退出',
    exitConfirm: true,
    exitConfirmText: '退出后本次试讲将结束，确定退出吗？',
  },
)

const emit = defineEmits<{
  back: []
  exit: []
}>()

const router = useRouter()

function goBack(): void {
  emit('back')
  if (props.backTo) {
    void router.push(props.backTo)
  }
}

async function requestExit(): Promise<void> {
  if (!props.exitConfirm) {
    emit('exit')
    return
  }
  try {
    await ElMessageBox.confirm(props.exitConfirmText, '退出确认', {
      confirmButtonText: '退出',
      cancelButtonText: '继续',
      type: 'warning',
    })
    emit('exit')
  } catch {
    // The user cancelled; stay in the session.
  }
}

onMounted(() => document.body.classList.add('stage'))
onUnmounted(() => document.body.classList.remove('stage'))
</script>

<template>
  <div class="stage-shell">
    <header class="stage-bar">
      <button type="button" class="stage-bar__back" @click="goBack">
        <AppIcon name="arrow-left" />
        {{ backLabel }}
      </button>
      <div class="stage-bar__brand">
        <span class="seal seal--sm" aria-hidden="true">三</span>
        <span>三尺讲台</span>
      </div>
      <div class="stage-title">
        {{ title }}
        <span v-if="subtitle" class="stage-title__sub">{{ subtitle }}</span>
      </div>
      <div class="stage-meta">
        <slot name="status" />
      </div>
      <div class="stage-bar__actions">
        <slot name="actions" />
        <button type="button" class="btn btn--danger btn--sm" @click="requestExit">
          <AppIcon name="x" />
          {{ exitLabel }}
        </button>
      </div>
      <div class="stage-bar__progress" aria-hidden="true"><i></i></div>
    </header>

    <div class="immersive-content">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.immersive-content {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
  overflow: auto;
}
</style>
