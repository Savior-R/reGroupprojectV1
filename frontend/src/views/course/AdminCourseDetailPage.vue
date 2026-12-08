<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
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
  ElPagination,
  ElTable,
  ElTableColumn,
  ElTabPane,
  ElTabs,
  ElTag,
} from 'element-plus'
import type { TabPaneName } from 'element-plus'
import { ApiError } from '../../types/api'
import {
  archiveCourse,
  getCourse,
  listStudents,
  listTeachers,
  restoreCourse,
  updateCourse,
} from '../../api/courses'
import type { CourseDetailView, CourseStudentView, CourseTeacherView } from '../../api/courses'

/**
 * 管理员课程详情（M2-F-03，原型 admin-course-detail.html）。
 *
 * 只读概览 / 学生 / 老师组，加编辑元数据与归档。不展示任务、评分、报告、统计入口。
 *
 * 契约边界：`PATCH /courses/{id}` 只能改 `name` / `end_at`，原型中的课程代码 / 学分 /
 * 学期 / 开始日期 / 元数据变更历史后端没有字段或接口，本页不渲染。
 */

const route = useRoute()
const router = useRouter()
const courseId = String(route.params.courseId ?? '')

const TAB_QUERY_KEY = 'tab'
const TABS = [
  { name: 'overview', label: '概览' },
  { name: 'students', label: '学生' },
  { name: 'teachers', label: '老师组' },
] as const

type TabName = (typeof TABS)[number]['name']

const course = ref<CourseDetailView | null>(null)
const teachers = ref<CourseTeacherView[]>([])
const students = ref<CourseStudentView[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(false)
const errorMessage = ref('')
const activeTab = ref<TabName>('overview')

const editVisible = ref(false)
const editForm = ref<{ name: string; endAt: string | null }>({ name: '', endAt: null })
const editSubmitting = ref(false)
const editError = ref('')

const STATUS_LABELS: Record<CourseDetailView['status'], string> = {
  active: '启用中',
  archived: '已归档',
}

const STUDENT_STATUS: Record<CourseStudentView['status'], string> = {
  active: '在课',
  left: '已退出',
  removed: '已移出',
}

const TEACHER_STATUS: Record<CourseTeacherView['status'], string> = {
  active: '在任',
  removed: '已移除',
}

const JOIN_METHOD: Record<CourseStudentView['join_method'], string> = {
  self: '自主加入',
  class: '按班级',
  account: '按账号',
  admin: '管理员添加',
}

const className = computed(() => course.value?.majors.map((m) => m.name || m.id).join('、') || '—')
const teacherNames = computed(() =>
  course.value?.teachers.map((t) => t.username || t.account_id).join('、') || '—',
)

/** 班级数按当前已加载页统计；后端没有课程-班级分布接口，这里如实标注口径。 */
const classCount = computed(() => new Set(students.value.map((s) => s.class_name).filter(Boolean)).size)

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleString() : '—'
}

function isEnded(): boolean {
  return course.value?.ended ?? false
}

function statusLabel(): string {
  if (course.value?.status === 'archived') {
    return STATUS_LABELS.archived
  }
  return isEnded() ? '已结束' : '启用中'
}

function statusTagType(): 'success' | 'warning' | 'info' {
  if (course.value?.status === 'archived') {
    return 'info'
  }
  return isEnded() ? 'warning' : 'success'
}

function studentVisible(): string {
  if (course.value?.status === 'archived') {
    return '否（已归档）'
  }
  return '是'
}

function applyQueryTab(): void {
  const raw = route.query[TAB_QUERY_KEY]
  const value = Array.isArray(raw) ? raw[0] : raw
  activeTab.value = TABS.some((tab) => tab.name === value) ? (value as TabName) : 'overview'
}

function onTabChange(name: TabPaneName): void {
  const value = String(name) as TabName
  activeTab.value = value
  void router.replace({ query: { ...route.query, [TAB_QUERY_KEY]: value } })
}

async function loadStudents(): Promise<void> {
  try {
    const result = await listStudents(courseId, { page: page.value, size: size.value })
    students.value = result.items
    total.value = result.total
  } catch (error) {
    students.value = []
    total.value = 0
    errorMessage.value = error instanceof ApiError ? error.message : '学生名单加载失败'
  }
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    course.value = await getCourse(courseId)
    teachers.value = await listTeachers(courseId)
  } catch (error) {
    errorMessage.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '课程加载失败'
  } finally {
    loading.value = false
  }
  await loadStudents()
}

function openEdit(): void {
  if (!course.value) {
    return
  }
  editForm.value = {
    name: course.value.name,
    endAt: course.value.end_at ? new Date(course.value.end_at).toISOString().slice(0, 19) : null,
  }
  editError.value = ''
  editVisible.value = true
}

async function saveEdit(): Promise<void> {
  if (!editForm.value.name.trim()) {
    editError.value = '课程名称不能为空'
    return
  }
  editSubmitting.value = true
  editError.value = ''
  try {
    await updateCourse(courseId, {
      name: editForm.value.name.trim(),
      end_at: editForm.value.endAt ? new Date(editForm.value.endAt).toISOString() : null,
    })
    ElMessage.success('课程信息已保存')
    editVisible.value = false
    await load()
  } catch (error) {
    editError.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '课程更新失败'
  } finally {
    editSubmitting.value = false
  }
}

async function toggleArchive(): Promise<void> {
  if (!course.value) {
    return
  }
  const archiving = course.value.status !== 'archived'
  try {
    await ElMessageBox.confirm(
      archiving
        ? `归档「${course.value.name}」后，学生与教师不能再进入课程发起新任务；历史数据只读保留。归档需要二次确认。`
        : `确认恢复课程「${course.value.name}」？`,
      archiving ? '归档课程' : '恢复课程',
      { type: 'warning', confirmButtonText: archiving ? '确认归档' : '确认恢复', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    if (archiving) {
      await archiveCourse(courseId)
    } else {
      await restoreCourse(courseId)
    }
    ElMessage.success(archiving ? '课程已归档' : '课程已恢复')
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '操作失败')
  }
}

function onPageChange(next: number): void {
  page.value = next
  void loadStudents()
}

function backToCourses(): void {
  void router.push('/courses')
}

watch(() => route.query, applyQueryTab)

onMounted(() => {
  applyQueryTab()
  void load()
})
</script>

<template>
  <div class="admin-course">
    <div class="admin-course__back">
      <ElButton link type="primary" @click="backToCourses">课程管理</ElButton>
      <span class="admin-course__sep">/</span>
      <span>{{ course?.name ?? '课程' }}</span>
      <span class="admin-course__sep">/</span>
      <span class="admin-course__current">详情</span>
    </div>

    <ElAlert v-if="errorMessage" type="error" :closable="false" show-icon :title="errorMessage" />
    <p v-else-if="loading" class="admin-course__state">加载中…</p>

    <template v-else-if="course">
      <ElCard class="admin-course__hero">
        <div class="admin-course__hero-main">
          <p class="admin-course__eyebrow">ADMIN / COURSE</p>
          <h1>{{ course.name }}</h1>
          <p class="admin-course__lead">
            {{ className }} · {{ teacherNames }}。管理员只维护课程元数据，不进入任务、评分、统计与评测业务。
          </p>
        </div>
        <div class="admin-course__hero-side">
          <div class="admin-course__chips">
            <span>{{ course.student_count }} 名学生</span>
            <span>{{ classCount }} 个班级（按已加载名单统计）</span>
            <span>{{ teachers.length }} 名教师</span>
            <ElTag :type="statusTagType()" size="small">{{ statusLabel() }}</ElTag>
          </div>
          <div class="admin-course__hero-actions">
            <ElButton @click="openEdit">编辑课程信息</ElButton>
            <ElButton v-if="course.status === 'archived'" type="success" @click="toggleArchive">恢复课程</ElButton>
            <ElButton v-else type="danger" plain @click="toggleArchive">归档课程</ElButton>
          </div>
        </div>
      </ElCard>

      <ElTabs v-model="activeTab" class="admin-course__tabs" @tab-change="onTabChange">
        <ElTabPane
          v-for="tab in TABS"
          :key="tab.name"
          :label="tab.label"
          :name="tab.name"
        />
      </ElTabs>

      <div v-show="activeTab === 'overview'" class="admin-course__grid">
        <ElCard>
          <template #header>
            <h2>课程概览</h2>
            <p class="admin-course__hint">管理员可维护的课程元数据</p>
          </template>
          <ElDescriptions :column="2" border>
            <ElDescriptionsItem label="专业范围">{{ className }}</ElDescriptionsItem>
            <ElDescriptionsItem label="结束日期">{{ formatDate(course.end_at) }}</ElDescriptionsItem>
            <ElDescriptionsItem label="创建人">{{ course.created_by }}</ElDescriptionsItem>
            <ElDescriptionsItem label="创建时间">{{ formatDate(course.created_at) }}</ElDescriptionsItem>
            <ElDescriptionsItem label="归档时间">{{ formatDate(course.archived_at) }}</ElDescriptionsItem>
            <ElDescriptionsItem label="最近更新">{{ formatDate(course.created_at) }}（以后端字段为准）</ElDescriptionsItem>
          </ElDescriptions>
          <p class="admin-course__note">
            管理员不参与任务发布、学生提交、评分与 AI 评测；归档只影响课程的活跃状态，历史数据只读保留。
          </p>
        </ElCard>

        <aside class="admin-course__side">
          <ElCard>
            <template #header>
              <h2>课程状态</h2>
            </template>
            <dl class="admin-course__facts">
              <div><dt>当前状态</dt><dd>{{ statusLabel() }}</dd></div>
              <div><dt>归档状态</dt><dd>{{ course.status === 'archived' ? '已归档' : '未归档' }}</dd></div>
              <div><dt>学生可见</dt><dd>{{ studentVisible() }}</dd></div>
            </dl>
          </ElCard>

          <ElCard class="admin-course__side-card">
            <template #header>
              <h2>管理员边界</h2>
            </template>
            <p class="admin-course__note">只维护课程名称、专业范围与结束日期。</p>
            <p class="admin-course__note">不进入任务、评分、报告与统计；不查看学生成绩明细。</p>
            <p class="admin-course__note">归档后课程退出活跃列表，历史数据只读保留。</p>
          </ElCard>
        </aside>
      </div>

      <div v-show="activeTab === 'students'">
        <ElCard>
          <template #header>
            <h2>学生概览</h2>
            <p class="admin-course__hint">只读名单 · 按后端返回顺序</p>
          </template>
          <ElTable :data="students" row-key="account_id" stripe>
            <ElTableColumn prop="username" label="学生" min-width="140">
              <template #default="{ row }">{{ row.username || row.account_id }}</template>
            </ElTableColumn>
            <ElTableColumn label="班级" min-width="140">
              <template #default="{ row }">{{ row.class_name || '—' }}</template>
            </ElTableColumn>
            <ElTableColumn label="加入方式" width="120">
              <template #default="{ row }">{{ JOIN_METHOD[row.join_method as CourseStudentView['join_method']] }}</template>
            </ElTableColumn>
            <ElTableColumn label="状态" width="100">
              <template #default="{ row }">
                <ElTag :type="row.status === 'active' ? 'success' : 'info'" size="small">
                  {{ STUDENT_STATUS[row.status as CourseStudentView['status']] }}
                </ElTag>
              </template>
            </ElTableColumn>
            <ElTableColumn label="加入时间" width="180">
              <template #default="{ row }">{{ formatDate(row.joined_at) }}</template>
            </ElTableColumn>
          </ElTable>
          <ElPagination
            class="admin-course__pagination"
            layout="prev, pager, next, total"
            :current-page="page"
            :page-size="size"
            :total="total"
            @current-change="onPageChange"
          />
        </ElCard>
      </div>

      <div v-show="activeTab === 'teachers'">
        <ElCard>
          <template #header>
            <h2>老师组</h2>
            <p class="admin-course__hint">只读 · 成员维护由教师 / 管理员负责</p>
          </template>
          <ElTable :data="teachers" row-key="account_id" stripe>
            <ElTableColumn prop="username" label="教师" min-width="160">
              <template #default="{ row }">{{ row.username || row.account_id }}</template>
            </ElTableColumn>
            <ElTableColumn label="状态" width="100">
              <template #default="{ row }">
                <ElTag :type="row.status === 'active' ? 'success' : 'info'" size="small">
                  {{ TEACHER_STATUS[row.status as CourseTeacherView['status']] }}
                </ElTag>
              </template>
            </ElTableColumn>
            <ElTableColumn label="加入时间" width="180">
              <template #default="{ row }">{{ formatDate(row.joined_at) }}</template>
            </ElTableColumn>
          </ElTable>
        </ElCard>
      </div>
    </template>

    <ElDialog v-model="editVisible" title="编辑课程信息" width="520px">
      <p class="admin-course__hint">只修改元数据；任务、评分与评测不在管理员范围。</p>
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
      <p v-if="editError" class="admin-course__error">{{ editError }}</p>
      <template #footer>
        <ElButton @click="editVisible = false">取消</ElButton>
        <ElButton type="primary" :loading="editSubmitting" @click="saveEdit">保存修改</ElButton>
      </template>
    </ElDialog>
  </div>
</template>

<style scoped>
.admin-course {
  max-width: 1120px;
  margin: 0 auto;
  padding: 24px;
}

.admin-course__back {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 16px;
  font-size: 13px;
}

.admin-course__sep {
  opacity: 0.5;
}

.admin-course__current {
  opacity: 0.7;
}

.admin-course__state {
  padding: 24px 0;
  text-align: center;
  opacity: 0.7;
}

.admin-course__hero {
  margin-bottom: 16px;
}

.admin-course__hero :deep(.el-card__body) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.admin-course__eyebrow {
  margin: 0 0 4px;
  font-size: 12px;
  letter-spacing: 0.08em;
  opacity: 0.6;
}

.admin-course__hero h1,
.admin-course__side-card h2,
.admin-course__grid h2 {
  margin: 0;
  font-size: 20px;
}

.admin-course__lead {
  margin: 8px 0 0;
  font-size: 13px;
  opacity: 0.75;
}

.admin-course__hero-side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 12px;
}

.admin-course__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 12px;
  opacity: 0.85;
}

.admin-course__hero-actions {
  display: flex;
  gap: 8px;
}

.admin-course__tabs {
  margin-bottom: 16px;
}

.admin-course__grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: 16px;
  align-items: start;
}

.admin-course__side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.admin-course__hint {
  margin: 4px 0 0;
  font-size: 12px;
  opacity: 0.65;
}

.admin-course__note {
  margin: 12px 0 0;
  font-size: 12px;
  opacity: 0.75;
}

.admin-course__facts {
  margin: 0;
}

.admin-course__facts div {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}

.admin-course__facts dt {
  opacity: 0.7;
}

.admin-course__facts dd {
  margin: 0;
}

.admin-course__pagination {
  margin-top: 16px;
  justify-content: flex-end;
}

.admin-course__error {
  margin: 8px 0 0;
  color: var(--el-color-danger);
  font-size: 13px;
}

@media (max-width: 900px) {
  .admin-course__grid {
    grid-template-columns: 1fr;
  }
}
</style>
