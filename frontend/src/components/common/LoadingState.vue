<script setup lang="ts">
/**
 * Shared loading state (FD-04).
 *
 * `role="status"` + `aria-live="polite"` announces loading without stealing
 * focus; the spinner is decorative and hidden from assistive technology.
 */
withDefaults(
  defineProps<{
    text?: string
    inline?: boolean
  }>(),
  {
    text: '加载中…',
    inline: false,
  },
)
</script>

<template>
  <div
    class="app-loading-state"
    :class="{ 'app-loading-state--inline': inline }"
    role="status"
    aria-live="polite"
  >
    <span class="app-loading-state__spinner" aria-hidden="true" />
    <span class="app-loading-state__text">{{ text }}</span>
  </div>
</template>

<style scoped>
.app-loading-state {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 28px 4px;
  color: var(--text-3);
  font-size: 12.5px;
}

.app-loading-state--inline {
  padding: 4px 0;
}

.app-loading-state__spinner {
  width: 16px;
  height: 16px;
  border: 2px solid var(--line);
  border-top-color: var(--brand);
  border-radius: 50%;
  animation: app-loading-spin 0.8s linear infinite;
}

@keyframes app-loading-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
