<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElDatePicker,
  ElDescriptions,
  ElDescriptionsItem,
  ElDialog,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElTag,
} from 'element-plus'
import { useAuthStore } from '../../stores/auth'
import { ApiError } from '../../types/api'
import {
  archiveCourse,
  getCourse,
  joinCourse,
  leaveCourse,
  listTeachers,
  restoreCourse,
  updateCourse,
} from '../../api/courses'
import type { CourseDetailView, CourseTeacherView } from '../../api/courses'
import { listCourseTasks, listStudentTasks } from '../../api/tasks'
import type { StudentTaskView, TaskCardView, TaskMode } from '../../api/tasks'
import { listStudentResults } from '../../views/grading/api'
import type { StudentResultRow } from '../../views/grading/api'

/**
 * 课程详情（M2-F-05，原型 course-detail.html）。
 *
 * 只保留返回面包屑，不提供页内角色 / 课程切换（README V1.4）；学生 / 教师面板由
 * 真实登录角色决定。任务与成绩复用已有接口：学生任务用 `listStudentTasks` 按
 * `course_id` 过滤，我的成绩用 `listStudentResults` 按 `course_name` 过滤。
 */

const MODE_LABELS: Record<TaskMode, string> = {
  free: '自由试讲',
  scenario: '情景试讲',
  interview: '结构化面试',
}

const ASSIGNMENT_TABS = [
  { value: 'all', label: '全部' },
  { value: 'assigned', label: '待开始' },
  { value: 'submitted', label: '已提交' },
] as const

type AssignmentFilter = (typeof ASSIGNMENT_TABS)[number]['value']

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const course = ref<CourseDetailView | null>(null)
const teachers = ref<CourseTeacherView[]>([])
const studentTasks = ref<StudentTaskView[]>([])
const teacherTasks = ref<TaskCardView[]>([])
const myResults = ref<StudentResultRow[]>([])
const loading = ref(true)
const errorMessage = ref('')
const taskFilter = ref<AssignmentFilter>('all')

const isAdmin = computed(() => auth.accountType === 'ADMIN')
const isTeacher = computed(() => auth.accountType === 'TEACHER')
const isStudent = computed(() => auth.accountType === 'STUDENT')
const courseId = computed(() => String(route.params.courseId ?? ''))

const editVisible = ref(false)
const editForm = ref<{ name: string; endAt: string | null }>({ name: '', endAt: null })

const className = computed(() => course.value?.majors.map((m) => m.name || m.id).join('、') || '—')
const teacherNames = computed(() =>
  course.value?.teachers.map((t) => t.username || t.account_id).join('、') || '—',
)

const studentTaskList = computed(() =>
  studentTasks.value.filter((task) => task.course_id === courseId.value),
)

const filteredStudentTasks = computed(() => {
  if (taskFilter.value === 'all') {
    return studentTaskList.value
  }
  return studentTaskList.value.filter((task) => task.assignment_status === taskFilter.value)
})

const taskCount = computed(() =>
  isStudent.value ? studentTaskList.value.length : teacherTasks.value.length,
)

const teacherTaskStatus = (task: TaskCardView): string =>
  task.status === 'published' ? '已发布' : '已关闭'

const myAverage = computed(() => {
  const scored = myResults.value
    .filter((row) => row.final_total !== null)
    .map((row) => row.final_total as number)
  if (scored.length === 0) {
    return null
  }
  return scored.reduce((sum, value) => sum + value, 0) / scored.length
})

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleString() : '—'
}

function statusLabel(value: CourseDetailView): string {
  if (value.status === 'archived') {
    return '已归档'
  }
  return value.ended ? '已结束' : '启用中'
}

function studentTaskStatus(task: StudentTaskView): string {
  return task.assignment_status === 'submitted' ? '已提交' : '待开始'
}

function openEdit(): void {
  if (!course.value) {
    return
  }
  editForm.value = {
    name: course.value.name,
    endAt: course.value.end_at ? new Date(course.value.end_at).toISOString().slice(0, 19) : null,
  }
  editVisible.value = true
}

async function saveEdit(): Promise<void> {
  if (!editForm.value.name.trim()) {
    ElMessage.error('课程名称不能为空')
    return
  }
  try {
    await updateCourse(courseId.value, {
      name: editForm.value.name.trim(),
      end_at: editForm.value.endAt ? new Date(editForm.value.endAt).toISOString() : null,
    })
    ElMessage.success('课程已更新')
    editVisible.value = false
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '课程更新失败')
  }
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    course.value = await getCourse(courseId.value)
    teachers.value = await listTeachers(courseId.value)
    if (isStudent.value) {
      const result = await listStudentTasks(1, 100)
      studentTasks.value = result.items
      const results = await listStudentResults(1, 100)
      myResults.value = course.value
        ? results.items.filter((row) => row.course_name === course.value?.name)
        : []
    }
    if (isTeacher.value || isAdmin.value) {
      const result = await listCourseTasks(courseId.value, { page: 1, size: 100 })
      teacherTasks.value = result.items
    }
  } catch (error) {
    errorMessage.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '课程加载失败'
  } finally {
    loading.value = false
  }
}

async function join(): Promise<void> {
  try {
    await joinCourse(courseId.value)
    ElMessage.success('已加入课程')
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '加入课程失败')
  }
}

async function leave(): Promise<void> {
  try {
    await ElMessageBox.confirm('确认退出该课程？退出后可重新加入。', '退出课程', { type: 'warning' })
  } catch {
    return
  }
  try {
    await leaveCourse(courseId.value)
    ElMessage.success('已退出课程')
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '退出课程失败')
  }
}

async function toggleArchive(): Promise<void> {
  if (!course.value) {
    return
  }
  const archiving = course.value.status !== 'archived'
  try {
    await ElMessageBox.confirm(
      archiving ? '归档后学生不可见、不可加入，确认归档？' : '确认恢复该课程？',
      archiving ? '归档课程' : '恢复课程',
      { type: 'warning' },
    )
  } catch {
    return
  }
  try {
    if (archiving) {
      await archiveCourse(courseId.value)
    } else {
      await restoreCourse(courseId.value)
    }
    ElMessage.success(archiving ? '课程已归档' : '课程已恢复')
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '操作失败')
  }
}

function openTask(task: StudentTaskView): void {
  if (task.assignment_status === 'submitted') {
    void router.push('/student/results')
    return
  }
  void router.push(`/student/tasks/${task.task_id}`)
}

function openTeacherTasks(): void {
  void router.push(`/teacher/courses/${courseId.value}/tasks`)
}

function openCourseStats(): void {
  void router.push(`/teacher/courses/${courseId.value}/stats`)
}

function openMyResults(): void {
  void router.push('/student/results')
}

onMounted(load)
</script>

<template>
  <div class="course-detail">
    <div class="course-detail__back">
      <ElButton link type="primary" @click="router.push('/courses')">课程</ElButton>
      <span class="course-detail__sep">/</span>
      <span>{{ course?.name ?? '课程详情' }}</span>
    </div>

    <ElAlert v-if="errorMessage" type="error" :closable="false" show-icon :title="errorMessage" />
    <p v-else-if="loading" class="course-detail__state">加载中…</p>

    <template v-else-if="course">
      <ElCard class="course-detail__hero">
        <div class="course-detail__hero-main">
          <h1>{{ course.name }}</h1>
          <ElTag size="small" :type="course.status === 'archived' ? 'info' : course.ended ? 'warning' : 'success'">
            {{ statusLabel(course) }}
          </ElTag>
          <p class="course-detail__lead">{{ className }} · {{ teacherNames }} · {{ course.student_count }} 名学生</p>
        </div>
        <div class="course-detail__actions">
          <template v-if="isStudent">
            <ElButton type="primary" @click="openMyResults">我的成绩</ElButton>
            <ElButton v-if="course.can_join" type="primary" plain @click="join">加入课程</ElButton>
            <ElButton v-if="course.can_leave" plain @click="leave">退出课程</ElButton>
          </template>
          <template v-else>
            <ElButton v-if="course.can_manage" type="primary" @click="openTeacherTasks">课程任务</ElButton>
            <ElButton v-if="course.can_manage" plain @click="router.push(`/courses/${courseId}/students`)">
              学生管理
            </ElButton>
            <ElButton v-if="isTeacher && course.can_manage" plain @click="openCourseStats">课程统计</ElButton>
            <ElButton v-if="course.can_manage" plain @click="openEdit">编辑课程</ElButton>
          </template>
          <ElButton v-if="isAdmin && course.can_archive" type="warning" plain @click="toggleArchive">归档</ElButton>
          <ElButton v-if="isAdmin && course.can_restore" type="success" plain @click="toggleArchive">恢复</ElButton>
        </div>
      </ElCard>

      <div class="course-detail__grid">
        <div class="course-detail__main">
          <ElCard>
            <template #header>
              <div class="course-detail__head">
                <div>
                  <h2>当前课程任务</h2>
                  <p class="course-detail__hint">共 {{ taskCount }} 个任务</p>
                </div>
                <ElButton v-if="course.can_manage" link type="primary" @click="openTeacherTasks">查看全部任务</ElButton>
              </div>
              <div v-if="isStudent" class="course-detail__tabs">
                <ElButton
                  v-for="tab in ASSIGNMENT_TABS"
                  :key="tab.value"
                  size="small"
                  :type="taskFilter === tab.value ? 'primary' : 'info'"
                  :plain="taskFilter !== tab.value"
                  @click="taskFilter = tab.value"
                >
                  {{ tab.label }}
                </ElButton>
              </div>
            </template>

            <p v-if="taskCount === 0" class="course-detail__empty">本课程还没有任务。</p>
            <ul v-else class="course-detail__tasks">
              <li v-for="task in filteredStudentTasks" :key="task.task_id" class="course-detail__task">
                <div class="course-detail__task-main">
                  <div class="course-detail__task-top">
                    <ElTag size="small" effect="plain">{{ MODE_LABELS[task.mode] }}</ElTag>
                    <ElTag size="small" :type="task.assignment_status === 'submitted' ? 'success' : 'warning'">
                      {{ studentTaskStatus(task) }}
                    </ElTag>
                  </div>
                  <h3>{{ task.topic }}</h3>
                  <p class="course-detail__hint">
                    {{ Math.round(task.duration_seconds / 60) }} 分钟 ·
                    {{ task.assignment_status === 'submitted' ? '已提交' : '待开始' }}
                  </p>
                </div>
                <ElButton size="small" @click="openTask(task)">
                  {{ task.assignment_status === 'submitted' ? '查看成绩' : '课前检查' }}
                </ElButton>
              </li>
              <li v-for="task in teacherTasks" :key="task.task_id" class="course-detail__task">
                <div class="course-detail__task-main">
                  <div class="course-detail__task-top">
                    <ElTag size="small" effect="plain">{{ MODE_LABELS[task.mode] }}</ElTag>
                    <ElTag size="small" :type="task.status === 'published' ? 'success' : 'info'">
                      {{ teacherTaskStatus(task) }}
                    </ElTag>
                  </div>
                  <h3>{{ task.topic }}</h3>
                  <p class="course-detail__hint">
                    提交 {{ task.submitted_count }} / {{ task.assigned_count }} ·
                    {{ task.published_at ? formatDate(task.published_at) : '未发布' }}
                  </p>
                </div>
                <ElButton size="small" plain @click="openTeacherTasks">任务管理</ElButton>
              </li>
            </ul>
          </ElCard>

          <ElCard v-if="isStudent" class="course-detail__note">
            <template #header>
              <h2>课程说明</h2>
            </template>
            <p class="course-detail__hint">
              任务需完成课堂录制并在截止时间前提交；提交后回放只读，AI 报告通常 1—3 分钟生成。
            </p>
          </ElCard>
        </div>

        <aside class="course-detail__side">
          <ElCard>
            <template #header>
              <h2>课程信息</h2>
            </template>
            <ElDescriptions :column="1" border>
              <ElDescriptionsItem label="专业范围">{{ className }}</ElDescriptionsItem>
              <ElDescriptionsItem label="学生">{{ course.student_count }} 人</ElDescriptionsItem>
              <ElDescriptionsItem label="结束日期">{{ formatDate(course.end_at) }}</ElDescriptionsItem>
            </ElDescriptions>
          </ElCard>

          <ElCard>
            <template #header>
              <h2>老师组</h2>
              <p class="course-detail__hint">可联系课程教师</p>
            </template>
            <ul class="course-detail__teachers">
              <li v-for="teacher in teachers" :key="teacher.account_id">
                <span class="course-detail__avatar">{{ (teacher.username || teacher.account_id).slice(0, 1) }}</span>
                <div>
                  <strong>{{ teacher.username || teacher.account_id }}</strong>
                  <p class="course-detail__hint">{{ teacher.status === 'active' ? '课程教师' : '已移除' }}</p>
                </div>
                <ElButton
                  v-if="teacher.account_id !== auth.accountId"
                  link
                  type="primary"
                  @click="router.push({ path: '/messages', query: { peer: teacher.account_id } })"
                >
                  消息
                </ElButton>
              </li>
              <li v-if="teachers.length === 0" class="course-detail__hint">暂无老师组信息。</li>
            </ul>
            <ElButton
              v-if="course.can_manage"
              class="course-detail__side-btn"
              text
              type="primary"
              @click="router.push(`/courses/${courseId}/teachers`)"
            >
              管理老师组
            </ElButton>
          </ElCard>

          <ElCard v-if="isStudent">
            <template #header>
              <h2>我的成绩</h2>
              <p class="course-detail__hint">本课程已完成任务</p>
            </template>
            <p class="course-detail__score">
              {{ myAverage === null ? '—' : myAverage.toFixed(1) }}
              <small>/ 100</small>
            </p>
            <p class="course-detail__hint">已完成 {{ myResults.length }} 个任务</p>
            <ul class="course-detail__results">
              <li v-for="row in myResults" :key="row.submission_id">
                <span>{{ row.task_title }}</span>
                <strong>{{ row.final_total === null ? '待评分' : row.final_total.toFixed(1) }}</strong>
              </li>
            </ul>
            <ElButton class="course-detail__side-btn" text type="primary" @click="openMyResults">
              查看课程成绩
            </ElButton>
          </ElCard>
        </aside>
      </div>
    </template>

    <ElDialog v-model="editVisible" title="编辑课程" width="520px">
      <ElForm :model="editForm" label-width="90px">
        <ElFormItem label="课程名称" required>
          <ElInput v-model="editForm.name" maxlength="150" show-word-limit />
        </ElFormItem>
        <ElFormItem label="结束日期">
          <ElDatePicker
            v-model="editForm.endAt"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="留空表示不设置"
            style="width: 100%"
          />
        </ElFormItem>
      </ElForm>
      <template #footer>
        <ElButton @click="editVisible = false">取消</ElButton>
        <ElButton type="primary" @click="saveEdit">保存</ElButton>
      </template>
    </ElDialog>
  </div>
</template>

<style scoped>
.course-detail {
  max-width: 1120px;
  margin: 0 auto;
  padding: 24px;
}

.course-detail__back {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 16px;
  font-size: 13px;
}

.course-detail__sep {
  opacity: 0.5;
}

.course-detail__state {
  padding: 24px 0;
  text-align: center;
  opacity: 0.7;
}

.course-detail__hero {
  margin-bottom: 16px;
}

.course-detail__hero :deep(.el-card__body) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.course-detail__hero-main h1 {
  display: inline-block;
  margin: 0 8px 0 0;
  font-size: 22px;
}

.course-detail__lead {
  margin: 8px 0 0;
  font-size: 13px;
  opacity: 0.75;
}

.course-detail__actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}

.course-detail__grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: 16px;
  align-items: start;
}

.course-detail__main,
.course-detail__side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.course-detail__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.course-detail__head h2,
.course-detail__note h2,
.course-detail__side h2 {
  margin: 0;
  font-size: 16px;
}

.course-detail__hint {
  margin: 4px 0 0;
  font-size: 12px;
  opacity: 0.65;
}

.course-detail__tabs {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}

.course-detail__empty {
  padding: 12px 0;
  opacity: 0.7;
}

.course-detail__tasks {
  margin: 0;
  padding: 0;
  list-style: none;
}

.course-detail__task {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.course-detail__task-main h3 {
  margin: 6px 0 0;
  font-size: 14px;
}

.course-detail__task-top {
  display: flex;
  gap: 8px;
}

.course-detail__teachers {
  margin: 0;
  padding: 0;
  list-style: none;
}

.course-detail__teachers li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 0;
}

.course-detail__teachers strong {
  font-size: 14px;
}

.course-detail__avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--el-fill-color);
  font-size: 13px;
}

.course-detail__side-btn {
  margin-top: 8px;
}

.course-detail__score {
  margin: 0;
  font-size: 26px;
  font-weight: 600;
}

.course-detail__score small {
  font-size: 13px;
  font-weight: 400;
  opacity: 0.6;
}

.course-detail__results {
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}

.course-detail__results li {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}

@media (max-width: 900px) {
  .course-detail__grid {
    grid-template-columns: 1fr;
  }
}
</style>
