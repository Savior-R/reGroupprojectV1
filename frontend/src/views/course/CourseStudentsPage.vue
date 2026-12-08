<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElDrawer,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElPagination,
  ElSelect,
  ElSwitch,
  ElTable,
  ElTableColumn,
  ElTag,
} from 'element-plus'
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
import { getCourseStats } from '../../views/grading/api'
import { useAuthStore } from '../../stores/auth'

/**
 * 课程学生名单（M2-F-02，原型 teacher-course-students.html）。
 *
 * 保留既有能力：按班级批量加人、按账号加人、移出、含历史成员、关键字筛选。
 * 原型中的「候选学生多选」「待处理申请」「学生成绩明细」后端没有对应接口，
 * 这里改为：班级分布按已加载名单统计、学生详情抽屉只展示基本信息并引导到
 * 任务评分页查看成绩，不造假数据。课程平均分取 `GET /courses/{id}/stats`。
 */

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
const classId = ref('')
const studentAccountId = ref('')
const loading = ref(false)
const errorMessage = ref('')
const batchResult = ref<BatchAddStudentsResult | null>(null)
const classes = ref<ClassView[]>([])

const averageFinal = ref<number | null>(null)
const statsLoading = ref(false)

const drawerVisible = ref(false)
const selected = ref<CourseStudentView | null>(null)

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

/** 班级分布按当前已加载页统计；后端没有课程-班级分布接口，这里如实标注口径。 */
const classDistribution = computed(() => {
  const counts = new Map<string, number>()
  for (const student of students.value) {
    if (student.status !== 'active' || !student.class_name) {
      continue
    }
    counts.set(student.class_name, (counts.get(student.class_name) ?? 0) + 1)
  }
  return [...counts.entries()].map(([name, count]) => ({ name, count }))
})

const classCount = computed(() => classDistribution.value.length)

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleString() : '—'
}

/** 当前页内的关键字筛选：匹配姓名 / 账号 ID / 班级名。 */
const displayedStudents = computed(() => {
  const text = keyword.value.trim().toLowerCase()
  if (!text) {
    return students.value
  }
  return students.value.filter((student) =>
    [student.username, student.account_id, student.class_name]
      .filter(Boolean)
      .some((field) => String(field).toLowerCase().includes(text)),
  )
})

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

async function loadStats(): Promise<void> {
  statsLoading.value = true
  try {
    const stats = await getCourseStats(courseId)
    averageFinal.value = stats.summary.average_final
  } catch {
    averageFinal.value = null
  } finally {
    statsLoading.value = false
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
  try {
    await addStudentByAccount(courseId, value)
    ElMessage.success('已加入学生')
    studentAccountId.value = ''
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '添加学生失败')
  }
}

async function remove(student: CourseStudentView): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认将「${student.username || student.account_id}」移出课程？移出后保留历史，学生可重新加入。`,
      '移出学生',
      { type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await removeStudent(courseId, student.account_id)
    ElMessage.success('已移出学生')
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '移出学生失败')
  }
}

function openDetail(student: CourseStudentView): void {
  selected.value = student
  drawerVisible.value = true
}

function openGrading(): void {
  void router.push(`/teacher/courses/${courseId}/tasks`)
}

function onPageChange(next: number): void {
  page.value = next
  void load()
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

onMounted(() => {
  void load()
  void loadStats()
  void loadClasses()
})
</script>

<template>
  <div class="course-students">
    <ElCard>
      <template #header>
        <div class="course-students__header">
          <h1>学生管理</h1>
          <ElButton @click="router.push(`/courses/${courseId}`)">返回课程</ElButton>
        </div>
      </template>

      <div class="course-students__stats">
        <div class="course-students__stat">
          <span class="course-students__stat-value">{{ total }}</span>
          <span class="course-students__stat-label">在课学生</span>
        </div>
        <div class="course-students__stat">
          <span class="course-students__stat-value">{{ classCount }}</span>
          <span class="course-students__stat-label">班级数（按已加载名单）</span>
        </div>
        <div class="course-students__stat">
          <span class="course-students__stat-value">
            {{ statsLoading ? '…' : averageFinal === null ? '—' : averageFinal.toFixed(1) }}
          </span>
          <span class="course-students__stat-label">课程平均分</span>
        </div>
      </div>

      <div class="course-students__toolbar">
        <ElSelect
          v-model="classId"
          filterable
          clearable
          placeholder="选择班级批量加人"
          class="course-students__input"
        >
          <ElOption
            v-for="item in classes"
            :key="item.id"
            :label="classLabel(item)"
            :value="item.id"
          />
        </ElSelect>
        <ElButton @click="addByClass">按班级加人</ElButton>
        <ElInput v-model="studentAccountId" placeholder="学生账号 ID（UUID）" class="course-students__input" />
        <ElButton @click="addByAccount">按账号加人</ElButton>
        <ElInput
          v-model="keyword"
          clearable
          placeholder="按姓名 / 账号 / 班级筛选"
          class="course-students__input"
        />
        <ElSwitch v-model="includeHistory" active-text="含历史成员" @change="load" />
      </div>

      <ElAlert
        v-if="batchResult"
        class="course-students__batch"
        type="info"
        :closable="true"
        :title="`本次共 ${batchResult.total} 人：成功 ${batchResult.success}，跳过 ${batchResult.skipped}`"
      >
        <p v-for="item in batchResult.errors" :key="item.account_id">
          {{ item.account_id }}：{{ item.reason }}
        </p>
      </ElAlert>

      <ElAlert v-if="errorMessage" type="error" :closable="false" show-icon :title="errorMessage" />
      <p v-else-if="loading">加载中…</p>

      <div v-else class="course-students__body">
        <ElTable :data="displayedStudents" row-key="account_id" stripe>
          <ElTableColumn prop="username" label="学生" min-width="140">
            <template #default="{ row }">{{ row.username || row.account_id }}</template>
          </ElTableColumn>
          <ElTableColumn prop="account_id" label="账号 ID" min-width="240" />
          <ElTableColumn label="班级" min-width="140">
            <template #default="{ row }">{{ row.class_name || '—' }}</template>
          </ElTableColumn>
          <ElTableColumn label="加入方式" width="110">
            <template #default="{ row }">{{ METHOD_LABELS[row.join_method as CourseStudentView['join_method']] }}</template>
          </ElTableColumn>
          <ElTableColumn label="状态" width="100">
            <template #default="{ row }">
              <ElTag :type="row.status === 'active' ? 'success' : 'info'" size="small">
                {{ STATUS_LABELS[row.status as CourseStudentView['status']] }}
              </ElTag>
            </template>
          </ElTableColumn>
          <ElTableColumn label="加入时间" width="170">
            <template #default="{ row }">{{ formatDate(row.joined_at) }}</template>
          </ElTableColumn>
          <ElTableColumn label="操作" width="190">
            <template #default="{ row }">
              <ElButton link type="primary" @click="openDetail(row as CourseStudentView)">详情</ElButton>
              <ElButton
                v-if="row.status === 'active'"
                link
                type="primary"
                @click="router.push({ path: '/messages', query: { peer: row.account_id } })"
              >
                消息
              </ElButton>
              <ElButton
                v-if="row.status === 'active'"
                link
                type="danger"
                @click="remove(row as CourseStudentView)"
              >
                移出
              </ElButton>
            </template>
          </ElTableColumn>
        </ElTable>

        <ElPagination
          class="course-students__pagination"
          layout="prev, pager, next, total"
          :current-page="page"
          :page-size="size"
          :total="total"
          @current-change="onPageChange"
        />

        <aside class="course-students__side">
          <ElCard>
            <template #header>
              <h2>班级分布</h2>
              <p class="course-students__hint">课程学生来源 · 按已加载名单统计</p>
            </template>
            <div v-for="item in classDistribution" :key="item.name" class="course-students__dist">
              <span>{{ item.name }}</span>
              <strong>{{ item.count }} 人</strong>
            </div>
            <p v-if="classDistribution.length === 0" class="course-students__hint">暂无班级数据。</p>
          </ElCard>

          <ElCard>
            <template #header>
              <h2>操作说明</h2>
            </template>
            <p class="course-students__hint">移出只解除本课程关系；已提交任务、录像与报告只读保留。</p>
            <p class="course-students__hint">添加只显示本校学生；学生可跨专业加入。</p>
            <p class="course-students__hint">学生个人成绩明细请在任务评分页查看。</p>
            <ElButton class="course-students__side-btn" text type="primary" @click="openGrading">
              前往任务评分
            </ElButton>
          </ElCard>
        </aside>
      </div>
    </ElCard>

    <ElDrawer v-model="drawerVisible" title="学生详情" size="400px">
      <div v-if="selected" class="course-students__drawer">
        <div class="course-students__drawer-head">
          <span class="course-students__avatar">
            {{ (selected.username || selected.account_id).slice(0, 1) }}
          </span>
          <div>
            <strong>{{ selected.username || selected.account_id }}</strong>
            <p class="course-students__hint">
              {{ selected.class_name || '未绑定班级' }} · {{ selected.account_id }}
            </p>
          </div>
          <ElTag size="small" :type="selected.status === 'active' ? 'success' : 'info'">
            {{ STATUS_LABELS[selected.status] }}
          </ElTag>
        </div>
        <dl class="course-students__facts">
          <div><dt>加入方式</dt><dd>{{ METHOD_LABELS[selected.join_method] }}</dd></div>
          <div><dt>加入时间</dt><dd>{{ formatDate(selected.joined_at) }}</dd></div>
          <div><dt>退出时间</dt><dd>{{ formatDate(selected.left_at) }}</dd></div>
        </dl>
        <ElAlert
          type="info"
          :closable="false"
          title="教师只能查看本课程内学生的成绩与提交；个人成绩明细请前往任务评分页查看。"
        />
        <ElButton type="primary" plain @click="openGrading">前往任务评分</ElButton>
      </div>
    </ElDrawer>
  </div>
</template>

<style scoped>
.course-students {
  max-width: 1120px;
  margin: 0 auto;
  padding: 24px;
}

.course-students__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.course-students__header h1 {
  margin: 0;
  font-size: 20px;
}

.course-students__stats {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  padding: 12px 16px;
  margin-bottom: 16px;
  background: var(--el-fill-color-light);
  border-radius: 6px;
}

.course-students__stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.course-students__stat-value {
  font-size: 20px;
  font-weight: 600;
}

.course-students__stat-label {
  font-size: 12px;
  opacity: 0.7;
}

.course-students__toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.course-students__input {
  max-width: 280px;
}

.course-students__batch {
  margin-bottom: 16px;
}

.course-students__body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 280px;
  gap: 16px;
  align-items: start;
}

.course-students__pagination {
  grid-column: 1;
  margin-top: 16px;
  justify-content: flex-end;
}

.course-students__side {
  grid-column: 2;
  grid-row: 1 / span 2;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.course-students__side h2 {
  margin: 0;
  font-size: 15px;
}

.course-students__hint {
  margin: 4px 0 0;
  font-size: 12px;
  opacity: 0.65;
}

.course-students__dist {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}

.course-students__side-btn {
  margin-top: 8px;
}

.course-students__drawer-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.course-students__drawer-head strong {
  font-size: 16px;
}

.course-students__avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: var(--el-fill-color);
  font-size: 15px;
}

.course-students__facts {
  margin: 0 0 16px;
}

.course-students__facts div {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}

.course-students__facts dt {
  opacity: 0.7;
}

.course-students__facts dd {
  margin: 0;
}

@media (max-width: 900px) {
  .course-students__body {
    grid-template-columns: 1fr;
  }

  .course-students__side {
    grid-column: 1;
    grid-row: auto;
  }
}
</style>
