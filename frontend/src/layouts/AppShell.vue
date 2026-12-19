<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getToken, me, setToken } from '../api/auth'
import type { AccountView } from '../api/auth'
import { decodeJwt, hasRole, isAdmin, isSystemAdmin, rolesOf } from '../api/jwt'
import type { Role } from '../api/jwt'
import { getCourse } from '../api/courses'
import type { CourseDetailView } from '../api/courses'
import { markNotificationRead } from '../api/chat'
import type { NotificationItem } from '../api/chat'
import { searchGlobal } from '../api/search'
import type { SearchItem, SearchResponse, SearchType, SearchTypeFilter } from '../api/search'
import AppIcon from '../components/common/AppIcon.vue'
import EmptyState from '../components/common/EmptyState.vue'
import LoadingState from '../components/common/LoadingState.vue'
import { useChatStore } from '../stores/chat'
import { useSearchStore } from '../stores/search'
import { ApiError } from '../types/api'
import { renderHighlight } from '../utils/highlight'

/**
 * Application shell matching the static prototype (prototype `assets/site.js`
 * header + `site.css` `.app-header` / `.context-bar`).
 *
 * Navigation is role-derived but uses the prototype's exact labels and order:
 * students see 课程 / 任务 / 训练 / 我的成绩; teachers see 课程 / 题库 /
 * 训练模板; administrators see 学校与组织 / 教师管理 / 课程管理.
 */

interface NavItem {
  path: string
  label: string
}

interface ContextLink {
  path: string
  label: string
}

const route = useRoute()
const router = useRouter()
const claims = computed(() => decodeJwt(getToken()))
const account = ref<AccountView | null>(null)

const isAdminUser = computed(() => isAdmin(claims.value))
const isSystemAdminUser = computed(() => isSystemAdmin(claims.value))
const isTeacherUser = computed(() => hasRole(claims.value, 'teacher'))
const isStudentUser = computed(() => hasRole(claims.value, 'student'))
const hasSchool = computed(() => Boolean(claims.value?.school_id))
const systemAdminOnly = computed(() =>
  isSystemAdminUser.value && !isAdminUser.value && !isTeacherUser.value && !isStudentUser.value)

const accountOpen = ref(false)
const accountTrigger = ref<HTMLElement | null>(null)
const accountMenu = ref<HTMLElement | null>(null)

const chatStore = useChatStore()
const notificationsOpen = ref(false)
const notificationTrigger = ref<HTMLElement | null>(null)
const notificationMenu = ref<HTMLElement | null>(null)
let chatPollTimer: ReturnType<typeof setInterval> | null = null

/* ------------------------------------------------------------------ global search */

interface SearchTypeMeta {
  type: SearchType
  label: string
  icon: string
}

const SEARCH_TYPE_META: Record<SearchType, SearchTypeMeta> = {
  course: { type: 'course', label: '课程', icon: 'book' },
  task: { type: 'task', label: '任务', icon: 'clipboard' },
  report: { type: 'report', label: '报告', icon: 'file' },
  question: { type: 'question', label: '题库', icon: 'layers' },
  template: { type: 'template', label: '训练模板', icon: 'sparkles' },
}
const SEARCH_TYPE_ORDER: SearchType[] = ['course', 'task', 'report', 'question', 'template']

const searchStore = useSearchStore()
const searchOpen = ref(false)
const searchQuery = ref('')
const searchType = ref<SearchTypeFilter>('all')
const searchLoading = ref(false)
const searchError = ref('')
const searchResponse = ref<SearchResponse | null>(null)
const searchRoot = ref<HTMLElement | null>(null)
const searchInput = ref<HTMLInputElement | null>(null)
let searchTimer: ReturnType<typeof setTimeout> | null = null
let searchRequest = 0

const canSearch = computed(
  () => hasRole(claims.value, 'student') || hasRole(claims.value, 'teacher'),
)

const headerSearchTypes = computed<SearchTypeMeta[]>(() =>
  SEARCH_TYPE_ORDER.map((type) => SEARCH_TYPE_META[type]).filter((meta) => {
    if (meta.type === 'report') {
      return isStudentUser.value
    }
    if (meta.type === 'question') {
      return isTeacherUser.value
    }
    return true
  }),
)

const headerGroups = computed(() =>
  (searchResponse.value?.groups ?? []).filter((group) => group.items.length > 0),
)

const headerFilters = computed(() => {
  const counts = new Map<SearchType, number>()
  for (const group of searchResponse.value?.groups ?? []) {
    counts.set(group.type, group.total)
  }
  return [
    { type: 'all' as const, label: '全部', count: searchResponse.value?.total ?? 0 },
    ...headerSearchTypes.value.map((meta) => ({
      type: meta.type,
      label: meta.label,
      count: counts.get(meta.type) ?? 0,
    })),
  ]
})

const headerRecent = computed(() => searchStore.recent.slice(0, 5))
const headerHot = computed(() => searchStore.hot(isTeacherUser.value ? 'teacher' : 'student'))

const messageNotifications = computed(() =>
  chatStore.notifications.filter((item) => item.type === 'message'),
)
const systemNotifications = computed(() =>
  chatStore.notifications.filter((item) => item.type === 'system'),
)

const displayName = computed(() => account.value?.username || '未登录')
const avatarLetter = computed(() => displayName.value.slice(0, 1))

const avatarTone = computed(() => {
  if ((isAdminUser.value || isSystemAdminUser.value) && !isTeacherUser.value && !isStudentUser.value) {
    return 'avatar--blue'
  }
  if (isTeacherUser.value && !isStudentUser.value) {
    return 'avatar--gold'
  }
  return 'avatar--cinnabar'
})

const roleLabel = computed(() => {
  const names: Record<Role, string> = {
    admin: '学校管理员',
    system_admin: '系统管理员',
    teacher: '教师',
    student: '学生',
  }
  return rolesOf(claims.value).map((role) => names[role] ?? role).join(' / ') || '未登录'
})

const accountMeta = computed(() => {
  const value = account.value
  if (!value) {
    return ''
  }
  if (value.account_type === 'system_admin') {
    return '平台系统管理员'
  }
  if (value.student) {
    const major = value.student.major_name ? ` · ${value.student.major_name}` : ''
    const klass = value.student.class_name ? ` · ${value.student.grade}${value.student.class_name}` : ''
    return `${value.school_name ?? '未绑定学校'}${major}${klass}`
  }
  if (value.teacher) {
    const majors = value.teacher.majors.map((major) => major.name).join('、')
    return `${value.school_name ?? '未绑定学校'}${majors ? ` · ${majors}` : ''}`
  }
  return value.school_name ?? '未绑定学校'
})

function isActive(item: NavItem): boolean {
  if (item.path === '/courses') {
    return (
      route.path === '/courses' ||
      route.path.startsWith('/courses/') ||
      route.path.startsWith('/teacher/courses/') ||
      route.path.startsWith('/admin/courses/')
    )
  }
  return route.path === item.path || route.path.startsWith(`${item.path}/`)
}

const navItems = computed<NavItem[]>(() => {
  if (systemAdminOnly.value) {
    return [
      { path: '/system/dashboard', label: '数据大屏' },
      { path: '/system/logs', label: '日志中心' },
      { path: '/system/audit', label: '审计日志' },
    ]
  }
  if (isAdminUser.value && !hasSchool.value) {
    return [{ path: '/admin/setup', label: '创建学校' }]
  }

  const items: NavItem[] = []
  const add = (path: string, label: string, roles: Role[]) => {
    if (roles.some((role) => rolesOf(claims.value).includes(role))) {
      items.push({ path, label })
    }
  }

  const adminOnly = isAdminUser.value && !isTeacherUser.value && !isStudentUser.value

  // Prototype order: administrators see organisation / teachers / courses;
  // student and teacher views keep 课程 as the first entry.
  if (adminOnly) {
    add('/admin/org', '学校与组织', ['admin'])
    add('/admin/teachers', '教师管理', ['admin'])
  }

  add('/courses', adminOnly ? '课程管理' : '课程', ['student', 'teacher', 'admin'])

  if (isStudentUser.value) {
    add('/student/tasks', '任务', ['student'])
    add('/student/training', '训练', ['student'])
    add('/student/results', '我的成绩', ['student'])
  }

  if (isTeacherUser.value) {
    add('/teacher/question-bank', '题库', ['teacher'])
    add('/teacher/training/templates', '训练模板', ['teacher'])
  }

  if (isAdminUser.value && !adminOnly) {
    add('/admin/org', '学校与组织', ['admin'])
    add('/admin/teachers', '教师管理', ['admin'])
  }

  return items.filter(
    (item, index) => items.findIndex((candidate) => candidate.path === item.path) === index,
  )
})

/* ------------------------------------------------------------------ course context */

const routeCourseId = computed(() => {
  const value = route.params.courseId
  if (typeof value === 'string') {
    return value
  }
  if (Array.isArray(value)) {
    return value[0] ?? ''
  }
  return ''
})

const contextCourse = ref<CourseDetailView | null>(null)
let contextRequest = 0

watch(
  routeCourseId,
  async (courseId) => {
    const request = ++contextRequest
    if (!courseId) {
      contextCourse.value = null
      return
    }
    try {
      const course = await getCourse(courseId)
      if (request === contextRequest) {
        contextCourse.value = course
      }
    } catch {
      if (request === contextRequest) {
        contextCourse.value = null
      }
    }
  },
  { immediate: true },
)

const showContextBar = computed(() => route.name !== 'course-detail')

const contextLinks = computed<ContextLink[]>(() => {
  const courseId = routeCourseId.value
  if (!courseId || !contextCourse.value) {
    return []
  }
  if (isAdminUser.value && !isTeacherUser.value && !isStudentUser.value) {
    return [
      { path: `/admin/courses/${courseId}`, label: '概览' },
      { path: `/courses/${courseId}/students`, label: '学生' },
      { path: `/courses/${courseId}/teachers`, label: '老师组' },
    ]
  }
  if (isTeacherUser.value) {
    return [
      { path: `/courses/${courseId}`, label: '课程详情' },
      { path: `/teacher/courses/${courseId}/tasks`, label: '任务' },
      { path: `/courses/${courseId}/students`, label: '学生' },
      { path: `/courses/${courseId}/teachers`, label: '老师组' },
      { path: `/teacher/courses/${courseId}/stats`, label: '统计' },
    ]
  }
  if (route.path.startsWith('/student/results/courses/')) {
    return [
      { path: '/student/results', label: '成绩总览' },
      { path: `/student/results/courses/${courseId}`, label: '课程成绩' },
      { path: `/courses/${courseId}`, label: '课程详情' },
    ]
  }
  return [
    { path: `/courses/${courseId}`, label: '课程详情' },
    { path: `/student/results/courses/${courseId}`, label: '我的成绩' },
  ]
})

function isContextActive(link: ContextLink): boolean {
  if (route.path === link.path) {
    return true
  }
  // Task / grading / stats pages live below the course context; keep their
  // parent tab highlighted the same way the prototype does.
  if (link.path.endsWith('/tasks') && route.path.startsWith(`${link.path}/`)) {
    return true
  }
  return false
}

const contextRoot = computed(() =>
  route.path.startsWith('/student/results/courses/')
    ? { label: '我的成绩', path: '/student/results' }
    : { label: '课程', path: '/courses' },
)

const contextStatusLabel = computed(() => {
  const course = contextCourse.value
  if (!course) {
    return ''
  }
  if (course.status === 'archived') {
    return '已归档'
  }
  return course.ended ? '已结束' : '启用中'
})

const contextStatusClass = computed(() => {
  const course = contextCourse.value
  if (!course || course.status === 'archived') {
    return 'badge badge--outline'
  }
  return course.ended ? 'badge badge--warning' : 'badge badge--success'
})

/* ------------------------------------------------------------------ global search behavior */

function openSearch(focus: boolean): void {
  if (!canSearch.value) {
    return
  }
  if (searchType.value !== 'all'
      && !headerSearchTypes.value.some((meta) => meta.type === searchType.value)) {
    searchType.value = 'all'
  }
  searchOpen.value = true
  if (searchQuery.value.trim() && !searchResponse.value && !searchLoading.value) {
    void runHeaderSearch()
  }
  if (focus) {
    void nextTick(() => searchInput.value?.focus())
  }
}

function closeSearch(): void {
  searchOpen.value = false
}

function onSearchInput(): void {
  if (searchTimer) {
    clearTimeout(searchTimer)
    searchTimer = null
  }
  const value = searchQuery.value.trim()
  if (!value) {
    searchResponse.value = null
    searchLoading.value = false
    searchError.value = ''
    return
  }
  searchTimer = setTimeout(() => {
    searchTimer = null
    void runHeaderSearch()
  }, 250)
}

async function runHeaderSearch(): Promise<void> {
  const value = searchQuery.value.trim()
  if (!value || !canSearch.value) {
    searchResponse.value = null
    return
  }
  const current = ++searchRequest
  searchLoading.value = true
  searchError.value = ''
  try {
    const result = await searchGlobal({
      q: value,
      type: searchType.value,
      page: 1,
      size: 3,
    })
    if (current === searchRequest) {
      searchResponse.value = result
    }
  } catch (error) {
    if (current !== searchRequest) {
      return
    }
    searchResponse.value = null
    const apiError = error instanceof ApiError ? error : null
    searchError.value = apiError?.code === 'SEARCH_UNAVAILABLE'
      ? '搜索暂不可用，请稍后再试。'
      : apiError?.message || '搜索失败，请稍后再试。'
  } finally {
    if (current === searchRequest) {
      searchLoading.value = false
    }
  }
}

function rememberHeaderSearch(): void {
  searchStore.remember(searchQuery.value)
}

function submitHeaderSearch(): void {
  const value = searchQuery.value.trim()
  if (!value) {
    return
  }
  if (searchTimer) {
    clearTimeout(searchTimer)
    searchTimer = null
  }
  rememberHeaderSearch()
  closeSearch()
  void router.push({
    name: 'search',
    query: {
      q: value,
      ...(searchType.value !== 'all' ? { type: searchType.value } : {}),
    },
  })
}

function selectHeaderType(next: SearchTypeFilter): void {
  if (next === searchType.value) {
    return
  }
  searchType.value = next
  if (searchQuery.value.trim()) {
    void runHeaderSearch()
  }
}

function runHeaderChip(value: string): void {
  searchQuery.value = value
  searchType.value = 'all'
  openSearch(true)
  void runHeaderSearch()
}

function openHeaderResult(item: SearchItem): void {
  rememberHeaderSearch()
  closeSearch()
  void router.push(item.url)
}

function onHeaderSearchKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault()
    closeSearch()
    searchInput.value?.blur()
    return
  }
  if (event.key === 'Enter') {
    event.preventDefault()
    submitHeaderSearch()
  }
}

function headerIcon(type: SearchType): string {
  return SEARCH_TYPE_META[type]?.icon ?? 'search'
}

function headerTypeLabel(type: SearchType): string {
  return SEARCH_TYPE_META[type]?.label ?? type
}

function headerTitle(item: SearchItem): string {
  return renderHighlight(item.highlight?.title || item.title)
}

function headerDescription(item: SearchItem): string {
  return renderHighlight(
    item.highlight?.description || item.highlight?.body || item.description,
  )
}

/* ------------------------------------------------------------------ account menu */

function toggleAccount(): void {
  accountOpen.value = !accountOpen.value
  if (accountOpen.value) {
    closeNotifications()
  }
}

function closeAccount(): void {
  accountOpen.value = false
}

function toggleNotifications(): void {
  notificationsOpen.value = !notificationsOpen.value
  if (notificationsOpen.value) {
    closeAccount()
    void chatStore.loadNotifications()
  }
}

function closeNotifications(): void {
  notificationsOpen.value = false
}

function notificationTime(value: string): string {
  const date = new Date(value)
  const now = new Date()
  const sameDay = date.getFullYear() === now.getFullYear()
    && date.getMonth() === now.getMonth()
    && date.getDate() === now.getDate()
  if (sameDay) {
    return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
  }
  const yesterday = new Date(now)
  yesterday.setDate(now.getDate() - 1)
  if (date.getFullYear() === yesterday.getFullYear()
      && date.getMonth() === yesterday.getMonth()
      && date.getDate() === yesterday.getDate()) {
    return '昨天'
  }
  return `${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}

async function openNotification(item: NotificationItem): Promise<void> {
  closeNotifications()
  if (item.type === 'message' && item.conversation_id) {
    await router.push({ path: '/messages', query: { conversation: item.conversation_id } })
    return
  }
  if (!item.read) {
    try {
      await markNotificationRead(item.id)
      await chatStore.refreshSummary()
    } catch {
      // best-effort; the next refresh reconciles
    }
  }
  if (item.link) {
    await router.push(item.link)
  }
}

async function markAllNotificationsRead(): Promise<void> {
  try {
    await chatStore.markAllRead()
    await chatStore.loadNotifications()
  } catch (error) {
    ElMessage.error((error as Error).message || '标记已读失败')
  }
}

function onDocumentClick(event: MouseEvent): void {
  const target = event.target as Node | null
  if (notificationsOpen.value
      && !(target && (notificationMenu.value?.contains(target) || notificationTrigger.value?.contains(target)))) {
    closeNotifications()
  }
  if (searchOpen.value && target && !searchRoot.value?.contains(target)) {
    closeSearch()
  }
  if (!accountOpen.value) {
    return
  }
  if (target && (accountMenu.value?.contains(target) || accountTrigger.value?.contains(target))) {
    return
  }
  closeAccount()
}

function onKeydown(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null
  const typing = Boolean(target && (
    target.tagName === 'INPUT' ||
    target.tagName === 'TEXTAREA' ||
    target.tagName === 'SELECT' ||
    target.isContentEditable
  ))

  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k' && canSearch.value) {
    event.preventDefault()
    openSearch(true)
    return
  }
  if (event.key === '/' && !typing && !event.ctrlKey && !event.metaKey && !event.altKey
      && canSearch.value) {
    event.preventDefault()
    openSearch(true)
    return
  }
  if (event.key === 'Escape') {
    closeAccount()
    closeNotifications()
    closeSearch()
  }
}

function logout(): void {
  closeAccount()
  closeNotifications()
  chatStore.reset()
  setToken(null)
  void router.push('/login')
}

onMounted(async () => {
  try {
    account.value = await me()
  } catch (error) {
    // A stale token can still decode on the client (the router guard does not
    // verify signatures). If the backend rejects it, clear it and return to
    // login instead of leaving the user on a shell with permanent 401s.
    const status = (error as { response?: { status?: number } }).response?.status
    if (status === 401) {
      setToken(null)
      await router.replace({ path: '/login', query: { redirect: route.fullPath } })
      return
    }
    account.value = null
  }
  document.addEventListener('click', onDocumentClick)
  document.addEventListener('keydown', onKeydown)
  if (!systemAdminOnly.value) {
    chatStore.connect()
    chatPollTimer = setInterval(() => {
      void chatStore.refreshSummary()
    }, 30_000)
  }
})

onUnmounted(() => {
  document.removeEventListener('click', onDocumentClick)
  document.removeEventListener('keydown', onKeydown)
  if (chatPollTimer) {
    clearInterval(chatPollTimer)
    chatPollTimer = null
  }
  if (searchTimer) {
    clearTimeout(searchTimer)
    searchTimer = null
  }
})
</script>

<template>
  <div class="app-shell">
    <a href="#main-content" class="app-shell__skip">跳到主要内容</a>

    <header class="app-header">
      <router-link to="/" class="brand" aria-label="三尺讲台首页">
        <span class="seal seal--sm" aria-hidden="true">三</span>
        <span class="brand__text">
          <span class="brand__name">三尺讲台</span>
          <span class="brand__sub">TEACHING STUDIO</span>
        </span>
      </router-link>

      <nav class="app-header__nav" aria-label="主导航">
        <router-link
          v-for="item in navItems"
          :key="item.path"
          :to="item.path"
          class="nav-link"
          :class="{ 'is-active': isActive(item) }"
          :aria-current="isActive(item) ? 'page' : undefined"
        >
          {{ item.label }}
        </router-link>
      </nav>

      <div class="header-tools">
        <div
          v-if="canSearch"
          ref="searchRoot"
          class="global-search"
          :class="{ 'is-open': searchOpen }"
        >
          <span class="global-search__icon" aria-hidden="true"><AppIcon name="search" /></span>
          <input
            ref="searchInput"
            v-model="searchQuery"
            class="global-search__input"
            type="search"
            autocomplete="off"
            placeholder="搜索课程、任务、报告…"
            aria-label="全局搜索"
            @focus="openSearch(false)"
            @input="onSearchInput"
            @keydown="onHeaderSearchKeydown"
          />
          <kbd class="global-search__kbd" aria-hidden="true">Ctrl K</kbd>

          <div
            v-show="searchOpen"
            class="global-search__panel"
            role="dialog"
            aria-label="全局搜索结果"
          >
            <template v-if="searchQuery.trim()">
              <div class="search-panel__head">
                <span class="search-panel__title">搜索结果</span>
                <span v-if="!searchLoading && !searchError" class="search-panel__count">
                  {{ searchResponse?.total ?? 0 }} 条
                </span>
              </div>
              <div class="search-panel__filters">
                <button
                  v-for="filter in headerFilters"
                  :key="filter.type"
                  type="button"
                  class="chip"
                  :class="{ 'is-active': searchType === filter.type }"
                  @click="selectHeaderType(filter.type)"
                >
                  {{ filter.label }}
                  <span class="count-badge">{{ filter.count }}</span>
                </button>
              </div>
              <div class="search-panel__body">
                <LoadingState v-if="searchLoading" inline text="搜索中…" />
                <div v-else-if="searchError" class="search-panel__empty">
                  <div class="search-panel__empty-title">搜索暂不可用</div>
                  <p>{{ searchError }}</p>
                </div>
                <template v-else>
                  <div v-for="group in headerGroups" :key="group.type" class="search-panel__group">
                    <div class="search-panel__group-head">
                      <span>{{ group.label }}</span>
                      <span>{{ group.total }}</span>
                    </div>
                    <button
                      v-for="item in group.items.slice(0, 3)"
                      :key="`${item.type}:${item.id}`"
                      type="button"
                      class="search-panel__result"
                      @click="openHeaderResult(item)"
                    >
                      <span class="search-panel__result-icon">
                        <AppIcon :name="headerIcon(item.type)" />
                      </span>
                      <span class="search-panel__result-main">
                        <span
                          class="search-panel__result-title"
                          v-html="headerTitle(item)"
                        ></span>
                        <span
                          class="search-panel__result-desc"
                          v-html="headerDescription(item)"
                        ></span>
                      </span>
                      <span class="search-panel__result-type">
                        {{ headerTypeLabel(item.type) }}
                      </span>
                    </button>
                  </div>
                  <div
                    v-if="headerGroups.length === 0"
                    class="search-panel__empty"
                  >
                    <div class="search-panel__empty-title">
                      没有找到「{{ searchQuery.trim() }}」
                    </div>
                    <p>试试课程名、任务名、报告关键词或题库内容。</p>
                  </div>
                </template>
              </div>
              <div class="search-panel__foot">
                <a href="#" @click.prevent="submitHeaderSearch">
                  查看全部 {{ searchResponse?.total ?? 0 }} 条结果
                  <AppIcon name="arrow-right" />
                </a>
              </div>
            </template>

            <template v-else>
              <div class="search-panel__head">
                <span class="search-panel__title">搜索</span>
                <kbd class="search-panel__kbd">Ctrl K</kbd>
              </div>
              <div class="search-panel__body">
                <div class="search-panel__label">
                  {{ headerRecent.length ? '最近搜索' : '热门搜索' }}
                </div>
                <div class="search-panel__chips">
                  <button
                    v-for="value in (headerRecent.length ? headerRecent : headerHot)"
                    :key="value"
                    type="button"
                    class="chip"
                    @click="runHeaderChip(value)"
                  >
                    {{ value }}
                  </button>
                </div>
                <div class="search-panel__label">搜索范围</div>
                <div class="search-panel__types">
                  <button
                    v-for="meta in headerSearchTypes"
                    :key="meta.type"
                    type="button"
                    class="search-type"
                    @click="selectHeaderType(meta.type)"
                  >
                    <span class="search-type__icon"><AppIcon :name="meta.icon" /></span>
                    <span class="search-type__label">{{ meta.label }}</span>
                  </button>
                </div>
              </div>
              <div class="search-panel__foot">
                输入关键词，或按 <kbd>/</kbd> 聚焦搜索
              </div>
            </template>
          </div>
        </div>
        <template v-if="!systemAdminOnly">
        <router-link
          to="/messages"
          class="icon-btn"
          :class="{ 'is-active': route.path.startsWith('/messages') }"
          :aria-label="`消息${chatStore.messageUnread ? `，${chatStore.messageUnread} 条未读` : ''}`"
        >
          <AppIcon name="message" />
          <span v-if="chatStore.messageUnread > 0" class="count-badge">
            {{ chatStore.messageUnread }}
          </span>
        </router-link>
        <button
          ref="notificationTrigger"
          type="button"
          class="icon-btn"
          :class="{ 'is-active': notificationsOpen }"
          :aria-expanded="notificationsOpen"
          aria-controls="notification-menu"
          :aria-label="`通知${chatStore.totalUnread ? `，${chatStore.totalUnread} 条未读` : ''}`"
          @click="toggleNotifications"
        >
          <AppIcon name="bell" />
          <span v-if="chatStore.totalUnread > 0" class="count-badge">
            {{ chatStore.totalUnread }}
          </span>
        </button>
        </template>
        <div
          v-show="notificationsOpen"
          id="notification-menu"
          ref="notificationMenu"
          class="notification-menu"
        >
          <div class="notification-menu__head">
            <div>
              <div class="notification-menu__title">通知</div>
              <div class="notification-menu__sub">
                {{ chatStore.summary.message_unread }} 条消息 ·
                {{ chatStore.summary.system_unread }} 条系统提醒
              </div>
            </div>
            <button
              type="button"
              class="btn btn--ghost btn--xs"
              @click="markAllNotificationsRead"
            >
              全部已读
            </button>
          </div>
          <div class="notification-menu__body">
            <LoadingState v-if="chatStore.notificationsLoading" inline text="通知加载中…" />
            <template v-else>
              <div class="notification-menu__group">消息</div>
              <button
                v-for="item in messageNotifications"
                :key="item.id"
                type="button"
                class="notification-item"
                @click="openNotification(item)"
              >
                <span class="avatar avatar--sm avatar--gold" aria-hidden="true">
                  {{ item.actor_initial || '?' }}
                </span>
                <span class="notification-item__main">
                  <span class="notification-item__title">
                    {{ item.title }}
                    <span class="notification-item__tag">消息</span>
                  </span>
                  <span class="notification-item__text">{{ item.body }}</span>
                </span>
                <span class="notification-item__meta">
                  <span v-if="item.unread_count" class="count-badge">
                    {{ item.unread_count }}
                  </span>
                  <span class="notification-item__time">{{ notificationTime(item.created_at) }}</span>
                </span>
              </button>
              <div class="notification-menu__group">系统提醒</div>
              <button
                v-for="item in systemNotifications"
                :key="item.id"
                type="button"
                class="notification-item"
                @click="openNotification(item)"
              >
                <span class="notification-item__icon" aria-hidden="true">
                  <AppIcon name="bell" />
                </span>
                <span class="notification-item__main">
                  <span class="notification-item__title">{{ item.title }}</span>
                  <span class="notification-item__text">{{ item.body }}</span>
                </span>
                <span class="notification-item__meta">
                  <span class="notification-item__time">{{ notificationTime(item.created_at) }}</span>
                </span>
              </button>
              <EmptyState
                v-if="chatStore.notifications.length === 0"
                class="notification-empty"
                icon="bell"
                title="暂无通知"
                description="新消息和系统提醒会出现在这里。"
              />
            </template>
          </div>
          <div class="notification-menu__foot">
            <router-link to="/messages" @click="closeNotifications">
              查看全部消息 <AppIcon name="arrow-right" />
            </router-link>
          </div>
        </div>

        <button
          ref="accountTrigger"
          type="button"
          class="account"
          :aria-expanded="accountOpen"
          aria-controls="account-menu"
          @click="toggleAccount"
        >
          <span class="avatar avatar--sm" :class="avatarTone" aria-hidden="true">{{ avatarLetter }}</span>
          <span class="account__name">{{ displayName }}</span>
          <AppIcon name="chevron-down" />
        </button>

        <div
          v-show="accountOpen"
          id="account-menu"
          ref="accountMenu"
          class="account-menu"
        >
          <div class="account-menu__head">
            <span class="avatar" :class="avatarTone" aria-hidden="true">{{ avatarLetter }}</span>
            <div class="account-menu__meta">
              <div class="account-menu__name">{{ displayName }}</div>
              <div class="account-menu__role">{{ roleLabel }}</div>
              <div v-if="accountMeta" class="account-menu__meta-line">{{ accountMeta }}</div>
            </div>
          </div>
          <router-link
            v-if="!systemAdminOnly"
            to="/messages"
            class="account-menu__item"
            @click="closeAccount"
          >
            <AppIcon name="message" />
            消息中心
            <span v-if="chatStore.messageUnread > 0" class="count-badge">
              {{ chatStore.messageUnread }}
            </span>
          </router-link>
          <router-link to="/settings/security" class="account-menu__item" @click="closeAccount">
            <AppIcon name="shield" />
            账号与安全
          </router-link>
          <button type="button" class="account-menu__item account-menu__item--danger" @click="logout">
            <AppIcon name="logout" />
            退出登录
          </button>
        </div>
      </div>
    </header>

    <div v-if="contextCourse && showContextBar" class="context-bar">
      <div class="context-bar__inner">
        <div class="breadcrumb">
          <router-link :to="contextRoot.path">{{ contextRoot.label }}</router-link>
          <span class="breadcrumb__sep">/</span>
          <router-link :to="`/courses/${routeCourseId}`" class="breadcrumb__current">
            {{ contextCourse.name }}
          </router-link>
        </div>
        <nav class="context-tabs" aria-label="课程内导航">
          <router-link
            v-for="link in contextLinks"
            :key="link.path"
            :to="link.path"
            class="context-tab"
            :class="{ 'is-active': isContextActive(link) }"
            :aria-current="isContextActive(link) ? 'page' : undefined"
          >
            {{ link.label }}
          </router-link>
        </nav>
        <span :class="contextStatusClass">{{ contextStatusLabel }}</span>
      </div>
    </div>

    <main id="main-content" class="app-shell__content" tabindex="-1">
      <slot>
        <router-view />
      </slot>
    </main>
  </div>
</template>

<style scoped>
.app-shell {
  min-height: 100vh;
}

.app-shell__skip {
  position: absolute;
  top: -100px;
  left: 12px;
  z-index: 100;
  padding: 8px 14px;
  border-radius: var(--r-sm);
  background: var(--brand);
  color: var(--on-brand);
  font-size: 12px;
}

.app-shell__skip:focus {
  top: 8px;
}

.app-shell__content {
  min-height: calc(100vh - var(--shell-h));
}

.account-menu__meta-line {
  margin-top: 2px;
  color: var(--text-3);
  font-size: 9px;
  line-height: 1.4;
}

.account-menu__item svg {
  width: 15px;
  height: 15px;
}

.notification-menu {
  position: absolute;
  top: calc(100% + 10px);
  right: 44px;
  z-index: 70;
  width: min(380px, calc(100vw - 32px));
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-pop);
}

.notification-menu__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px 12px;
  border-bottom: 1px solid var(--line);
}

.notification-menu__title {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 17px;
  font-weight: 600;
}

.notification-menu__sub {
  margin-top: 2px;
  color: var(--text-3);
  font-size: 10px;
}

.notification-menu__body {
  max-height: 380px;
  overflow-y: auto;
  padding: 6px;
}

.notification-menu__group {
  padding: 8px 10px 4px;
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 0.1em;
  text-transform: uppercase;
}

.notification-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  padding: 9px 10px;
  border: 0;
  border-radius: var(--r-sm);
  background: transparent;
  color: var(--text);
  text-align: left;
  cursor: pointer;
}

.notification-item:hover {
  background: var(--surface-2);
}

.notification-item__main {
  display: grid;
  flex: 1;
  gap: 2px;
  min-width: 0;
}

.notification-item__title {
  display: flex;
  align-items: center;
  gap: 5px;
  color: var(--text);
  font-size: 12px;
  font-weight: 600;
}

.notification-item__tag {
  padding: 0 5px;
  border-radius: var(--r-pill);
  background: var(--brand-soft);
  color: var(--brand);
  font-size: 9px;
  font-weight: 500;
}

.notification-item__text {
  display: -webkit-box;
  overflow: hidden;
  color: var(--text-3);
  font-size: 10.5px;
  line-height: 1.5;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.notification-item__meta {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 5px;
  flex: none;
}

.notification-item__time {
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 9px;
  white-space: nowrap;
}

.notification-item__icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  flex: none;
  border-radius: 50%;
  background: var(--surface-2);
  color: var(--text-2);
}

.notification-item__icon svg {
  width: 14px;
  height: 14px;
}

.notification-menu__foot {
  padding: 10px 14px;
  border-top: 1px solid var(--line);
}

.notification-menu__foot a {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: var(--brand);
  font-size: 11px;
  font-weight: 600;
  text-decoration: none;
}

.notification-menu__foot svg {
  width: 12px;
  height: 12px;
}

.notification-empty {
  padding: 30px 16px;
}

/* ---------------------------------------------------------- global search */

.global-search {
  position: relative;
  display: flex;
  align-items: center;
  gap: 7px;
  width: 280px;
  height: 36px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: var(--r-pill);
  background: var(--surface);
  color: var(--text-3);
  transition:
    border-color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}

.global-search:focus-within,
.global-search.is-open {
  border-color: var(--brand);
  box-shadow: 0 0 0 3px var(--brand-soft);
}

.global-search__icon {
  flex: none;
}

.global-search__icon :deep(svg) {
  width: 15px;
  height: 15px;
}

.global-search__input {
  width: 100%;
  min-width: 0;
  height: 100%;
  padding: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text);
  font-family: var(--font-sans);
  font-size: 11.5px;
}

.global-search__input::placeholder {
  color: var(--ink-300);
}

.global-search__input::-webkit-search-cancel-button {
  display: none;
}

.global-search__kbd,
.search-panel__kbd {
  flex: none;
  padding: 2px 5px;
  border: 1px solid var(--line);
  border-radius: 5px;
  background: var(--paper-0);
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 8px;
  line-height: 1.2;
}

.global-search__panel {
  position: absolute;
  top: calc(100% + 10px);
  right: 0;
  z-index: 80;
  width: min(620px, calc(100vw - 32px));
  max-height: min(72vh, 620px);
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-pop);
}

.search-panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px 10px;
  border-bottom: 1px solid var(--line);
}

.search-panel__title {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 600;
}

.search-panel__count {
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 9px;
}

.search-panel__filters {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  padding: 9px 14px;
  border-bottom: 1px solid var(--line);
}

.search-panel__filters .chip {
  min-height: 24px;
  padding: 2px 7px;
  font-size: 10px;
  cursor: pointer;
}

.search-panel__body {
  max-height: 420px;
  overflow-y: auto;
  padding: 8px 12px 12px;
}

.search-panel__label {
  padding: 9px 4px 5px;
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 0.1em;
  text-transform: uppercase;
}

.search-panel__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  padding: 0 2px 5px;
}

.search-panel__chips .chip {
  cursor: pointer;
}

.search-panel__group + .search-panel__group {
  margin-top: 13px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.search-panel__group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 4px 4px;
  color: var(--text-2);
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}

.search-panel__result {
  display: grid;
  grid-template-columns: 30px minmax(0, 1fr) auto;
  gap: 9px;
  align-items: center;
  width: 100%;
  padding: 8px 5px;
  border: 0;
  border-radius: var(--r-sm);
  background: transparent;
  color: var(--text);
  text-align: left;
  cursor: pointer;
}

.search-panel__result:hover {
  background: var(--surface-2);
}

.search-panel__result-icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--brand-wash);
  color: var(--brand);
}

.search-panel__result-icon :deep(svg) {
  width: 14px;
  height: 14px;
}

.search-panel__result-main {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.search-panel__result-title {
  overflow: hidden;
  color: var(--text);
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.search-panel__result-desc {
  overflow: hidden;
  color: var(--text-3);
  font-size: 10px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.search-panel__result-title :deep(mark),
.search-panel__result-desc :deep(mark) {
  border-radius: 2px;
  background: var(--gold-soft);
  color: inherit;
  padding: 0 1px;
}

.search-panel__result-type {
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 8.5px;
  white-space: nowrap;
}

.search-panel__empty {
  padding: 28px 12px 24px;
  text-align: center;
}

.search-panel__empty-title {
  margin-bottom: 4px;
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 15px;
  font-weight: 600;
}

.search-panel__empty p {
  margin: 0;
  color: var(--text-3);
  font-size: 11px;
}

.search-panel__foot {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  padding: 10px 14px;
  border-top: 1px solid var(--line);
  color: var(--text-3);
  font-size: 10.5px;
}

.search-panel__foot a {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--brand);
  font-weight: 600;
  text-decoration: none;
}

.search-panel__foot :deep(svg) {
  width: 12px;
  height: 12px;
}

.search-panel__types {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 2px;
}

.search-type {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 10px 6px 7px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--text-2);
  cursor: pointer;
}

.search-type:hover {
  border-color: var(--brand);
  background: var(--brand-wash);
  color: var(--brand);
}

.search-type__icon {
  display: grid;
  place-items: center;
  width: 21px;
  height: 21px;
  border-radius: 50%;
  background: var(--surface-2);
}

.search-type__icon :deep(svg) {
  width: 12px;
  height: 12px;
}

.search-type__label {
  font-size: 10.5px;
}

@media (max-width: 1240px) {
  .global-search {
    width: 210px;
  }
}

@media (max-width: 1080px) {
  .global-search {
    width: 170px;
  }

  .global-search__kbd {
    display: none;
  }
}
</style>
