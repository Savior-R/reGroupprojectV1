<script setup lang="ts">
import AppIcon from './AppIcon.vue'

/**
 * Shared error state (FD-04), rendered with the prototype alert component.
 */
withDefaults(
  defineProps<{
    title?: string
    message?: string
    code?: string
    retryLabel?: string
  }>(),
  {
    title: '加载失败',
    message: '',
    code: '',
    retryLabel: '重试',
  },
)

defineEmits<{
  retry: []
}>()
</script>

<template>
  <div class="alert alert--danger app-error-state" role="alert">
    <AppIcon name="alert-triangle" />
    <div class="app-error-state__main">
      <div class="alert__title">{{ title }}</div>
      <p v-if="message" class="app-error-state__message">{{ message }}</p>
      <p v-if="code" class="app-error-state__code">错误码：{{ code }}</p>
      <button type="button" class="btn btn--secondary btn--sm" @click="$emit('retry')">
        {{ retryLabel }}
      </button>
      <slot />
    </div>
  </div>
</template>

<style scoped>
.app-error-state {
  margin: 12px 0;
}

.app-error-state__main {
  min-width: 0;
  flex: 1;
}

.app-error-state__message {
  margin: 4px 0;
}

.app-error-state__code {
  margin: 4px 0;
  font-size: 11px;
  opacity: 0.8;
}

.app-error-state .btn {
  margin-top: 10px;
}
</style>
