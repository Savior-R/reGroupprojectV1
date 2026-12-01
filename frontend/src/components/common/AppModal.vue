<script setup lang="ts">
import { onUnmounted, watch } from 'vue'
import AppIcon from './AppIcon.vue'

/**
 * Prototype modal (`.modal` + `.overlay`). Unlike Element Plus dialogs it keeps
 * the paper/ink chrome, serif title, 24px body rhythm and the same footer bar
 * used throughout `docs/prototype`.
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
      <div
        class="modal is-open"
        :class="{ 'modal--wide': wide }"
        role="dialog"
        aria-modal="true"
        :aria-label="title"
      >
        <div class="modal__head">
          <div>
            <div class="drawer__title">{{ title }}</div>
            <div v-if="subtitle" class="drawer__sub">{{ subtitle }}</div>
          </div>
          <button type="button" class="icon-btn" aria-label="关闭" @click="close">
            <AppIcon name="x" />
          </button>
        </div>
        <div class="modal__body">
          <slot />
        </div>
        <div v-if="$slots.footer" class="modal__foot">
          <slot name="footer" />
        </div>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.overlay {
  display: grid;
  place-items: center;
}

.modal {
  position: relative;
  top: auto;
  left: auto;
  transform: none;
}

.modal.is-open {
  transform: none;
}

.modal.modal--wide {
  width: min(880px, 96vw);
}
</style>
