<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppDrawer from '../../components/common/AppDrawer.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import {
  addStudentByAccount,
  addStudentsByClass,
  listStudents,
  removeStudent,
} from '../../api/courses'
import type { BatchAddStudentsResult, CourseStudentView } from '../../api/courses'
import { listPublicClasses } from '../../api/auth'
import type { ClassView } from '../../api/auth'
import { listCourseTasks } from '../../api/tasks'
import type { TaskCardView } from '../../api/tasks'
import { listGradingSubmissions } from '../grading/api'
import type { GradingRow } from '../grading/api'
import { formatScore, statusLabel } from '../grading/ui'
import { useAuthStore } from '../../stores/auth'

/** 课程学生名单：按班级批量加人（允许部分成功）、按账号单个加人、移出学生、查看历史。 */

/** 后端 `student_account_id` 是 UUID，先在本地拦一次，避免把随手输入的文本发到接口换回 400。 */
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const courseId = String(route.params.courseId ?? '')

const students = ref<CourseStudentView[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const includeHistory = ref(false)
const keyword = ref('')
const classFilter = ref('')
const statusFilter = ref<'' | CourseStudentView['status']>('active')
const classId = ref('')
const studentAccountId = ref('')
const loading = ref(false)
const errorMessage = ref('')
const batchResult = ref<BatchAddStudentsResult | null>(null)
const classes = ref<ClassView[]>([])

const isTeacher = computed(() => auth.accountType === 'TEACHER')

const addStudentVisible = ref(false)
const addSubmitting = ref(false)
const removeTarget = ref<CourseStudentView | null>(null)
const removeSubmitting = ref(false)

const gradeDrawer = ref(false)
const gradeStudent = ref<CourseStudentView | null>(null)
const gradeLoading = ref(false)
const gradeError = ref('')
const gradeRows = ref<Array<{ task: TaskCardView; row: GradingRow }>>([])

const METHOD_LABELS: Record<CourseStudentView['join_method'], string> = {
  self: '自主加入',
  class: '按班级',
  account: '按账号',
  admin: '管理员添加',
}

const STATUS_LABELS: Record<CourseStudentView['status'], string> = {
  active: '在课',
  left: '已退出',
  removed: '已移出',
}

const activeCount = computed(() => students.value.filter((student) => student.status === 'active').length)
const classNames = computed(() => {
  const names = new Set<string>()
  for (const student of students.value) {
    if (student.class_name) {
      names.add(student.class_name)
    }
  }
  return [...names]
})
const classDistribution = computed(() => {
  const counts = new Map<string, number>()
  for (const student of students.value) {
    if (student.status !== 'active') {
      continue
    }
    const name = student.class_name || '未绑定班级'
    counts.set(name, (counts.get(name) ?? 0) + 1)
  }
  return [...counts.entries()].map(([name, count]) => ({ name, count }))
})

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleDateString('zh-CN') : '—'
}

/** 当前页内的关键字 / 班级 / 状态筛选。 */
const displayedStudents = computed(() => {
  const text = keyword.value.trim().toLowerCase()
  return students.value.filter((student) => {
    const matchesKeyword =
      !text ||
      [student.username, student.account_id, student.class_name]
        .filter(Boolean)
        .some((field) => String(field).toLowerCase().includes(text))
    const matchesClass = !classFilter.value || student.class_name === classFilter.value
    const matchesStatus = !statusFilter.value || student.status === statusFilter.value
    return matchesKeyword && matchesClass && matchesStatus
  })
})

function statusBadge(status: CourseStudentView['status']): string {
  return status === 'active' ? 'badge badge--success' : 'badge badge--outline'
}

function avatarTone(index: number): string {
  return ['avatar--cinnabar', 'avatar--gold', 'avatar--blue', 'avatar--ink'][index % 4]
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listStudents(courseId, {
      includeHistory: includeHistory.value,
      page: page.value,
      size: size.value,
    })
    students.value = result.items
    total.value = result.total
  } catch (error) {
    errorMessage.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '学生名单加载失败'
  } finally {
    loading.value = false
  }
}

async function addByClass(): Promise<void> {
  const value = classId.value.trim()
  if (!value) {
    ElMessage.warning('请选择班级')
    return
  }
  try {
    batchResult.value = await addStudentsByClass(courseId, value)
    ElMessage.success(
      `批量加人完成：成功 ${batchResult.value.success}，跳过 ${batchResult.value.skipped}`,
    )
    classId.value = ''
    addStudentVisible.value = false
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '批量加人失败')
  }
}

async function addByAccount(): Promise<void> {
  const value = studentAccountId.value.trim()
  if (!value) {
    ElMessage.warning('请填写学生账号 ID')
    return
  }
  if (!UUID_PATTERN.test(value)) {
    ElMessage.warning('账号 ID 需为 UUID 格式，例如 00000000-0000-0000-0000-000000000020')
    return
  }
  addSubmitting.value = true
  try {
    await addStudentByAccount(courseId, value)
    ElMessage.success('已加入学生')
    studentAccountId.value = ''
    addStudentVisible.value = false
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '添加学生失败')
  } finally {
    addSubmitting.value = false
  }
}

function openRemove(student: CourseStudentView): void {
  removeTarget.value = student
}

async function confirmRemove(): Promise<void> {
  const target = removeTarget.value
  if (!target) {
    return
  }
  removeSubmitting.value = true
  try {
    await removeStudent(courseId, target.account_id)
    ElMessage.success('已移出学生')
    removeTarget.value = null
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '移出学生失败')
  } finally {
    removeSubmitting.value = false
  }
}

function onPageChange(next: number): void {
  page.value = next
  void load()
}

async function openGrades(student: CourseStudentView): Promise<void> {
  gradeStudent.value = student
  gradeDrawer.value = true
  gradeLoading.value = true
  gradeError.value = ''
  gradeRows.value = []
  try {
    const taskPage = await listCourseTasks(courseId, { size: 50 })
    const tasks = taskPage.items.filter((task) => task.status !== 'deleted')
    const collected: Array<{ task: TaskCardView; row: GradingRow }> = []
    let cursor = 0

    async function worker(): Promise<void> {
      while (cursor < tasks.length) {
        const task = tasks[cursor]
        cursor += 1
        try {
          const response = await listGradingSubmissions(task.task_id, {
            keyword: student.username || student.account_id,
            size: 100,
          })
          const row = response.items.find(
            (item) => item.student_account_id === student.account_id,
          )
          if (row?.submission_id) {
            collected.push({ task, row })
          }
        } catch {
          // A single task outside the teacher's scope must not blank the drawer.
        }
      }
    }

    await Promise.all(
      Array.from({ length: Math.min(4, tasks.length) }, () => worker()),
    )
    gradeRows.value = collected.sort((a, b) => a.task.topic.localeCompare(b.task.topic, 'zh-CN'))
  } catch (error) {
    gradeError.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '学生成绩加载失败'
  } finally {
    gradeLoading.value = false
  }
}

/** 本校班级下拉：M1 公开接口只返回启用中的班级，避免手填 UUID 填错。 */
async function loadClasses(): Promise<void> {
  if (!auth.schoolId) {
    return
  }
  try {
    classes.value = await listPublicClasses(auth.schoolId)
  } catch {
    classes.value = []
  }
}

function classLabel(item: ClassView): string {
  const prefix = item.major_name ? `${item.major_name} · ` : ''
  return `${prefix}${item.grade} ${item.name}`
}

function setStatusFilter(value: string): void {
  statusFilter.value = value as '' | CourseStudentView['status']
}

onMounted(() => {
  void load()
  void loadClasses()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">COURSE STUDENTS / 课程学生</p>
        <h1 class="page-title">学生管理</h1>
        <p class="page-lead">{{ total }} 名在课学生 · {{ classNames.length }} 个班级。可查看学生课程概览、添加学生或移出课程。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="router.push(`/courses/${courseId}`)">
          <AppIcon name="arrow-left" />返回课程
        </button>
        <button type="button" class="btn btn--primary" @click="addStudentVisible = true">
          <AppIcon name="plus" />添加学生
        </button>
      </div>
    </header>

    <div class="stat-strip students-stat-strip">
      <div class="stat"><div class="stat__label">在课学生</div><div class="stat__value">{{ activeCount }}</div><div class="stat__meta">{{ classNames.length }} 个班级</div></div>
      <div class="stat"><div class="stat__label">已绑定班级</div><div class="stat__value">{{ students.filter((student) => student.class_id).length }}</div><div class="stat__meta">按班级加入</div></div>
      <div class="stat"><div class="stat__label">历史成员</div><div class="stat__value">{{ students.filter((student) => student.status !== 'active').length }}</div><div class="stat__meta">已移出课程</div></div>
      <div class="stat"><div class="stat__label">当前页展示</div><div class="stat__value">{{ displayedStudents.length }}</div><div class="stat__meta">共 {{ total }} 条</div></div>
    </div>

    <div class="students-layout">
      <div class="students-main">
        <div class="card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">在课学生</h2>
              <p class="card-sub">只显示本课程学生；可搜索、筛选与查看成绩</p>
            </div>
            <span class="badge">{{ total }} 名学生</span>
          </div>
          <div class="student-toolbar">
            <label class="input-affix">
              <AppIcon name="search" />
              <input v-model="keyword" class="input" type="search" placeholder="搜索姓名 / 账号 / 班级" aria-label="搜索学生">
            </label>
            <select v-model="classFilter" class="select" aria-label="班级筛选">
              <option value="">全部班级</option>
              <option v-for="name in classNames" :key="name" :value="name">{{ name }}</option>
            </select>
            <select :value="statusFilter" class="select" aria-label="状态筛选" @change="setStatusFilter(($event.target as HTMLSelectElement).value)">
              <option value="">全部状态</option>
              <option value="active">在课</option>
              <option value="left">已退出</option>
              <option value="removed">已移出</option>
            </select>
            <span class="filters__spacer"></span>
            <label class="check-row student-history-toggle">
              <input v-model="includeHistory" type="checkbox" hidden @change="load">
              <span class="check-box"><AppIcon name="check" /></span>
              <span>含历史成员</span>
            </label>
          </div>

          <div v-if="batchResult" class="alert alert--info batch-alert">
            <AppIcon name="info" />
            <div>
              <div class="alert__title">本次共 {{ batchResult.total }} 人：成功 {{ batchResult.success }}，跳过 {{ batchResult.skipped }}</div>
              <p v-for="item in batchResult.errors" :key="item.account_id">{{ item.account_id }}：{{ item.reason }}</p>
            </div>
          </div>

          <ErrorState v-if="errorMessage" title="学生名单加载失败" :message="errorMessage" @retry="load" />
          <LoadingState v-else-if="loading" text="正在加载学生名单…" inline />
          <EmptyState
            v-else-if="displayedStudents.length === 0"
            :title="total === 0 ? '暂无在课学生' : ''"
            :description="total === 0
              ? '当前课程还没有在课学生。可点击「添加学生」按班级或账号加入；学生也可在课程列表自行加入。'
              : '当前筛选下没有学生'"
            icon="users"
          >
            <button
              v-if="total === 0 && isTeacher"
              type="button"
              class="btn btn--primary btn--sm"
              @click="addStudentVisible = true"
            >
              <AppIcon name="plus" />添加学生
            </button>
          </EmptyState>
          <template v-else>
            <div class="table-wrap">
              <table class="table">
                <thead>
                  <tr><th>学生</th><th>班级</th><th>加入方式</th><th>加入时间</th><th>状态</th><th class="actions">操作</th></tr>
                </thead>
                <tbody>
                  <tr v-for="(student, index) in displayedStudents" :key="student.account_id">
                    <td>
                      <div class="student-cell">
                        <span class="avatar avatar--sm" :class="avatarTone(index)">{{ (student.username || '?').slice(0, 1) }}</span>
                        <div class="student-cell__main">
                          <strong>{{ student.username || student.account_id }}</strong>
                          <span class="mono">{{ student.account_id }}</span>
                        </div>
                      </div>
                    </td>
                    <td>{{ student.class_name || '—' }}</td>
                    <td>{{ METHOD_LABELS[student.join_method] }}</td>
                    <td class="xs faint">{{ formatDate(student.joined_at) }}</td>
                    <td><span :class="statusBadge(student.status)">{{ STATUS_LABELS[student.status] }}</span></td>
                    <td class="actions">
                      <button v-if="isTeacher" type="button" class="btn btn--ghost btn--xs" @click="openGrades(student)">详情</button>
                      <button
                        v-if="student.status === 'active' && student.account_id !== auth.accountId"
                        type="button"
                        class="btn btn--ghost btn--xs"
                        @click="router.push({ path: '/messages', query: { peer: student.account_id } })"
                      >
                        消息
                      </button>
                      <button v-if="student.status === 'active'" type="button" class="btn btn--ghost btn--xs action-danger" @click="openRemove(student)">移出</button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">共 {{ total }} 名学生 · 显示 {{ displayedStudents.length }} 条</span>
              <AppPagination
                v-model:page="page"
                :page-size="size"
                :total="total"
                label="课程学生分页"
                @update:page="onPageChange"
              />
            </div>
          </template>
        </div>

        <div class="alert alert--note">
          <AppIcon name="info" />
          <div><span>添加学生只对当前课程生效；移出课程不会删除学生账号与历史提交。</span></div>
        </div>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main"><h2 class="card-title">班级分布</h2><p class="card-sub">课程学生来源</p></div>
            <span class="badge">{{ classDistribution.length }} 个班级</span>
          </div>
          <div class="card-body">
            <div v-if="classDistribution.length === 0" class="field-hint">暂无班级分布数据。</div>
            <div v-else class="class-dist">
              <div v-for="row in classDistribution" :key="row.name" class="class-dist__row">
                <span>{{ row.name }}</span><strong>{{ row.count }} 人</strong>
              </div>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main"><h2 class="card-title">操作提示</h2></div>
          </div>
          <div class="card-body side-tips">
            <span>· 移出课程只解除本课程关系；学生账号与其他课程不受影响。</span>
            <span>· 已提交的任务、录像与报告按保留规则只读保留。</span>
            <span>· 添加只显示本校学生；学生可跨专业加入。</span>
          </div>
        </section>
      </aside>
    </div>

    <AppModal v-model="addStudentVisible" title="添加学生" subtitle="按班级批量加入，或按学生账号 ID 单个加入">
      <div class="add-student-form">
        <label class="field">
          <span class="label">按班级加入</span>
          <select v-model="classId" class="select">
            <option value="">选择班级</option>
            <option v-for="item in classes" :key="item.id" :value="item.id">{{ classLabel(item) }}</option>
          </select>
        </label>
        <button type="button" class="btn btn--secondary btn--sm" @click="addByClass">按班级加人</button>
        <hr class="ink-rule">
        <label class="field">
          <span class="label">按账号加入</span>
          <input v-model="studentAccountId" class="input" placeholder="学生账号 ID（UUID）">
        </label>
        <button type="button" class="btn btn--primary btn--sm" :disabled="addSubmitting" @click="addByAccount">
          <AppIcon name="plus" />{{ addSubmitting ? '添加中…' : '按账号加人' }}
        </button>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="addStudentVisible = false">关闭</button>
      </template>
    </AppModal>

    <AppModal
      :model-value="removeTarget !== null"
      title="移出课程"
      subtitle="只解除本课程关系，不删除学生账号"
      @update:model-value="removeTarget = null"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>将「<strong>{{ removeTarget?.username || removeTarget?.account_id }}</strong>」移出课程后，该学生不能再进入本课程；历史提交、录像与报告按保留规则只读保留。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="removeTarget = null">取消</button>
        <button type="button" class="btn btn--danger-solid" :disabled="removeSubmitting" @click="confirmRemove">
          {{ removeSubmitting ? '移出中…' : '移出课程' }}
        </button>
      </template>
    </AppModal>

    <AppDrawer
      v-model="gradeDrawer"
      title="学生详情"
      subtitle="课程内表现 · 只读"
    >
      <div v-if="gradeStudent" class="student-profile">
        <span class="avatar avatar--lg avatar--cinnabar">{{ (gradeStudent.username || '?').slice(0, 1) }}</span>
        <div class="student-profile__main">
          <strong>{{ gradeStudent.username || gradeStudent.account_id }}</strong>
          <span>{{ gradeStudent.class_name || '未绑定班级' }}</span>
        </div>
        <span :class="statusBadge(gradeStudent.status)">{{ STATUS_LABELS[gradeStudent.status] }}</span>
      </div>

      <div class="drawer-section">
        <h3>任务成绩</h3>
        <p v-if="gradeLoading" class="field-hint">正在汇总该学生的课程任务成绩…</p>
        <div v-else-if="gradeError" class="alert alert--danger"><AppIcon name="alert-triangle" /><span>{{ gradeError }}</span></div>
        <EmptyState v-else-if="gradeRows.length === 0" description="该学生暂无已提交任务成绩" icon="chart" />
        <div v-else class="table-wrap">
          <table class="table table--compact">
            <thead><tr><th>任务</th><th class="num">AI</th><th class="num">教师</th><th class="num">最终</th><th>状态</th></tr></thead>
            <tbody>
              <tr v-for="item in gradeRows" :key="item.task.task_id">
                <td>{{ item.task.topic }}</td>
                <td class="num">{{ formatScore(item.row.final?.ai_total ?? null) }}</td>
                <td class="num">{{ formatScore(item.row.final?.teacher_total ?? null) }}</td>
                <td class="num">{{ formatScore(item.row.final?.final_total ?? null) }}</td>
                <td>{{ statusLabel(item.row.final?.status ?? null) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
      <p class="field-hint drawer-note">仅显示该学生已提交的任务；未完成评分的任务不显示最终分。</p>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="gradeDrawer = false">关闭</button>
        <button
          v-if="gradeStudent"
          type="button"
          class="btn btn--primary"
          @click="router.push(`/teacher/courses/${courseId}/tasks`)"
        >
          <AppIcon name="chart" />查看课程任务
        </button>
      </template>
    </AppDrawer>
  </div>
</template>

<style scoped src="../../styles/pages/teacher-course-students.css"></style>

<style scoped>
.students-stat-strip {
  margin-bottom: 22px;
}

.student-history-toggle {
  white-space: nowrap;
}

.batch-alert {
  margin: 12px 0;
}

.side-tips {
  display: grid;
  gap: 7px;
  color: var(--text-3);
  font-size: 9.5px;
  line-height: 1.6;
}

.add-student-form {
  display: grid;
  gap: 12px;
}

.drawer-note {
  margin-top: 14px;
}

.student-profile {
  display: flex;
  align-items: center;
  gap: 12px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--line);
}

.student-profile__main {
  display: grid;
  flex: 1;
  gap: 3px;
}

.student-profile__main strong {
  color: var(--text);
  font-family: var(--font-serif);
  font-size: 18px;
}

.student-profile__main span {
  color: var(--text-3);
  font-size: 10px;
}

.drawer-section {
  margin-top: 18px;
}

.drawer-section h3 {
  margin-bottom: 10px;
  font-size: 15px;
}
</style>
