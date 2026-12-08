<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getToken } from '../../api/auth'
import { decodeJwt, hasRole } from '../../api/jwt'
import { searchGlobal } from '../../api/search'
import type { SearchItem, SearchResponse, SearchType, SearchTypeFilter } from '../../api/search'
import AppIcon from '../../components/common/AppIcon.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { useSearchStore } from '../../stores/search'
import { ApiError } from '../../types/api'
import { highlighted, renderHighlight } from '../../utils/highlight'

/** M10 搜索结果页（09 §M10 / 18 §7）。 */

interface TypeMeta {
  type: SearchType
  label: string
  icon: string
}

const TYPE_META: Record<SearchType, TypeMeta> = {
  course: { type: 'course', label: '课程', icon: 'book' },
  task: { type: 'task', label: '任务', icon: 'clipboard' },
  report: { type: 'report', label: '报告', icon: 'file' },
  question: { type: 'question', label: '题库', icon: 'layers' },
  template: { type: 'template', label: '训练模板', icon: 'sparkles' },
}
const TYPE_ORDER: SearchType[] = ['course', 'task', 'report', 'question', 'template']

const route = useRoute()
const router = useRouter()
const searchStore = useSearchStore()

const claims = computed(() => decodeJwt(getToken()))
const isStudent = computed(() => hasRole(claims.value, 'student'))
const isTeacher = computed(() => hasRole(claims.value, 'teacher'))
const canSearch = computed(() => isStudent.value || isTeacher.value)

const availableTypes = computed<TypeMeta[]>(() => {
  return TYPE_ORDER
    .map((type) => TYPE_META[type])
    .filter((meta) => {
      if (meta.type === 'report') {
        return isStudent.value
      }
      if (meta.type === 'question') {
        return isTeacher.value
      }
      return true
    })
})

const PAGE_SIZE = 10
/** Matches the backend's 10,000-row `max-result-window`. */
const MAX_DIRECT_PAGE = 1000

const query = ref('')
const typeFilter = ref<SearchTypeFilter>('all')
const page = ref(1)
const size = ref(PAGE_SIZE)
const cursor = ref('')
const nextCursor = ref('')
const deepHistory = ref<Array<{ page: number; cursor: string }>>([])
const jumpPage = ref('')
const response = ref<SearchResponse | null>(null)
const loading = ref(false)
const errorMessage = ref('')
const errorCode = ref('')
const errorTitle = ref('搜索失败')
let requestId = 0

const deepMode = computed(() => page.value > MAX_DIRECT_PAGE)
const hasMore = computed(() => response.value?.has_more ?? false)
const canDeepNext = computed(() => hasMore.value && nextCursor.value.length > 0)

const filters = computed(() => {
  const counts = new Map<SearchType, number>()
  for (const group of response.value?.groups ?? []) {
    counts.set(group.type, group.total)
  }
  return [
    {
      type: 'all' as const,
      label: '全部',
      icon: 'search',
      count: response.value?.total ?? 0,
    },
    ...availableTypes.value.map((meta) => ({
      ...meta,
      count: counts.get(meta.type) ?? 0,
    })),
  ]
})

const nonEmptyGroups = computed(() =>
  (response.value?.groups ?? []).filter((group) => group.items.length > 0),
)

const total = computed(() => response.value?.total ?? 0)
const directPageLimit = computed(() =>
  Math.max(1, Math.min(MAX_DIRECT_PAGE, Math.ceil(total.value / size.value))),
)
const hasQuery = computed(() => query.value.trim().length > 0)
const hotRole = computed<'student' | 'teacher'>(() =>
  isTeacher.value ? 'teacher' : 'student',
)
const hotSearches = computed(() => searchStore.hot(hotRole.value))

function isSearchType(value: string): value is SearchType {
  return Object.prototype.hasOwnProperty.call(TYPE_META, value)
}

function queryText(value: unknown): string {
  if (typeof value === 'string') {
    return value
  }
  if (Array.isArray(value) && typeof value[0] === 'string') {
    return value[0]
  }
  return ''
}

function pageNumber(value: unknown): number {
  const parsed = Number(queryText(value))
  return Number.isFinite(parsed) && parsed >= 1 ? Math.floor(parsed) : 1
}

function applyRoute(): void {
  const rawQuery = queryText(route.query.q).trim()
  const rawType = queryText(route.query.type)
  const rawCursor = queryText(route.query.cursor)
  query.value = rawQuery
  typeFilter.value = rawType && isSearchType(rawType)
    && availableTypes.value.some((meta) => meta.type === rawType)
    ? rawType
    : 'all'
  page.value = pageNumber(route.query.page)
  cursor.value = rawCursor
  nextCursor.value = ''
  // A deep page must carry its cursor in the URL. If someone hand-edits a
  // page number beyond the direct window, fall back to the last direct page
  // instead of sending a request the backend will reject.
  if (page.value > MAX_DIRECT_PAGE && !rawCursor) {
    page.value = MAX_DIRECT_PAGE
  }

  if (!canSearch.value || !rawQuery) {
    response.value = null
    loading.value = false
    errorMessage.value = ''
    errorCode.value = ''
    return
  }
  void load()
}

async function load(): Promise<void> {
  if (!canSearch.value || !query.value.trim()) {
    return
  }
  const current = ++requestId
  loading.value = true
  errorMessage.value = ''
  errorCode.value = ''
  errorTitle.value = '搜索失败'
  try {
    const result = await searchGlobal({
      q: query.value.trim(),
      type: typeFilter.value,
      page: page.value,
      size: size.value,
      cursor: cursor.value || undefined,
    })
    if (current !== requestId) {
      return
    }
    response.value = result
    nextCursor.value = result.next_cursor ?? ''
    searchStore.remember(query.value)
  } catch (error) {
    if (current !== requestId) {
      return
    }
    response.value = null
    const apiError = error instanceof ApiError ? error : null
    errorMessage.value = apiError?.message || '搜索暂不可用，请稍后再试。'
    errorCode.value = apiError?.code ?? ''
    errorTitle.value = apiError?.code === 'SEARCH_UNAVAILABLE'
      ? '搜索暂不可用'
      : '搜索失败'
  } finally {
    if (current === requestId) {
      loading.value = false
    }
  }
}

function routeQuery(next: {
  q?: string
  type?: SearchTypeFilter
  page?: number
  cursor?: string
}): Record<string, string> {
  const nextQuery = (next.q ?? query.value).trim()
  const nextType = next.type ?? typeFilter.value
  const nextPage = next.page ?? page.value
  if (!nextQuery) {
    return nextType === 'all' ? {} : { type: nextType }
  }
  const nextCursor = next.cursor !== undefined
    ? next.cursor
    : nextPage > MAX_DIRECT_PAGE
      ? cursor.value
      : ''
  return {
    q: nextQuery,
    ...(nextType !== 'all' ? { type: nextType } : {}),
    ...(nextPage > 1 ? { page: String(nextPage) } : {}),
    ...(nextPage > MAX_DIRECT_PAGE && nextCursor ? { cursor: nextCursor } : {}),
  }
}

function sameRoute(target: Record<string, string>): boolean {
  return route.name === 'search'
    && queryText(route.query.q) === (target.q ?? '')
    && (queryText(route.query.type) || 'all') === (target.type ?? 'all')
    && pageNumber(route.query.page) === pageNumber(target.page)
    && (queryText(route.query.cursor) || '') === (target.cursor ?? '')
}

function navigate(next: {
  q?: string
  type?: SearchTypeFilter
  page?: number
  cursor?: string
}): void {
  const target = routeQuery(next)
  const same = sameRoute(target)
  query.value = (next.q ?? query.value).trim()
  typeFilter.value = next.type ?? typeFilter.value
  page.value = next.page ?? page.value
  if (next.page === 1) {
    deepHistory.value = []
  }
  if (next.cursor !== undefined) {
    cursor.value = next.cursor
  } else if (next.page !== undefined && next.page <= MAX_DIRECT_PAGE) {
    cursor.value = ''
  }
  if (same) {
    void load()
    return
  }
  void router.push({ name: 'search', query: target })
}

function submitSearch(): void {
  if (!query.value.trim()) {
    return
  }
  navigate({ q: query.value, type: typeFilter.value, page: 1 })
}

function selectType(next: SearchTypeFilter): void {
  if (next === typeFilter.value) {
    return
  }
  navigate({ type: next, page: 1 })
}

function runChip(value: string): void {
  query.value = value
  navigate({ q: value, type: 'all', page: 1 })
}

function changePage(next: number): void {
  if (next <= MAX_DIRECT_PAGE) {
    deepHistory.value = []
    navigate({ page: next, cursor: '' })
    return
  }
  // From the last direct page the only valid next request is the cursor
  // returned by that response. AppPagination is capped at MAX_DIRECT_PAGE, so
  // this branch is mainly a safety net for programmatic changes.
  if (next === page.value + 1 && nextCursor.value) {
    deepHistory.value = [...deepHistory.value, { page: page.value, cursor: cursor.value }]
    navigate({ page: next, cursor: nextCursor.value })
  }
}

function deepNext(): void {
  if (!canDeepNext.value) {
    return
  }
  deepHistory.value = [...deepHistory.value, { page: page.value, cursor: cursor.value }]
  navigate({ page: page.value + 1, cursor: nextCursor.value })
}

function deepPrev(): void {
  const previous = deepHistory.value.pop()
  if (previous) {
    navigate({ page: previous.page, cursor: previous.cursor })
    return
  }
  if (page.value > 1) {
    navigate({ page: Math.min(page.value - 1, MAX_DIRECT_PAGE), cursor: '' })
  }
}

function jumpToPageValue(target: number): void {
  if (!Number.isFinite(target)) {
    return
  }
  const next = Math.min(Math.max(1, Math.floor(target)), directPageLimit.value)
  jumpPage.value = String(next)
  deepHistory.value = []
  navigate({ page: next, cursor: '' })
}

function jumpToPage(): void {
  const parsed = Number(jumpPage.value)
  if (!Number.isFinite(parsed)) {
    return
  }
  jumpToPageValue(parsed)
}

function rememberCurrent(): void {
  searchStore.remember(query.value)
}

function clearRecent(): void {
  searchStore.clearRecent()
}

function descriptionHtml(item: SearchItem): string {
  const fragment = item.highlight?.description || item.highlight?.body
  return renderHighlight(fragment || item.description)
}

function typeLabel(type: SearchType): string {
  return TYPE_META[type]?.label ?? type
}

function iconFor(type: SearchType): string {
  return TYPE_META[type]?.icon ?? 'search'
}

function metaText(item: SearchItem): string {
  const meta = item.meta ?? {}
  const parts: string[] = []
  const push = (value: unknown) => {
    if (value === null || value === undefined) {
      return
    }
    const text = String(value).trim()
    if (text) {
      parts.push(text)
    }
  }
  switch (item.type) {
    case 'course':
      push(meta.code)
      if (Array.isArray(meta.teacher_names)) {
        push(meta.teacher_names.join('、'))
      }
      if (Array.isArray(meta.major_names)) {
        push(meta.major_names.join('、'))
      }
      break
    case 'task':
      push(meta.course_name)
      break
    case 'report':
      if (meta.final_score !== null && meta.final_score !== undefined) {
        push(`${meta.final_score} 分`)
      }
      break
    case 'question':
      push(meta.category_name)
      break
    case 'template':
      push(meta.training_level === 'mock_exam' ? '模拟考试' : meta.training_level === 'progressive' ? '进阶训练' : '')
      break
  }
  return parts.join(' · ')
}

function actionLabel(item: SearchItem): string {
  if (item.type === 'course') {
    return isStudent.value ? '查看并加入' : '查看课程'
  }
  return item.type === 'task' ? '打开任务' : item.type === 'report' ? '查看报告' : '打开'
}

watch(
  () => [route.query.q, route.query.type, route.query.page, route.query.cursor],
  () => applyRoute(),
  { immediate: true },
)
</script>

<template>
  <main class="page search-page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">SEARCH · M10</p>
        <h1 class="page-title">搜索</h1>
        <p class="page-lead">
          一个入口搜索课程、任务、报告、题库和训练模板；结果按当前账号的权限裁剪，跨校内容不会出现。
        </p>
      </div>
    </header>

    <div v-if="!canSearch" class="alert alert--note search-admin-disabled" role="alert">
      <AppIcon name="info" />
      <div>
        <div class="alert__title">管理员端暂不启用全局搜索</div>
        <span>按本轮范围，管理员不设置搜索入口；请使用学校与组织、教师管理、课程管理页面的列表与筛选。</span>
      </div>
    </div>

    <template v-else>
      <form class="search-box" role="search" @submit.prevent="submitSearch">
        <AppIcon name="search" />
        <input
          v-model="query"
          type="search"
          autocomplete="off"
          placeholder="搜索课程、任务、报告、题库、训练模板…"
          aria-label="全局搜索"
        />
        <kbd>Enter</kbd>
      </form>

      <div class="search-layout">
        <aside class="search-side">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">搜索范围</h2>
                <p class="card-sub">按当前身份可用</p>
              </div>
            </div>
            <div class="card-body">
              <button
                v-for="filter in filters"
                :key="filter.type"
                type="button"
                class="search-filter"
                :class="{ 'is-active': typeFilter === filter.type }"
                @click="selectType(filter.type)"
              >
                <span class="search-filter__icon"><AppIcon :name="filter.icon" /></span>
                <span class="search-filter__label">{{ filter.label }}</span>
                <span class="search-filter__count">{{ filter.count }}</span>
              </button>
            </div>
          </section>

          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">最近搜索</h2>
              </div>
              <button
                v-if="searchStore.recent.length"
                type="button"
                class="btn btn--ghost btn--xs"
                @click="clearRecent"
              >
                清空
              </button>
            </div>
            <div class="card-body">
              <div v-if="searchStore.recent.length" class="search-chips">
                <button
                  v-for="value in searchStore.recent"
                  :key="value"
                  type="button"
                  class="chip"
                  @click="runChip(value)"
                >
                  {{ value }}
                </button>
              </div>
              <span v-else class="field-hint">暂无最近搜索</span>
            </div>
          </section>

          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">热门搜索</h2>
              </div>
            </div>
            <div class="card-body">
              <div class="search-chips">
                <button
                  v-for="value in hotSearches"
                  :key="value"
                  type="button"
                  class="chip"
                  @click="runChip(value)"
                >
                  {{ value }}
                </button>
              </div>
            </div>
          </section>
        </aside>

        <section class="card search-result-panel">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">搜索结果</h2>
              <p class="card-sub">
                <template v-if="hasQuery">“{{ query }}” · 当前身份 {{ isTeacher ? '教师' : '学生' }}</template>
                <template v-else>输入关键词开始搜索</template>
              </p>
            </div>
            <span v-if="hasQuery && !loading && !errorMessage" class="search-result-count">
              {{ total }} 条结果
            </span>
          </div>

          <div class="card-body">
            <LoadingState v-if="loading" text="搜索中…" />
            <ErrorState
              v-else-if="errorMessage"
              :title="errorTitle"
              :message="errorMessage"
              :code="errorCode"
              @retry="load"
            />

            <div v-else-if="!hasQuery" class="search-discovery">
              <p class="search-discovery__lead">
                当前身份：<strong>{{ isTeacher ? '教师' : '学生' }}</strong>。可以搜索课程名、任务名、报告关键词、题库内容或训练模板。
              </p>
              <div class="search-discovery__label">快捷范围</div>
              <div class="search-discovery__types">
                <button
                  v-for="meta in availableTypes"
                  :key="meta.type"
                  type="button"
                  class="search-type"
                  @click="selectType(meta.type)"
                >
                  <span class="search-type__icon"><AppIcon :name="meta.icon" /></span>
                  <span class="search-type__label">{{ meta.label }}</span>
                </button>
              </div>
            </div>

            <EmptyState
              v-else-if="response && total === 0"
              icon="search"
              :title="`没有找到「${query}」`"
              description="试试课程名、任务名、学生姓名、报告关键词，或切换搜索范围。"
            />

            <div v-else-if="response">
              <section
                v-for="group in nonEmptyGroups"
                :key="group.type"
                class="search-group"
              >
                <div class="search-group__head">
                  <div class="search-group__title">
                    <AppIcon :name="iconFor(group.type)" />
                    {{ group.label }}
                  </div>
                  <span class="search-group__count">{{ group.total }} 条</span>
                </div>
                <router-link
                  v-for="item in group.items"
                  :key="`${item.type}:${item.id}`"
                  :to="item.url"
                  class="search-card"
                  @click="rememberCurrent"
                >
                  <span class="search-card__icon"><AppIcon :name="iconFor(item.type)" /></span>
                  <span class="search-card__main">
                    <span
                      class="search-card__title"
                      v-html="highlighted(item, 'title', item.title)"
                    ></span>
                    <span
                      class="search-card__desc"
                      v-html="descriptionHtml(item)"
                    ></span>
                    <span class="search-card__meta">
                      <span class="badge badge--outline">{{ typeLabel(item.type) }}</span>
                      <span>{{ metaText(item) }}</span>
                    </span>
                  </span>
                  <span class="search-card__go">
                    {{ actionLabel(item) }}
                    <AppIcon name="arrow-right" />
                  </span>
                </router-link>
              </section>
            </div>

            <AppPagination
              v-if="response && total > size && !deepMode"
              :page="page"
              :page-size="size"
              :total="total"
              :max-page="MAX_DIRECT_PAGE"
              label="搜索结果分页"
              @update:page="changePage"
            />

            <form
              v-if="response && total > size && !deepMode"
              class="search-page-jump"
              @submit.prevent="jumpToPage"
            >
              <label class="search-page-jump__label" for="search-page-jump">跳至页</label>
              <input
                id="search-page-jump"
                v-model="jumpPage"
                type="number"
                min="1"
                :max="directPageLimit"
                inputmode="numeric"
                placeholder="1"
              />
              <button type="submit" class="btn btn--ghost btn--xs">跳转</button>
              <button
                v-if="total > MAX_DIRECT_PAGE * size && page < MAX_DIRECT_PAGE"
                type="button"
                class="btn btn--ghost btn--xs"
                @click="jumpToPageValue(directPageLimit)"
              >
                直达深分页起点（第 {{ directPageLimit }} 页）
              </button>
              <span v-if="total > MAX_DIRECT_PAGE * size" class="search-page-jump__hint">
                普通分页最多 {{ MAX_DIRECT_PAGE }} 页；更深页用游标“下一页”
              </span>
            </form>

            <!-- 超过 ES result window 后不再用 from+size，而是 search_after 游标。 -->
            <div
              v-if="response && (deepMode || (hasMore && page >= MAX_DIRECT_PAGE))"
              class="search-deep-pager"
              aria-label="深分页导航"
            >
              <button
                type="button"
                class="pagination__btn"
                :disabled="page <= 1"
                @click="deepPrev"
              >
                ‹ 上一页
              </button>
              <span class="search-deep-pager__info">
                <template v-if="deepMode">深分页模式 · 第 {{ page }} 页</template>
                <template v-else>普通分页已到第 {{ MAX_DIRECT_PAGE }} 页</template>
              </span>
              <button
                type="button"
                class="pagination__btn"
                :disabled="!canDeepNext"
                @click="deepNext"
              >
                下一页 ›
              </button>
            </div>
          </div>
        </section>
      </div>
    </template>
  </main>
</template>

<style scoped src="../../styles/pages/search.css"></style>
