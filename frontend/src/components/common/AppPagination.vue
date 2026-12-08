<script setup lang="ts">
import { computed } from 'vue'

/**
 * Prototype pagination (`.pagination` / `.pagination__btn`). The prototype
 * shows a compact page strip rather than Element Plus' full pager, so list
 * pages keep the reviewed rhythm.
 */
const props = withDefaults(
  defineProps<{
    page: number
    pageSize: number
    total: number
    label?: string
    /** Optional hard cap for page-number navigation (deep pagination). */
    maxPage?: number
  }>(),
  {
    label: '分页',
    maxPage: 0,
  },
)

const emit = defineEmits<{
  'update:page': [page: number]
}>()

const pageCount = computed(() => {
  const natural = Math.max(1, Math.ceil(props.total / Math.max(1, props.pageSize)))
  return props.maxPage > 0 ? Math.min(natural, Math.max(1, props.maxPage)) : natural
})

const pages = computed(() => {
  const count = pageCount.value
  const current = props.page
  const start = Math.max(1, Math.min(current - 2, count - 4))
  const end = Math.min(count, start + 4)
  return Array.from({ length: Math.max(0, end - start + 1) }, (_, index) => start + index)
})

function go(page: number): void {
  if (page < 1 || page > pageCount.value || page === props.page) {
    return
  }
  emit('update:page', page)
}
</script>

<template>
  <div class="pagination" :aria-label="label">
    <button
      type="button"
      class="pagination__btn"
      :disabled="page <= 1"
      aria-label="上一页"
      @click="go(page - 1)"
    >
      ‹
    </button>
    <button
      v-for="value in pages"
      :key="value"
      type="button"
      class="pagination__btn"
      :class="{ 'is-active': value === page }"
      :aria-current="value === page ? 'page' : undefined"
      @click="go(value)"
    >
      {{ value }}
    </button>
    <button
      type="button"
      class="pagination__btn"
      :disabled="page >= pageCount"
      aria-label="下一页"
      @click="go(page + 1)"
    >
      ›
    </button>
    <span class="pagination__info">{{ total }} 条</span>
  </div>
</template>
