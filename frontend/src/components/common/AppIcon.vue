<script setup lang="ts">
import { computed } from 'vue'
import { ICON_PATHS } from './iconPaths'

/**
 * Prototype icon renderer.
 *
 * The static prototype injects hand-authored 24×24 stroke icons from
 * `assets/site.js`; this component keeps the same geometry so the Vue pages and
 * the prototype read as one system. The wrapper keeps `data-icon` so the
 * shared prototype CSS applies the same sizing rules.
 */
const props = withDefaults(
  defineProps<{
    name: string
    label?: string
  }>(),
  {
    label: '',
  },
)

const body = computed(() => ICON_PATHS[props.name] ?? '')
</script>

<template>
  <span
    v-if="body"
    data-icon
    :data-icon-name="name"
    :role="label ? 'img' : undefined"
    :aria-label="label || undefined"
    :aria-hidden="label ? undefined : 'true'"
  >
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.7"
      stroke-linecap="round"
      stroke-linejoin="round"
      focusable="false"
      v-html="body"
    />
  </span>
</template>
