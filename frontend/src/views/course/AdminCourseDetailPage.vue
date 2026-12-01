<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  archiveCourse,
  getCourse,
  listCourseAuditLogs,
  listStudents,
  listTeachers,
  restoreCourse,
  updateCourse,
} from '../../api/courses'
import type {
  CourseAuditLogView,
  CourseDetailView,
  CourseStudentView,
  CourseTeacherView,
} from '../../api/courses'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'

/**
 * Admin course detail (03 §4.7, 09 §4.1), laid out from
 * `admin-course-detail.html`.
 *
 * Admin sees overview / students / teachers only. Tasks, grading, reports and
 * stats stay out of this page; member management links go to the shared course
 * member pages, which the backend authorizes for same-school admins.
 */

const route = useRoute()
const router = useRouter()

const courseId = computed(() => String(route.params.courseId ?? ''))
const course = ref<CourseDetailView | null>(null)
const students = ref<CourseStudentView[]>([])
const teachers = ref<CourseTeacherView[]>([])
const auditLogs = ref<CourseAuditLogView[]>([])
const auditLoading = ref(false)
const auditError = ref('')
const studentTotal = ref(0)
const studentPage = ref(1)
const studentSize = ref(20)
const loading = ref(true)
const membersLoading = ref(false)
const errorMessage = ref('')
const memberError = ref('')

const editVisible = ref(false)
const archiveVisible = ref(false)
const editForm = ref<{
  name: string
  code: string
  description: string
  endAt: string | null
}>({ name: '', code: '', description: '', endAt: null })
const saving = ref(false)
const archiving = ref(false)

const activeTeachers = computed(() => teachers.value.filter((teacher) => teacher.status === 'active'))
const archived = computed(() => course.value?.status === 'archived')

const JOIN_METHOD_LABELS: Record<CourseStudentView['join_method'], string> = {
  self: '自主加入',
  class: '按班级',
  account: '按账号',
  admin: '管理员添加',
}

const STUDENT_STATUS_LABELS: Record<CourseStudentView['status'], string> = {
  active: '在课',
  left: '已退出',
  removed: '已移出',
}

function statusLabel(value: CourseDetailView | null): string {
  if (!value) {
    return '—'
  }
  if (value.status === 'archived') {
    return '已归档'
  }
  return value.ended ? '已结束' : '启用中'
}

function statusBadge(value: CourseDetailView | null): string {
  if (!value || value.status === 'archived') {
    return 'badge badge--outline'
  }
  return value.ended ? 'badge badge--warning' : 'badge badge--success'
}

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
}

function formatShortDate(value: string | null): string {
  return value ? new Date(value).toLocaleDateString('zh-CN') : '—'
}

function openEdit(): void {
  if (!course.value) {
    return
  }
  editForm.value = {
    name: course.value.name,
    code: course.value.code ?? '',
    description: course.value.description ?? '',
    endAt: course.value.end_at ? new Date(course.value.end_at).toISOString().slice(0, 19) : null,
  }
  editVisible.value = true
}

async function saveEdit(): Promise<void> {
  if (!editForm.value.name.trim()) {
    ElMessage.error('课程名称不能为空')
    return
  }
  saving.value = true
  try {
    await updateCourse(courseId.value, {
      name: editForm.value.name.trim(),
      // Empty string clears the field; JSON null means "do not change".
      code: editForm.value.code.trim(),
      description: editForm.value.description.trim(),
      end_at: editForm.value.endAt ? new Date(editForm.value.endAt).toISOString() : null,
    })
    ElMessage.success('课程信息已更新')
    editVisible.value = false
    await loadCourse()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '课程更新失败')
  } finally {
    saving.value = false
  }
}

function openArchive(): void {
  archiveVisible.value = true
}

async function confirmArchive(): Promise<void> {
  if (!course.value) {
    return
  }
  const archivingNow = !archived.value
  archiving.value = true
  try {
    if (archivingNow) {
      await archiveCourse(courseId.value)
    } else {
      await restoreCourse(courseId.value)
    }
    ElMessage.success(archivingNow ? '课程已归档' : '课程已恢复')
    archiveVisible.value = false
    await loadCourse()
  } catch (error) {
    ElMessage.error(error instanceof ApiError ? error.message : '操作失败')
  } finally {
    archiving.value = false
  }
}

async function loadCourse(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    course.value = await getCourse(courseId.value)
  } catch (error) {
    errorMessage.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '课程加载失败'
  } finally {
    loading.value = false
  }
}

async function loadStudents(): Promise<void> {
  memberError.value = ''
  membersLoading.value = true
  try {
    const result = await listStudents(courseId.value, {
      includeHistory: true,
      page: studentPage.value,
      size: studentSize.value,
    })
    students.value = result.items
    studentTotal.value = result.total
  } catch (error) {
    memberError.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '学生名单加载失败'
  } finally {
    membersLoading.value = false
  }
}

async function loadTeachers(): Promise<void> {
  memberError.value = ''
  try {
    teachers.value = await listTeachers(courseId.value, true)
  } catch (error) {
    memberError.value = error instanceof ApiError ? `${error.message}（${error.code}）` : '老师组加载失败'
  }
}

async function loadAuditLogs(): Promise<void> {
  auditLoading.value = true
  auditError.value = ''
  try {
    auditLogs.value = await listCourseAuditLogs(courseId.value, 3)
  } catch (error) {
    auditError.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '元数据变更加载失败'
  } finally {
    auditLoading.value = false
  }
}

function changeStudentPage(next: number): void {
  studentPage.value = next
  void loadStudents()
}

function manageStudents(): void {
  void router.push(`/teacher/courses/${courseId.value}/students`)
}

function manageTeachers(): void {
  void router.push(`/courses/${courseId.value}/teachers`)
}

function avatarTone(index: number): string {
  return ['avatar--gold', 'avatar--cinnabar', 'avatar--blue', 'avatar--ink'][index % 4]
}

onMounted(async () => {
  await loadCourse()
  if (course.value) {
    await Promise.all([loadStudents(), loadTeachers(), loadAuditLogs()])
  }
})
</script>

<template>
  <div class="page">
    <ErrorState v-if="errorMessage" title="课程加载失败" :message="errorMessage" @retry="loadCourse" />
    <LoadingState v-else-if="loading" text="正在加载课程…" />

    <template v-else-if="course">
      <div class="course-back">
        <router-link to="/courses">
          <AppIcon name="arrow-left" />课程管理
        </router-link>
        <span class="breadcrumb__sep">/</span>
        <span>{{ course.name }}</span>
      </div>

      <section class="course-hero">
        <div class="course-hero__main">
          <p class="eyebrow">ADMIN / COURSE{{ course.code ? ` · ${course.code}` : '' }}</p>
          <h1>{{ course.name }}</h1>
          <p class="course-hero__lead">
            {{ course.majors.map((major) => major.name || major.id).join('、') || '未设置专业范围' }}
            · {{ course.description || '管理员只维护课程元数据，不进入任务、评分、统计与评测业务。' }}
          </p>
          <div class="course-hero__meta">
            <span class="chip"><AppIcon name="users" />{{ course.student_count }} 名学生</span>
            <span class="chip"><AppIcon name="podium" />{{ activeTeachers.length }} 名教师</span>
            <span class="chip"><AppIcon name="layers" />{{ course.majors.length }} 个专业</span>
            <span class="chip"><AppIcon name="check-circle" />{{ statusLabel(course) }}</span>
          </div>
        </div>
        <div class="course-hero__side">
          <span class="course-hero__watermark" aria-hidden="true">{{ course.name.slice(0, 1) }}</span>
          <div class="course-hero__actions">
            <button type="button" class="btn btn--secondary" @click="openEdit">
              <AppIcon name="edit" />编辑课程信息
            </button>
            <button type="button" class="btn btn--danger" @click="openArchive">
              <AppIcon name="archive" />{{ archived ? '恢复课程' : '归档课程' }}
            </button>
          </div>
        </div>
      </section>

      <div class="stat-strip admin-course-stat-strip">
        <div class="stat">
          <div class="stat__label">在课学生</div>
          <div class="stat__value">{{ course.student_count }}</div>
          <div class="stat__meta">课程学生总数</div>
        </div>
        <div class="stat">
          <div class="stat__label">老师组</div>
          <div class="stat__value">{{ activeTeachers.length }}</div>
          <div class="stat__meta">在组教师</div>
        </div>
        <div class="stat">
          <div class="stat__label">专业范围</div>
          <div class="stat__value">{{ course.majors.length }}</div>
          <div class="stat__meta">{{ course.majors.map((major) => major.name || major.id).join('、') || '未设置' }}</div>
        </div>
        <div class="stat">
          <div class="stat__label">课程状态</div>
          <div class="stat__value">{{ statusLabel(course) }}</div>
          <div class="stat__meta">{{ course.ended ? '已结束' : '活跃中' }}</div>
        </div>
      </div>

      <div class="detail-grid">
        <div class="detail-main">
          <section class="card" id="overview">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">课程概览</h2>
                <p class="card-sub">管理员可维护的课程元数据</p>
              </div>
              <span :class="statusBadge(course)">{{ statusLabel(course) }}</span>
            </div>
            <div class="card-body">
              <div class="fact-grid">
                <div class="fact"><span>课程名称</span><strong>{{ course.name }}</strong></div>
                <div class="fact"><span>课程代码</span><strong>{{ course.code || '—' }}</strong></div>
                <div class="fact"><span>专业范围</span><strong>{{ course.majors.map((major) => major.name || major.id).join('、') || '—' }}</strong></div>
                <div class="fact"><span>老师组</span><strong>{{ course.teachers.map((teacher) => teacher.username || teacher.account_id).join('、') || '—' }}</strong></div>
                <div class="fact"><span>结束日期</span><strong>{{ formatShortDate(course.end_at) }}</strong></div>
                <div class="fact"><span>创建人</span><strong>{{ course.created_by }}</strong></div>
                <div class="fact"><span>创建时间</span><strong>{{ formatDate(course.created_at) }}</strong></div>
                <div class="fact"><span>归档时间</span><strong>{{ formatDate(course.archived_at) }}</strong></div>
                <div class="fact"><span>课程简介</span><strong>{{ course.description || '—' }}</strong></div>
              </div>
              <div class="admin-note">
                <AppIcon name="info" />
                <span>管理员不参与任务发布、学生提交、评分与 AI 评测；归档只影响课程的活跃状态，历史录像与报告只读保留。</span>
              </div>
            </div>
          </section>

          <section class="card" id="students">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">学生概览</h2>
                <p class="card-sub">只读名单 · 添加 / 移出请进入学生管理页</p>
              </div>
              <button type="button" class="btn btn--secondary btn--sm" @click="manageStudents">管理学生</button>
            </div>
            <div v-if="memberError" class="alert alert--warning member-alert"><AppIcon name="alert-triangle" /><span>{{ memberError }}</span></div>
            <LoadingState v-else-if="membersLoading" text="正在加载学生名单…" inline />
            <EmptyState v-else-if="students.length === 0" description="暂无学生名单" icon="users" />
            <template v-else>
              <div class="table-wrap">
                <table class="table table--compact">
                  <thead><tr><th>学生</th><th>班级</th><th>加入方式</th><th>状态</th><th>加入时间</th></tr></thead>
                  <tbody>
                    <tr v-for="student in students" :key="student.account_id">
                      <td>
                        <div class="org-name">
                          <span class="org-name__mark">{{ (student.username || '?').slice(0, 1) }}</span>
                          <strong>{{ student.username || student.account_id }}</strong>
                        </div>
                      </td>
                      <td>{{ student.class_name ?? '—' }}</td>
                      <td>{{ JOIN_METHOD_LABELS[student.join_method] }}</td>
                      <td>
                        <span class="badge" :class="student.status === 'active' ? 'badge--success' : 'badge--outline'">
                          {{ STUDENT_STATUS_LABELS[student.status] }}
                        </span>
                      </td>
                      <td class="mono xs">{{ formatShortDate(student.joined_at) }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <div class="list-foot">
                <span class="list-foot__info">共 {{ studentTotal }} 名学生 · 显示 {{ students.length }}</span>
                <AppPagination
                  v-model:page="studentPage"
                  :page-size="studentSize"
                  :total="studentTotal"
                  label="课程学生分页"
                  @update:page="changeStudentPage"
                />
              </div>
            </template>
          </section>

          <section class="card" id="teachers">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">老师组</h2>
                <p class="card-sub">平权老师组；添加 / 移出请进入老师组页面</p>
              </div>
              <button type="button" class="btn btn--secondary btn--sm" @click="manageTeachers">管理老师组</button>
            </div>
            <div v-if="memberError" class="alert alert--warning member-alert"><AppIcon name="alert-triangle" /><span>{{ memberError }}</span></div>
            <EmptyState v-else-if="teachers.length === 0" description="暂无老师组成员" icon="podium" />
            <div v-else class="card-body teacher-mini-list">
              <div v-for="(teacher, index) in teachers" :key="teacher.account_id" class="teacher-mini">
                <span class="avatar avatar--sm" :class="avatarTone(index)">{{ (teacher.username || '?').slice(0, 1) }}</span>
                <div class="teacher-mini__main">
                  <strong>{{ teacher.username || teacher.account_id }}</strong>
                  <span>{{ teacher.status === 'active' ? '在组教师' : '已移出' }} · 加入于 {{ formatShortDate(teacher.joined_at) }}</span>
                </div>
                <span class="badge" :class="teacher.status === 'active' ? 'badge--success' : 'badge--outline'">
                  {{ teacher.status === 'active' ? '在组' : '已移出' }}
                </span>
              </div>
            </div>
          </section>
        </div>

        <aside class="detail-aside">
          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">课程状态</h2>
                <p class="card-sub">归档后只读</p>
              </div>
              <span :class="statusBadge(course)">{{ statusLabel(course) }}</span>
            </div>
            <div class="card-body">
              <div class="course-info">
                <div class="course-info__row"><dt>当前状态</dt><dd>{{ statusLabel(course) }}</dd></div>
                <div class="course-info__row"><dt>归档状态</dt><dd>{{ archived ? '已归档' : '未归档' }}</dd></div>
                <div class="course-info__row"><dt>学生可见</dt><dd>{{ archived ? '否' : '是' }}</dd></div>
                <div class="course-info__row"><dt>结束日期</dt><dd>{{ formatShortDate(course.end_at) }}</dd></div>
              </div>
              <button type="button" class="btn btn--danger btn--block btn--sm archive-button" @click="openArchive">
                <AppIcon name="archive" />{{ archived ? '恢复课程' : '归档课程' }}
              </button>
            </div>
          </section>

          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">元数据变更</h2>
                <p class="card-sub">最近 3 条</p>
              </div>
            </div>
            <div class="card-body side-tight">
              <LoadingState v-if="auditLoading" text="正在加载变更记录…" inline />
              <div v-else-if="auditError" class="field-hint">{{ auditError }}</div>
              <EmptyState v-else-if="auditLogs.length === 0" description="暂无变更记录。" icon="refresh" />
              <div v-else class="log-list">
                <div v-for="log in auditLogs" :key="log.log_id" class="log-item">
                  <span class="log-item__dot"></span>
                  <div class="log-item__main">
                    <strong>{{ log.summary }}</strong>
                    <span>{{ log.actor_username || log.actor_account_id }} · {{ formatDate(log.created_at) }}</span>
                  </div>
                </div>
              </div>
            </div>
          </section>

          <section class="side-card">
            <div class="card-head">
              <div class="card-head__main"><h2 class="card-title">管理员边界</h2></div>
            </div>
            <div class="card-body">
              <div class="admin-boundary">
                <span>· 只维护课程名称、代码、简介、专业范围与结束日期。</span>
                <span>· 不进入任务、评分、报告与统计；不查看学生成绩明细。</span>
                <span>· 归档后课程退出活跃列表，历史数据只读保留。</span>
              </div>
            </div>
          </section>
        </aside>
      </div>
    </template>

    <AppModal v-model="editVisible" title="编辑课程信息" subtitle="只修改元数据；任务、评分与评测不在管理员范围">
      <div class="form-grid">
        <label class="field span-2">
          <span class="label">课程名称 <span class="req">*</span></span>
          <input v-model="editForm.name" class="input" maxlength="150" placeholder="课程名称">
        </label>
        <label class="field">
          <span class="label">课程代码</span>
          <input v-model="editForm.code" class="input" maxlength="50" placeholder="留空表示不设置">
        </label>
        <label class="field">
          <span class="label">结束日期</span>
          <input v-model="editForm.endAt" class="input" type="datetime-local">
        </label>
        <label class="field span-2">
          <span class="label">课程简介</span>
          <textarea v-model="editForm.description" class="textarea" maxlength="500" rows="3" placeholder="课程简介"></textarea>
        </label>
      </div>
      <div class="alert alert--info course-edit-note">
        <AppIcon name="info" />
        <div>修改课程名称与结束日期会影响学生 / 教师列表展示；历史任务与报告不变。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="editVisible = false">取消</button>
        <button type="button" class="btn btn--primary" :disabled="saving" @click="saveEdit">
          <AppIcon name="check" />{{ saving ? '保存中…' : '保存修改' }}
        </button>
      </template>
    </AppModal>

    <AppModal
      v-model="archiveVisible"
      :title="archived ? '恢复课程' : '归档课程'"
      subtitle="课程退出活跃列表，历史数据只读保留"
    >
      <div class="alert" :class="archived ? 'alert--info' : 'alert--danger'">
        <AppIcon name="alert-triangle" />
        <div v-if="archived">恢复「{{ course?.name }}」后，课程重新进入活跃列表；已结束的课程仍按结束状态只读。</div>
        <div v-else>归档「{{ course?.name }}」后，学生与教师不能再进入课程发起新任务；历史任务、录像、报告与评分只读保留。归档需要二次确认。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="archiveVisible = false">取消</button>
        <button
          type="button"
          class="btn"
          :class="archived ? 'btn--primary' : 'btn--danger-solid'"
          :disabled="archiving"
          @click="confirmArchive"
        >
          {{ archiving ? '处理中…' : archived ? '确认恢复' : '确认归档' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/admin-course-detail.css"></style>

<style scoped>
.admin-course-stat-strip {
  margin-bottom: 22px;
}

.member-alert {
  margin: 12px 18px;
}

.teacher-mini-list {
  padding-top: 6px;
  padding-bottom: 6px;
}

.archive-button {
  margin-top: 11px;
}

.side-tight {
  padding-top: 6px;
  padding-bottom: 8px;
}

.admin-boundary {
  display: grid;
  gap: 7px;
  color: var(--text-3);
  font-size: 9.5px;
  line-height: 1.6;
}

.course-edit-note {
  margin-top: 14px;
}

.fact strong {
  overflow-wrap: anywhere;
}
</style>
