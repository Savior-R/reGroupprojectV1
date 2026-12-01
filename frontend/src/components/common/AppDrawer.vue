<script setup lang="ts">
import { onUnmounted, watch } from 'vue'
import AppIcon from './AppIcon.vue'

/**
 * Prototype drawer (`.drawer` + `.overlay`), used for scoring, student details,
 * course metadata and other contextual editing panels.
 */
const props = withDefaults(
  defineProps<{
    modelValue: boolean
    title: string
    subtitle?: string
    wide?: boolean
  }>(),
  {
    subtitle: '',
    wide: false,
  },
)

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  close: []
}>()

function close(): void {
  emit('update:modelValue', false)
  emit('close')
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && props.modelValue) {
    close()
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (typeof document === 'undefined') {
      return
    }
    if (open) {
      document.body.classList.add('has-overlay')
      document.addEventListener('keydown', onKeydown)
    } else {
      document.body.classList.remove('has-overlay')
      document.removeEventListener('keydown', onKeydown)
    }
  },
  { immediate: true },
)

onUnmounted(() => {
  if (typeof document === 'undefined') {
    return
  }
  document.body.classList.remove('has-overlay')
  document.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <Teleport to="body">
    <div v-if="modelValue" class="overlay is-open" @click.self="close">
      <aside
        class="drawer is-open"
        :class="{ 'drawer--wide': wide }"
        role="dialog"
        aria-modal="true"
        :aria-label="title"
      >
        <div class="drawer__head">
          <div>
            <div class="drawer__title">{{ title }}</div>
            <div v-if="subtitle" class="drawer__sub">{{ subtitle }}</div>
          </div>
          <button type="button" class="icon-btn" aria-label="关闭" @click="close">
            <AppIcon name="x" />
          </button>
        </div>
        <div class="drawer__body">
          <slot />
        </div>
        <div v-if="$slots.footer" class="drawer__foot">
          <slot name="footer" />
        </div>
      </aside>
    </div>
  </Teleport>
</template>
