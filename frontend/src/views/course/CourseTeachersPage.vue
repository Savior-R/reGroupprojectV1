<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import {
  addTeacher,
  getCourse,
  listTeacherCandidates,
  listTeachers,
  removeTeacher,
} from '../../api/courses'
import type { CourseDetailView, CourseTeacherView, TeacherBrief } from '../../api/courses'

/** 课程老师组：组内平权，任何在组教师或本校管理员可增删；至少保留一名有效教师。 */

const route = useRoute()
const router = useRouter()
const courseId = String(route.params.courseId ?? '')

const teachers = ref<CourseTeacherView[]>([])
const includeHistory = ref(false)
const loading = ref(false)
const adding = ref(false)
const errorMessage = ref('')
const removeTarget = ref<CourseTeacherView | null>(null)
const removing = ref(false)

const activeCount = ref(0)
const course = ref<CourseDetailView | null>(null)
const teacherPickerVisible = ref(false)
const candidateQuery = ref('')
const candidates = ref<TeacherBrief[]>([])
const candidateLoading = ref(false)
const candidateError = ref('')
const selectedCandidate = ref<TeacherBrief | null>(null)

const activeTeacherIds = computed(
  () => new Set(teachers.value.filter((teacher) => teacher.status === 'active').map((teacher) => teacher.account_id)),
)
const filteredCandidates = computed(() => {
  const query = candidateQuery.value.trim().toLowerCase()
  return candidates.value.filter((candidate) => {
    if (activeTeacherIds.value.has(candidate.account_id)) {
      return false
    }
    return !query || candidate.username.toLowerCase().includes(query)
  })
})

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleString('zh-CN') : '—'
}

function statusLabel(teacher: CourseTeacherView): string {
  return teacher.status === 'active' ? '在组' : '已移出'
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const [list, detail] = await Promise.all([
      listTeachers(courseId, includeHistory.value),
      getCourse(courseId),
    ])
    teachers.value = list
    course.value = detail
    activeCount.value = list.filter((teacher) => teacher.status === 'active').length
  } catch (error) {
    errorMessage.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '老师组加载失败'
  } finally {
    loading.value = false
  }
}

async function loadCandidates(): Promise<void> {
  if (!course.value) {
    return
  }
  candidateLoading.value = true
  candidateError.value = ''
  try {
    candidates.value = await listTeacherCandidates(course.value.majors.map((major) => major.id))
  } catch (error) {
    candidateError.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '教师候选加载失败'
  } finally {
    candidateLoading.value = false
  }
}

function openTeacherPicker(): void {
  candidateQuery.value = ''
  selectedCandidate.value = null
  teacherPickerVisible.value = true
  void loadCandidates()
}

function chooseCandidate(candidate: TeacherBrief): void {
  selectedCandidate.value = candidate
}

async function add(): Promise<void> {
  const candidate = selectedCandidate.value
  if (!candidate) {
    ElMessage.warning('请从列表中选择教师')
    return
  }
  adding.value = true
  try {
    await addTeacher(courseId, candidate.account_id)
    ElMessage.success(`已将「${candidate.username}」加入老师组`)
    teacherPickerVisible.value = false
    selectedCandidate.value = null
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '添加教师失败')
  } finally {
    adding.value = false
  }
}

function openRemove(teacher: CourseTeacherView): void {
  removeTarget.value = teacher
}

async function confirmRemove(): Promise<void> {
  const target = removeTarget.value
  if (!target) {
    return
  }
  removing.value = true
  try {
    await removeTeacher(courseId, target.account_id)
    ElMessage.success('已移出老师组')
    removeTarget.value = null
    await load()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '移出教师失败')
  } finally {
    removing.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="course-back">
      <router-link to="/courses"><AppIcon name="arrow-left" />课程</router-link>
      <span class="breadcrumb__sep">/</span>
      <span>老师组</span>
    </div>

    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">COURSE TEACHERS / 老师组</p>
        <h1 class="page-title">老师组</h1>
        <p class="page-lead">课程老师组平权；任何在组教师或本校管理员可增删，至少保留一名有效教师。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="router.push(`/courses/${courseId}`)">
          <AppIcon name="arrow-left" />返回课程
        </button>
      </div>
    </header>

    <div class="teacher-members-layout">
      <div class="teacher-members-main">
        <div class="card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">老师组成员</h2>
              <p class="card-sub">{{ activeCount }} 名在组教师 · 组内平权</p>
            </div>
            <span class="badge badge--success">{{ activeCount }} 名</span>
          </div>
          <div class="teacher-members-toolbar">
            <button type="button" class="btn btn--primary btn--sm" @click="openTeacherPicker">
              <AppIcon name="plus" />添加教师
            </button>
            <label class="check-row teacher-history-toggle">
              <input v-model="includeHistory" type="checkbox" hidden @change="load">
              <span class="check-box"><AppIcon name="check" /></span>
              <span>含历史成员</span>
            </label>
            <span class="field-hint">按姓名搜索本校同专业教师，点击列表引用</span>
          </div>

          <ErrorState v-if="errorMessage" title="老师组加载失败" :message="errorMessage" @retry="load" />
          <LoadingState v-else-if="loading" text="正在加载老师组…" inline />
          <div v-else class="table-wrap">
            <table class="table">
              <thead>
                <tr><th>教师</th><th>状态</th><th>加入时间</th><th>移出时间</th><th class="actions">操作</th></tr>
              </thead>
              <tbody>
                <tr v-for="teacher in teachers" :key="teacher.account_id">
                  <td>
                    <div class="student-cell">
                      <span class="avatar avatar--sm avatar--gold">{{ (teacher.username || '师').slice(0, 1) }}</span>
                      <div class="student-cell__main">
                        <strong>{{ teacher.username || '教师' }}</strong>
                        <span>课程老师组</span>
                      </div>
                    </div>
                  </td>
                  <td>
                    <span class="badge" :class="teacher.status === 'active' ? 'badge--success' : 'badge--outline'">
                      {{ statusLabel(teacher) }}
                    </span>
                  </td>
                  <td class="xs faint">{{ formatDate(teacher.joined_at) }}</td>
                  <td class="xs faint">{{ formatDate(teacher.left_at) }}</td>
                  <td class="actions">
                    <button
                      v-if="teacher.status === 'active'"
                      type="button"
                      class="btn btn--ghost btn--xs action-danger"
                      @click="openRemove(teacher)"
                    >
                      移出
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <div class="alert alert--note">
          <AppIcon name="info" />
          <div><span>老师组可创建任务、评分与查看统计；管理员不参与课程任务与评测。</span></div>
        </div>
      </div>

      <aside class="side-stack">
        <section class="aside-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">老师组说明</h2>
            </div>
          </div>
          <div class="card-body teacher-side-tips">
            <span>· 老师组内权限平权，任何在组教师均可管理课程。</span>
            <span>· 至少保留一名有效教师；移出后保留历史记录。</span>
            <span>· 课程任务、评分与统计入口仅对老师组开放。</span>
          </div>
        </section>
      </aside>
    </div>

    <AppModal
      :model-value="removeTarget !== null"
      title="移出老师组"
      subtitle="移出后保留历史记录"
      @update:model-value="removeTarget = null"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>确认将「<strong>{{ removeTarget?.username || removeTarget?.account_id }}</strong>」移出老师组？移出后该教师不能再管理本课程。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="removeTarget = null">取消</button>
        <button type="button" class="btn btn--danger-solid" :disabled="removing" @click="confirmRemove">
          {{ removing ? '移出中…' : '移出教师' }}
        </button>
      </template>
    </AppModal>

    <AppModal
      v-model="teacherPickerVisible"
      title="添加教师"
      subtitle="按姓名搜索本校同专业教师；点击列表引用"
      wide
    >
      <label class="input-affix teacher-picker-search">
        <AppIcon name="search" />
        <input
          v-model="candidateQuery"
          class="input"
          type="search"
          placeholder="搜索教师姓名"
          aria-label="搜索教师姓名"
        >
      </label>
      <LoadingState v-if="candidateLoading" text="正在加载教师候选…" inline />
      <ErrorState v-else-if="candidateError" title="教师候选加载失败" :message="candidateError" @retry="loadCandidates" />
      <EmptyState
        v-else-if="filteredCandidates.length === 0"
        :description="candidateQuery ? '没有匹配的教师；请调整搜索词' : '没有可添加的教师；本校同专业教师已在老师组'"
        icon="users"
      />
      <div v-else class="teacher-picker-list" role="listbox" aria-label="教师候选">
        <button
          v-for="candidate in filteredCandidates"
          :key="candidate.account_id"
          type="button"
          class="teacher-pick"
          :class="{ 'is-selected': selectedCandidate?.account_id === candidate.account_id }"
          role="option"
          :aria-selected="selectedCandidate?.account_id === candidate.account_id"
          @click="chooseCandidate(candidate)"
        >
          <span class="avatar avatar--sm avatar--gold">{{ candidate.username.slice(0, 1) }}</span>
          <span class="teacher-pick__main">
            <strong>{{ candidate.username }}</strong>
            <span>本校同专业教师</span>
          </span>
          <span class="radio-dot" aria-hidden="true"></span>
        </button>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="teacherPickerVisible = false">取消</button>
        <button type="button" class="btn btn--primary" :disabled="!selectedCandidate || adding" @click="add">
          {{ adding ? '添加中…' : '加入老师组' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/course-detail.css"></style>

<style scoped>
.teacher-members-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 24px;
  align-items: start;
}

.teacher-members-main {
  display: grid;
  gap: 16px;
}

.teacher-members-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 16px 18px 0;
}

.teacher-members-toolbar .input-affix {
  flex: 1;
  max-width: 360px;
}

.teacher-history-toggle {
  white-space: nowrap;
}

.teacher-side-tips {
  display: grid;
  gap: 8px;
  color: var(--text-3);
  font-size: 10px;
  line-height: 1.6;
}

.side-stack {
  display: grid;
  gap: 14px;
}

.student-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.student-cell__main {
  display: grid;
  gap: 1px;
}

.student-cell__main strong {
  color: var(--text);
  font-size: 11px;
  font-weight: 600;
}

.student-cell__main span {
  color: var(--text-3);
  font-size: 8px;
}

.action-danger {
  color: var(--danger) !important;
}

.teacher-picker-search {
  display: block;
  margin-bottom: 12px;
}

.teacher-picker-list {
  display: grid;
  gap: 6px;
  max-height: 360px;
  overflow-y: auto;
}

.teacher-pick {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--surface);
  color: var(--text);
  text-align: left;
}

.teacher-pick:hover {
  border-color: var(--brand);
  background: var(--brand-wash);
}

.teacher-pick.is-selected {
  border-color: var(--brand);
  background: var(--brand-wash);
  box-shadow: inset 0 0 0 1px var(--brand);
}

.teacher-pick__main {
  display: grid;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.teacher-pick__main strong {
  font-size: 11.5px;
  font-weight: 600;
}

.teacher-pick__main span {
  color: var(--text-3);
  font-size: 9px;
}

.teacher-pick .radio-dot {
  display: inline-grid;
  width: 16px;
  height: 16px;
  place-items: center;
  border: 1px solid var(--line-strong);
  border-radius: 50%;
}

.teacher-pick.is-selected .radio-dot {
  border-color: var(--brand);
}

.teacher-pick.is-selected .radio-dot::after {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--brand);
  content: "";
}

@media (max-width: 1180px) {
  .teacher-members-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
