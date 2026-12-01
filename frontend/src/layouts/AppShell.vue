<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getToken, me, setToken } from '../api/auth'
import type { AccountView } from '../api/auth'
import { decodeJwt, hasRole, isAdmin, rolesOf } from '../api/jwt'
import type { Role } from '../api/jwt'
import { getCourse } from '../api/courses'
import type { CourseDetailView } from '../api/courses'
import AppIcon from '../components/common/AppIcon.vue'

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
const isTeacherUser = computed(() => hasRole(claims.value, 'teacher'))
const isStudentUser = computed(() => hasRole(claims.value, 'student'))
const hasSchool = computed(() => Boolean(claims.value?.school_id))

const accountOpen = ref(false)
const accountTrigger = ref<HTMLElement | null>(null)
const accountMenu = ref<HTMLElement | null>(null)

const displayName = computed(() => account.value?.username || '未登录')
const avatarLetter = computed(() => displayName.value.slice(0, 1))

const avatarTone = computed(() => {
  if (isAdminUser.value && !isTeacherUser.value && !isStudentUser.value) {
    return 'avatar--blue'
  }
  if (isTeacherUser.value && !isStudentUser.value) {
    return 'avatar--gold'
  }
  return 'avatar--cinnabar'
})

const roleLabel = computed(() => {
  const names: Record<Role, string> = { admin: '管理员', teacher: '教师', student: '学生' }
  return rolesOf(claims.value).map((role) => names[role] ?? role).join(' / ') || '未登录'
})

const accountMeta = computed(() => {
  const value = account.value
  if (!value) {
    return ''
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
      { path: `/teacher/courses/${courseId}/students`, label: '学生' },
      { path: `/courses/${courseId}/teachers`, label: '老师组' },
    ]
  }
  if (isTeacherUser.value) {
    return [
      { path: `/courses/${courseId}`, label: '课程详情' },
      { path: `/teacher/courses/${courseId}/tasks`, label: '任务' },
      { path: `/teacher/courses/${courseId}/students`, label: '学生' },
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

/* ------------------------------------------------------------------ account menu */

function toggleAccount(): void {
  accountOpen.value = !accountOpen.value
}

function closeAccount(): void {
  accountOpen.value = false
}

function onDocumentClick(event: MouseEvent): void {
  if (!accountOpen.value) {
    return
  }
  const target = event.target as Node | null
  if (target && (accountMenu.value?.contains(target) || accountTrigger.value?.contains(target))) {
    return
  }
  closeAccount()
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    closeAccount()
  }
}

function logout(): void {
  closeAccount()
  setToken(null)
  void router.push('/login')
}

function placeholder(message: string): void {
  ElMessage.info(message)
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
})

onUnmounted(() => {
  document.removeEventListener('click', onDocumentClick)
  document.removeEventListener('keydown', onKeydown)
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
        <button
          type="button"
          class="icon-btn"
          aria-label="全局搜索"
          @click="placeholder('全局搜索为下一步接入项：课程 / 任务 / 学生检索。')"
        >
          <AppIcon name="search" />
        </button>
        <button
          type="button"
          class="icon-btn"
          aria-label="通知"
          @click="placeholder('暂无新通知。')"
        >
          <AppIcon name="bell" class="has-dot" />
        </button>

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
</style>
