<script setup lang="ts">
import AppIcon from './AppIcon.vue'

/**
 * Shared empty state (FD-04), rendered with the prototype `.empty` component.
 */
withDefaults(
  defineProps<{
    description?: string
    title?: string
    icon?: string
  }>(),
  {
    description: '暂无数据',
    title: '',
    icon: 'layers',
  },
)
</script>

<template>
  <div class="empty" role="status">
    <span class="empty__icon" aria-hidden="true">
      <AppIcon :name="icon" />
    </span>
    <div v-if="title" class="empty__title">{{ title }}</div>
    <p class="empty__text">{{ description }}</p>
    <slot />
  </div>
</template>
