<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { useAuthStore } from '../../stores/auth'
import { getToken } from '../../api/auth'
import { decodeJwt, rolesOf } from '../../api/jwt'
import type { Role } from '../../api/jwt'
import { ApiError } from '../../types/api'
import {
  archiveCourse,
  leaveCourse,
  listCourses,
  restoreCourse,
} from '../../api/courses'
import type { CourseCardView, CourseStatus } from '../../api/courses'
import { listCourseTasks } from '../../api/tasks'
import type { TaskCardView } from '../../api/tasks'
import { searchGlobal } from '../../api/search'
import type { SearchItem } from '../../api/search'
import { fetchAllStudentTasks } from '../grading/studentResults'
import type { StudentTaskView } from '../../api/tasks'

/**
 * Course list / discovery (03 §4.7, 09 §4.1), laid out from the V1.5
 * prototype `courses.html`:
 *
 * - student: joined course cards + discovery cards; task progress is joined
 *   from `GET /student/tasks`;
 * - teacher: workspace cards / school-wide read-only table, create card and
 *   pending-work sidebar;
 * - admin: management table with archive / restore.
 *
 * `?role=` only changes the view when the signed-in account owns the role.
 */

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const VIEW_ROLES: Role[] = ['student', 'teacher', 'admin']

const viewRole = computed<Role>(() => {
  const requested = route.query.role
  if (typeof requested === 'string' && VIEW_ROLES.includes(requested as Role)) {
    const owned = rolesOf(decodeJwt(getToken()))
    if (owned.includes(requested as Role)) {
      return requested as Role
    }
  }
  return auth.accountType.toLowerCase() as Role
})

const isStudent = computed(() => viewRole.value === 'student')
const isTeacher = computed(() => viewRole.value === 'teacher')
const isAdmin = computed(() => viewRole.value === 'admin')
const ownedRoles = computed(() => rolesOf(decodeJwt(getToken())))

const courses = ref<CourseCardView[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(12)
const keyword = ref('')
const majorFilter = ref('')
const status = ref<'' | CourseStatus | 'ended'>('')
const loading = ref(false)
const errorMessage = ref('')

const studentTasks = ref<StudentTaskView[]>([])
const teacherTasks = ref<Map<string, TaskCardView[]>>(new Map())

// 学生「我的课程」走 DB 的有效课程关系；搜索走 M10 ES，避免扫描全校课程表。
const joinedIds = ref<Set<string>>(new Set())
const studentSearchItems = ref<SearchItem[]>([])
const studentSearchTotal = ref(0)
const studentSearchTook = ref(0)
const studentSearchPage = ref(1)
const studentSearchSize = 12
const studentSearchActive = ref(false)
const studentSearchLoading = ref(false)
const studentSearchError = ref('')

const majorOptions = computed(() => {
  const map = new Map<string, string>()
  for (const course of courses.value) {
    for (const major of course.majors) {
      map.set(major.id, major.name || major.id)
    }
  }
  return [...map.entries()].map(([id, name]) => ({ id, name }))
})

const filteredCourses = computed(() => {
  if (!majorFilter.value) {
    return courses.value
  }
  return courses.value.filter((course) =>
    course.majors.some((major) => major.id === majorFilter.value),
  )
})

const filteredJoined = computed(() =>
  filteredCourses.value.filter((course) => course.joined || !isStudent.value),
)


const studentPendingCount = computed(() =>
  studentTasks.value.filter((task) => task.assignment_status === 'assigned' && task.status === 'published').length,
)

const activeCount = computed(
  () => courses.value.filter((course) => course.status !== 'archived' && !course.ended).length,
)
const archivedCount = computed(
  () => courses.value.filter((course) => course.status === 'archived').length,
)
const studentTotal = computed(() =>
  courses.value.reduce((sum, course) => sum + course.student_count, 0),
)

const pendingTasks = computed(() => {
  if (!isTeacher.value) {
    return []
  }
  return [...teacherTasks.value.entries()]
    .flatMap(([courseId, tasks]) =>
      tasks
        .filter((task) => task.status === 'published' && task.submitted_count < task.assigned_count)
        .map((task) => ({
          courseId,
          courseName: courses.value.find((course) => course.id === courseId)?.name ?? '课程',
          task,
          pending: Math.max(0, task.assigned_count - task.submitted_count),
        })),
    )
    .sort((left, right) => right.pending - left.pending)
    .slice(0, 4)
})

const teacherPendingCount = computed(() =>
  teacherTasks.value.size === 0
    ? 0
    : [...teacherTasks.value.values()]
        .flat()
        .reduce((sum, task) => sum + Math.max(0, task.assigned_count - task.submitted_count), 0),
)

function studentTasksFor(courseId: string): StudentTaskView[] {
  return studentTasks.value.filter((task) => task.course_id === courseId)
}

function teacherTasksFor(courseId: string): TaskCardView[] {
  return teacherTasks.value.get(courseId) ?? []
}

function taskProgress(course: CourseCardView): { total: number; submitted: number; pending: number } {
  if (isStudent.value) {
    const tasks = studentTasksFor(course.id)
    return {
      total: tasks.length,
      submitted: tasks.filter((task) => task.assignment_status === 'submitted').length,
      pending: tasks.filter((task) => task.assignment_status === 'assigned').length,
    }
  }
  const tasks = teacherTasksFor(course.id)
  return {
    total: tasks.length,
    submitted: tasks.reduce((sum, task) => sum + task.submitted_count, 0),
    pending: tasks.reduce((sum, task) => sum + Math.max(0, task.assigned_count - task.submitted_count), 0),
  }
}

function progressPercent(course: CourseCardView): number {
  const progress = taskProgress(course)
  return progress.total > 0 ? Math.round((progress.submitted / progress.total) * 100) : 0
}

function nextTask(course: CourseCardView): StudentTaskView | null {
  return studentTasksFor(course.id).find(
    (task) => task.assignment_status === 'assigned' && task.status === 'published',
  ) ?? null
}

function teacherNextTask(course: CourseCardView): TaskCardView | null {
  return teacherTasksFor(course.id).find((task) => task.status === 'published') ?? null
}

function statusLabel(course: CourseCardView): string {
  if (course.status === 'archived') {
    return '已归档'
  }
  return course.ended ? '已结束' : '启用中'
}

function statusBadge(course: CourseCardView): string {
  if (course.status === 'archived') {
    return 'badge badge--outline'
  }
  return course.ended ? 'badge badge--warning' : 'badge badge--success'
}

function teacherNames(course: CourseCardView): string {
  return course.teachers.map((teacher) => teacher.username || teacher.account_id).join(' / ') || '—'
}

function majorNames(course: CourseCardView): string {
  return course.majors.map((major) => major.name || major.id).join('、') || '—'
}

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleDateString('zh-CN') : '不设置'
}

function courseCoverClass(index: number): string {
  return ['', 'course-card__cover--gold', 'course-card__cover--blue'][index % 3]
}

function courseCode(course: CourseCardView): string {
  return course.code || 'COURSE'
}

function openCourse(course: CourseCardView): void {
  void router.push(`/courses/${course.id}`)
}

function openTasks(course: CourseCardView): void {
  void router.push(`/teacher/courses/${course.id}/tasks`)
}

function openStats(course: CourseCardView): void {
  void router.push(`/teacher/courses/${course.id}/stats`)
}

function openAdminDetail(course: CourseCardView): void {
  void router.push(`/admin/courses/${course.id}`)
}

async function leave(course: CourseCardView): Promise<void> {
  if (!window.confirm(`确认退出课程「${course.name}」？`)) {
    return
  }
  try {
    await leaveCourse(course.id)
    await reloadAfterMembershipChange()
  } catch (error) {
    window.alert(error instanceof ApiError ? error.message : '退出课程失败')
  }
}

async function reloadAfterMembershipChange(): Promise<void> {
  if (isStudent.value) {
    await loadStudentCourses()
    if (studentSearchActive.value) {
      await runStudentSearch(studentSearchPage.value)
    }
    return
  }
  await load()
}

async function toggleArchive(course: CourseCardView): Promise<void> {
  const archiving = course.status !== 'archived'
  if (!window.confirm(archiving ? `确认归档「${course.name}」？` : `确认恢复「${course.name}」？`)) {
    return
  }
  try {
    if (archiving) {
      await archiveCourse(course.id)
    } else {
      await restoreCourse(course.id)
    }
    await load()
  } catch (error) {
    window.alert(error instanceof ApiError ? error.message : '操作失败')
  }
}

function switchViewRole(role: Role): void {
  void router.replace({ query: { ...route.query, role } })
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listCourses({
      keyword: keyword.value.trim() || undefined,
      // 教师端只展示自己所在的课程；后端也会忽略 scope=all。
      status: isAdmin.value && status.value ? status.value : undefined,
      page: page.value,
      size: size.value,
    })
    courses.value = result.items
    total.value = result.total

    if (isTeacher.value) {
      const pairs = await Promise.all(
        result.items
          .filter((course) => course.can_manage)
          .map(async (course) => {
            try {
              const taskPage = await listCourseTasks(course.id, { size: 50 })
              return [course.id, taskPage.items] as const
            } catch {
              return [course.id, [] as TaskCardView[]] as const
            }
          }),
      )
      teacherTasks.value = new Map(pairs)
    }
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '课程列表加载失败'
  } finally {
    loading.value = false
  }
}

/** 学生「我的课程」：只查自己的有效课程关系，不加载全校课程。 */
async function loadStudentCourses(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listCourses({ scope: 'joined', page: 1, size: 100 })
    courses.value = result.items
    total.value = result.total
    joinedIds.value = new Set(result.items.map((course) => course.id))
    studentTasks.value = await fetchAllStudentTasks()
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '我的课程加载失败'
  } finally {
    loading.value = false
  }
}

/** 学生课程搜索：直接走 M10 Elasticsearch，不回退 DB。 */
async function runStudentSearch(nextPage = 1): Promise<void> {
  const query = keyword.value.trim()
  if (!query) {
    studentSearchActive.value = false
    studentSearchItems.value = []
    studentSearchTotal.value = 0
    studentSearchError.value = ''
    await loadStudentCourses()
    return
  }
  studentSearchActive.value = true
  studentSearchLoading.value = true
  studentSearchError.value = ''
  try {
    const response = await searchGlobal({
      q: query,
      type: 'course',
      page: nextPage,
      size: studentSearchSize,
    })
    const group = response.groups.find((item) => item.type === 'course')
    studentSearchItems.value = group?.items ?? []
    studentSearchTotal.value = group?.total ?? 0
    studentSearchTook.value = response.took_ms
    studentSearchPage.value = nextPage
    studentSearchActive.value = true
  } catch (error) {
    studentSearchError.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '搜索暂不可用'
  } finally {
    studentSearchLoading.value = false
  }
}

function searchMetaValues(item: SearchItem, key: string): string[] {
  const value = item.meta[key]
  return Array.isArray(value) ? value.map((entry) => String(entry)) : []
}

function searchTeacherNames(item: SearchItem): string {
  return searchMetaValues(item, 'teacher_names').join('、') || '—'
}

function searchMajorNames(item: SearchItem): string {
  return searchMetaValues(item, 'major_names').join('、') || '—'
}

function onSearch(): void {
  if (isStudent.value) {
    studentSearchPage.value = 1
    void runStudentSearch(1)
    return
  }
  page.value = 1
  void load()
}

function changePage(next: number): void {
  page.value = next
  void load()
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

function changeStudentSearchPage(next: number): void {
  void runStudentSearch(next)
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

function statusFilter(value: '' | CourseStatus | 'ended'): void {
  status.value = value
  onSearch()
}

onMounted(() => {
  if (isStudent.value) {
    void loadStudentCourses()
  } else {
    void load()
  }
})
</script>

<template>
  <div class="courses-page">
    <div v-if="ownedRoles.length > 1" class="role-bar">
      <div class="role-bar__inner">
        <span class="role-bar__label">视图</span>
        <div class="segmented" role="tablist" aria-label="角色视图">
          <button
            v-for="role in ownedRoles"
            :key="role"
            type="button"
            role="tab"
            :aria-selected="viewRole === role"
            @click="switchViewRole(role)"
          >
            {{ { student: '学生', teacher: '教师', admin: '学校管理员', system_admin: '系统管理员' }[role] }}
          </button>
        </div>
        <span class="role-bar__hint">同一个 <span class="mono">/courses</span> 路由的三种呈现；切换后顶部导航同步变化。</span>
      </div>
    </div>

    <div class="page">
      <header class="page-head">
        <div class="page-head__main">
          <p class="eyebrow">{{ isStudent ? 'COURSES / 课程' : isTeacher ? 'COURSES / TEACHER WORKSPACE' : 'COURSES / ADMINISTRATION' }}</p>
          <h1 class="page-title">{{ isStudent ? '我的课程' : isTeacher ? '课程' : '课程管理' }}</h1>
          <p class="page-lead">
            <template v-if="isStudent">
              本学期 {{ filteredJoined.length }} 门在学课程，{{ studentPendingCount }} 个任务待完成。进入课程可以查看任务、成绩与课程说明。
            </template>
            <template v-else-if="isTeacher">
              {{ filteredCourses.length }} 门授课课程，{{ studentTotal }} 名学生，{{ teacherPendingCount }} 份提交待批。先处理待办，再进入课程。
            </template>
            <template v-else>
              全校课程与归档状态。管理员不参与任务、评分、统计与评测业务，只维护课程元数据。
            </template>
          </p>
        </div>
        <div class="head-actions">
          <template v-if="isStudent">
            <router-link to="/student/training" class="btn btn--secondary">
              <AppIcon name="sparkles" />去训练
            </router-link>
            <router-link to="/student/results" class="btn btn--secondary">
              <AppIcon name="chart" />我的成绩
            </router-link>
          </template>
          <template v-else-if="isTeacher">
            <router-link to="/courses/new" class="btn btn--primary">
              <AppIcon name="plus" />创建课程
            </router-link>
          </template>
          <template v-else>
            <button type="button" class="btn btn--secondary" @click="onSearch">
              <AppIcon name="refresh" />刷新
            </button>
          </template>
        </div>
      </header>

      <div v-if="isStudent" class="toolbar">
        <label class="input-affix courses-search">
          <AppIcon name="search" />
          <input
            v-model="keyword"
            class="input"
            type="search"
            placeholder="搜索全校课程（ES）"
            aria-label="搜索课程"
            @keyup.enter="onSearch"
            @search="onSearch"
          >
        </label>
        <button type="button" class="btn btn--secondary btn--sm" @click="onSearch">搜索</button>
        <select v-if="majorOptions.length > 1" v-model="majorFilter" class="select courses-major" aria-label="专业筛选" @change="onSearch">
          <option value="">全部专业</option>
          <option v-for="major in majorOptions" :key="major.id" :value="major.id">{{ major.name }}</option>
        </select>
        <span class="toolbar__spacer"></span>
        <span class="scope-note">我的课程 {{ total }} 门 · 搜索由 ES 提供</span>
      </div>

      <div v-else-if="isTeacher" class="toolbar">
        <label class="input-affix courses-search">
          <AppIcon name="search" />
          <input
            v-model="keyword"
            class="input"
            type="search"
            placeholder="搜索课程 / 教师"
            aria-label="搜索课程"
            @keyup.enter="onSearch"
          >
        </label>
        <span class="toolbar__spacer"></span>
        <span class="scope-note">按最近任务排序</span>
      </div>

      <div v-else class="toolbar">
        <label class="input-affix courses-search">
          <AppIcon name="search" />
          <input
            v-model="keyword"
            class="input"
            type="search"
            placeholder="搜索课程 / 教师 / 专业"
            aria-label="搜索课程"
            @keyup.enter="onSearch"
          >
        </label>
        <select v-model="status" class="select courses-major" aria-label="课程状态" @change="statusFilter(status)">
          <option value="">全部状态</option>
          <option value="active">启用中</option>
          <option value="ended">已结束</option>
          <option value="archived">已归档</option>
        </select>
        <span class="toolbar__spacer"></span>
        <span class="scope-note">归档后学生不可见、不可加入；可恢复。</span>
      </div>

      <LoadingState v-if="loading" text="正在加载课程…" />
      <ErrorState
        v-else-if="errorMessage"
        title="课程列表加载失败"
        :message="errorMessage"
        @retry="load"
      />

      <template v-else>
        <EmptyState
          v-if="!studentSearchActive && filteredJoined.length === 0"
          :description="isStudent ? '还没有加入课程；可在上方搜索全校课程并加入' : '没有符合条件的课程'"
          icon="book-open"
        />

        <!-- Student -->
        <template v-if="isStudent">
          <div v-if="filteredJoined.length" class="course-grid">
            <article
              v-for="(course, index) in filteredJoined"
              :key="course.id"
              class="course-card"
            >
              <div class="course-card__cover" :class="courseCoverClass(index)">
                <span class="course-card__code">{{ courseCode(course) }} · {{ formatDate(course.end_at) }}</span>
                <div>
                  <h2 class="course-card__title">{{ course.name }}</h2>
                  <p class="course-card__teacher">{{ teacherNames(course) }} · {{ majorNames(course) }}</p>
                </div>
              </div>
              <div class="course-card__body">
                <div class="course-card__meta">
                  <span><AppIcon name="users" />{{ course.student_count }} 名学生</span>
                  <span><AppIcon name="clipboard" />{{ taskProgress(course).total }} 个任务</span>
                  <span><AppIcon name="calendar" />{{ formatDate(course.end_at) }} 结课</span>
                </div>
                <div class="course-card__progress">
                  <div class="course-card__progress-head">
                    <span>课程进度</span>
                    <span class="mono">{{ progressPercent(course) }}% · {{ taskProgress(course).submitted }} / {{ taskProgress(course).total }} 任务</span>
                  </div>
                </div>
                <div class="course-card__next">
                  <template v-if="nextTask(course)">
                    <AppIcon name="clock" />
                    <span>下一任务：{{ nextTask(course)!.topic }} · {{ nextTask(course)!.mode === 'interview' ? '结构化面试' : '试讲' }}<br><span class="faint">开始前请完成课前检查</span></span>
                  </template>
                  <template v-else-if="taskProgress(course).total === 0">
                    <AppIcon name="info" />
                    <span>暂无课程任务；教师发布后会出现在这里。</span>
                  </template>
                  <template v-else>
                    <AppIcon name="check-circle" />
                    <span>所有任务已提交；等待教师最终评分。</span>
                  </template>
                </div>
                <div class="course-card__foot">
                  <span class="badge" :class="taskProgress(course).total === 0 ? 'badge--outline' : taskProgress(course).pending > 0 ? 'badge--warning' : 'badge--success'">
                    {{ taskProgress(course).total === 0 ? '暂无任务' : taskProgress(course).pending > 0 ? `${taskProgress(course).pending} 个待办` : '已完成' }}
                  </span>
                  <div class="row" style="gap: 6px">
                    <button v-if="course.joined" type="button" class="btn btn--ghost btn--sm" @click="leave(course)">退出</button>
                    <button type="button" class="btn btn--primary btn--sm" @click="openCourse(course)">
                      进入课程 <AppIcon name="arrow-right" />
                    </button>
                  </div>
                </div>
              </div>
            </article>
          </div>

          <div v-if="filteredJoined.length" class="list-foot">
            <span class="list-foot__info">
              共 {{ total }} 门在学课程<template v-if="total > 100">（显示前 100 门）</template>
            </span>
          </div>

          <section v-if="studentSearchActive" class="course-section student-search-section">
            <div class="course-section__head">
              <h2>搜索结果</h2>
              <span>ES · {{ studentSearchTotal }} 门 · {{ studentSearchTook }} ms</span>
            </div>
            <LoadingState v-if="studentSearchLoading" text="正在搜索…" inline />
            <ErrorState
              v-else-if="studentSearchError"
              title="搜索暂不可用"
              :message="studentSearchError"
              @retry="runStudentSearch(studentSearchPage)"
            />
            <EmptyState
              v-else-if="studentSearchItems.length === 0"
              description="没有匹配的课程"
              icon="book-open"
            />
            <template v-else>
              <article
                v-for="item in studentSearchItems"
                :key="item.id"
                class="discover-card"
              >
                <span class="discover-card__icon"><AppIcon name="book-open" /></span>
                <div>
                  <h3>{{ item.title }}</h3>
                  <p>
                    {{ searchTeacherNames(item) }} · {{ searchMajorNames(item) }}
                    <span v-if="joinedIds.has(item.id)" class="badge badge--success">已加入</span>
                  </p>
                </div>
                <div class="discover-card__actions">
                  <button
                    v-if="joinedIds.has(item.id)"
                    type="button"
                    class="btn btn--primary btn--sm"
                    @click="router.push(item.url)"
                  >
                    进入课程
                  </button>
                  <button
                    v-else
                    type="button"
                    class="btn btn--secondary btn--sm"
                    @click="router.push(`/courses/${item.id}/join`)"
                  >
                    查看并加入
                  </button>
                </div>
              </article>
              <div class="list-foot">
                <span class="list-foot__info">共 {{ studentSearchTotal }} 门课程</span>
                <AppPagination
                  v-model:page="studentSearchPage"
                  :page-size="studentSearchSize"
                  :total="studentSearchTotal"
                  label="搜索结果分页"
                  @update:page="changeStudentSearchPage"
                />
              </div>
            </template>
          </section>
        </template>

        <!-- Teacher -->
        <template v-else-if="isTeacher">
          <div class="stat-strip teacher-course-stat-strip">
            <div class="stat"><div class="stat__label">授课课程</div><div class="stat__value">{{ filteredCourses.length }}</div><div class="stat__meta">本学期</div></div>
            <div class="stat"><div class="stat__label">在课学生</div><div class="stat__value">{{ studentTotal }}</div><div class="stat__meta">当前列表合计</div></div>
            <div class="stat"><div class="stat__label">待批提交</div><div class="stat__value stat__value--accent">{{ teacherPendingCount }}</div><div class="stat__meta">需要教师评分</div></div>
            <div class="stat"><div class="stat__label">已发布任务</div><div class="stat__value">{{ [...teacherTasks.values()].flat().filter((task) => task.status === 'published').length }}</div><div class="stat__meta">当前列表合计</div></div>
          </div>

          <div class="grid grid--main-aside">
            <div>
              <div class="teacher-grid">
                <article v-for="course in filteredCourses" :key="course.id" class="teacher-card">
                  <div class="teacher-card__top">
                    <div>
                      <span class="teacher-card__code">{{ courseCode(course) }} · {{ formatDate(course.end_at) }}</span>
                      <h3>{{ course.name }}</h3>
                      <p class="teacher-card__meta">{{ majorNames(course) }} · {{ teacherNames(course) }}</p>
                    </div>
                    <span :class="statusBadge(course)">{{ statusLabel(course) }}</span>
                  </div>
                  <div class="teacher-card__stats">
                    <div class="teacher-card__stat"><span>学生</span><strong>{{ course.student_count }}</strong></div>
                    <div class="teacher-card__stat"><span>任务</span><strong>{{ taskProgress(course).total }}</strong></div>
                    <div class="teacher-card__stat"><span>待批</span><strong class="accent">{{ taskProgress(course).pending }}</strong></div>
                  </div>
                  <div class="teacher-card__next">
                    <template v-if="teacherNextTask(course)">
                      <AppIcon name="clock" />{{ teacherNextTask(course)!.topic }} · {{ teacherNextTask(course)!.mode === 'interview' ? '结构化面试' : '试讲' }}
                    </template>
                    <template v-else>
                      <AppIcon name="check-circle" />暂无已发布任务
                    </template>
                  </div>
                  <div class="teacher-card__foot">
                    <button type="button" class="btn btn--primary btn--sm" @click="openCourse(course)">进入课程</button>
                    <button v-if="course.can_manage" type="button" class="btn btn--ghost btn--sm" @click="openTasks(course)">评分</button>
                    <button v-if="course.can_manage" type="button" class="btn btn--ghost btn--sm" @click="openStats(course)">统计</button>
                  </div>
                </article>

                <article class="teacher-card create-course-card" @click="router.push('/courses/new')">
                  <span class="teacher-card__code">NEW COURSE</span>
                  <h3>创建一门新课程</h3>
                  <p class="teacher-card__meta">设置课程名称、专业范围、老师组与结束日期。</p>
                  <button type="button" class="btn btn--secondary btn--sm create-course-card__button">
                    <AppIcon name="plus" />创建课程
                  </button>
                </article>
              </div>
              <div v-if="filteredCourses.length" class="list-foot">
                <span class="list-foot__info">共 {{ filteredCourses.length }} 门授课课程</span>
                <AppPagination
                  v-model:page="page"
                  :page-size="size"
                  :total="total"
                  label="授课课程分页"
                  @update:page="changePage"
                />
              </div>
            </div>

            <aside class="aside-stack">
              <section class="card">
                <div class="card-head">
                  <div class="card-head__main">
                    <h2 class="card-title">待办</h2>
                    <p class="card-sub">按待批数量排序</p>
                  </div>
                  <span class="badge badge--accent">{{ teacherPendingCount }}</span>
                </div>
                <div class="card-body aside-tight">
                  <div v-if="pendingTasks.length === 0" class="field-hint">当前没有待批提交。</div>
                  <div v-else class="todo-list">
                    <button
                      v-for="item in pendingTasks"
                      :key="item.task.task_id"
                      type="button"
                      class="todo"
                      @click="router.push(`/teacher/courses/${item.courseId}/tasks/${item.task.task_id}/grading`)"
                    >
                      <span class="todo__dot"></span>
                      <div>
                        <strong>{{ item.task.topic }} · {{ item.pending }} 份待批</strong>
                        <span>{{ item.courseName }} · {{ item.task.mode === 'interview' ? '结构化面试' : '试讲' }}</span>
                      </div>
                    </button>
                  </div>
                </div>
              </section>

              <section class="card">
                <div class="card-head">
                  <div class="card-head__main">
                    <h2 class="card-title">快捷入口</h2>
                  </div>
                </div>
                <div class="card-body quick-links">
                  <router-link class="quick-link" to="/teacher/question-bank"><AppIcon name="message" />结构化题库</router-link>
                  <router-link class="quick-link" to="/teacher/training/templates"><AppIcon name="layers" />训练模板</router-link>
                  <router-link class="quick-link" to="/courses"><AppIcon name="clipboard" />课程任务</router-link>
                  <router-link class="quick-link" to="/settings/security"><AppIcon name="settings" />账号安全</router-link>
                </div>
              </section>
            </aside>
          </div>
        </template>

        <!-- Admin -->
        <template v-else>
          <div class="stat-strip admin-course-stat-strip">
            <div class="stat"><div class="stat__label">课程总数</div><div class="stat__value">{{ total }}</div><div class="stat__meta">本学期</div></div>
            <div class="stat"><div class="stat__label">启用中</div><div class="stat__value" style="color: var(--success)">{{ activeCount }}</div><div class="stat__meta">学生可见</div></div>
            <div class="stat"><div class="stat__label">已归档</div><div class="stat__value">{{ archivedCount }}</div><div class="stat__meta">只读保留</div></div>
            <div class="stat"><div class="stat__label">在课学生</div><div class="stat__value">{{ studentTotal }}</div><div class="stat__meta">当前列表合计</div></div>
          </div>

          <div class="card">
            <div class="table-wrap">
              <table class="table">
                <thead>
                  <tr><th>课程</th><th>专业</th><th>老师组</th><th class="num">学生</th><th>结束日期</th><th>状态</th><th class="actions">操作</th></tr>
                </thead>
                <tbody>
                  <tr v-for="course in filteredCourses" :key="course.id">
                    <td>
                      <div class="strong">{{ course.name }}</div>
                      <div class="xs faint mono">{{ courseCode(course) }}</div>
                    </td>
                    <td>{{ majorNames(course) }}</td>
                    <td>{{ teacherNames(course) }}</td>
                    <td class="num">{{ course.student_count }}</td>
                    <td>{{ formatDate(course.end_at) }}</td>
                    <td><span :class="statusBadge(course)">{{ statusLabel(course) }}</span></td>
                    <td class="actions">
                      <button type="button" class="btn btn--ghost btn--xs" @click="openAdminDetail(course)">详情</button>
                      <button type="button" class="btn btn--ghost btn--xs" @click="toggleArchive(course)">
                        {{ course.status === 'archived' ? '恢复' : '归档' }}
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">共 {{ total }} 门课程</span>
              <AppPagination
                v-model:page="page"
                :page-size="size"
                :total="total"
                label="课程管理分页"
                @update:page="changePage"
              />
            </div>
          </div>
        </template>
      </template>
    </div>
  </div>
</template>

<style scoped src="../../styles/pages/courses.css"></style>

<style scoped>
.courses-page {
  min-height: 100%;
}

.courses-search {
  flex: 1;
  max-width: 320px;
}

.courses-major {
  width: 170px;
}

.teacher-course-stat-strip,
.admin-course-stat-strip {
  margin-bottom: 22px;
}

.aside-tight {
  padding-top: 8px;
  padding-bottom: 8px;
}

.todo {
  width: 100%;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.todo:hover {
  background: var(--brand-wash);
}

.create-course-card {
  border-style: dashed;
  box-shadow: none;
  cursor: pointer;
}

.create-course-card__button {
  margin-top: 18px;
}

.quick-links {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.quick-link {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 10px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--text-2);
  font-size: 10.5px;
  font-weight: 500;
  text-decoration: none;
}

.quick-link:hover {
  border-color: var(--brand);
  background: var(--brand-wash);
  color: var(--brand);
}

.quick-link [data-icon] > svg {
  width: 14px;
  height: 14px;
}


.course-card__cover .course-card__title {
  margin-top: 14px;
}

@media (max-width: 1180px) {
  .grid--main-aside {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
