<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import { createCourse, listTeacherCandidates } from '../../api/courses'
import type { TeacherBrief } from '../../api/courses'
import { listPublicMajors, me } from '../../api/auth'
import type { AccountView, MajorView } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'
import { ApiError } from '../../types/api'

/**
 * Independent course-create page (03 §4.7, 09 §4.1), laid out from
 * `teacher-course-create.html`.
 *
 * The backend `POST /courses` contract accepts name, code, description, major
 * scope, teacher group and optional end date; the creator is inserted into
 * `course_teachers` as the first active teacher.
 */

const router = useRouter()
const auth = useAuthStore()

const form = reactive({
  name: '',
  code: '',
  description: '',
  majorIds: [] as string[],
  teacherIds: [] as string[],
  endAt: '',
})

const account = ref<AccountView | null>(null)
const majors = ref<MajorView[]>([])
const teacherCandidates = ref<TeacherBrief[]>([])
const selectedTeacherId = ref('')
const loadingCandidates = ref(false)
const candidateError = ref('')
const loadingMajors = ref(false)
const majorsError = ref('')
const submitting = ref(false)
const errorMessage = ref('')
const fieldErrors = ref<string[]>([])
const confirmVisible = ref(false)

const selectedMajors = computed(() =>
  majors.value.filter((major) => form.majorIds.includes(major.id)),
)

const availableTeachers = computed(() =>
  teacherCandidates.value.filter(
    (teacher) =>
      teacher.account_id !== account.value?.account_id &&
      !form.teacherIds.includes(teacher.account_id),
  ),
)

const selectedTeachers = computed(() =>
  teacherCandidates.value.filter((teacher) => form.teacherIds.includes(teacher.account_id)),
)

const canSubmit = computed(() => form.name.trim().length > 0 && form.majorIds.length > 0)

function majorNames(): string {
  return selectedMajors.value.map((major) => major.name).join('、') || '未选择'
}

function teacherNames(): string {
  const names = [account.value?.username ?? '当前教师']
  for (const teacher of selectedTeachers.value) {
    if (teacher.username) {
      names.push(teacher.username)
    }
  }
  return names.join('、')
}

function toggleMajor(id: string): void {
  const index = form.majorIds.indexOf(id)
  if (index >= 0) {
    form.majorIds.splice(index, 1)
  } else {
    form.majorIds.push(id)
  }
}

async function loadTeacherCandidates(): Promise<void> {
  if (form.majorIds.length === 0) {
    teacherCandidates.value = []
    form.teacherIds = []
    selectedTeacherId.value = ''
    return
  }
  loadingCandidates.value = true
  candidateError.value = ''
  try {
    teacherCandidates.value = await listTeacherCandidates(form.majorIds)
    const allowed = new Set(teacherCandidates.value.map((teacher) => teacher.account_id))
    form.teacherIds = form.teacherIds.filter((id) => allowed.has(id))
  } catch (error) {
    candidateError.value = error instanceof ApiError
      ? `教师候选加载失败：${error.message}`
      : '教师候选加载失败'
    teacherCandidates.value = []
    form.teacherIds = []
  } finally {
    loadingCandidates.value = false
  }
}

watch(
  () => [...form.majorIds],
  () => {
    void loadTeacherCandidates()
  },
)

function addTeacher(): void {
  if (!selectedTeacherId.value) {
    return
  }
  if (!form.teacherIds.includes(selectedTeacherId.value)) {
    form.teacherIds.push(selectedTeacherId.value)
  }
  selectedTeacherId.value = ''
}

function removeTeacher(id: string): void {
  form.teacherIds = form.teacherIds.filter((teacherId) => teacherId !== id)
}

function formatEndAt(): string {
  return form.endAt || '不设置'
}

function validate(): boolean {
  fieldErrors.value = []
  if (!form.name.trim()) {
    fieldErrors.value.push('请填写课程名称')
  }
  if (form.majorIds.length === 0) {
    fieldErrors.value.push('请至少选择一个专业')
  }
  if (form.endAt && new Date(`${form.endAt}T23:59:59`).getTime() <= Date.now()) {
    fieldErrors.value.push('课程结束时间必须晚于当前时间')
  }
  return fieldErrors.value.length === 0
}

function openConfirm(): void {
  errorMessage.value = ''
  if (!validate()) {
    return
  }
  confirmVisible.value = true
}

async function loadMajors(): Promise<void> {
  if (!auth.schoolId) {
    majorsError.value = '当前账号缺少学校信息，无法加载专业列表'
    return
  }
  loadingMajors.value = true
  majorsError.value = ''
  try {
    // 建课专业范围以后端校验口径为准：只允许创建者本人已配置且启用的专业。
    // `/auth/me` 的 teacher.majors 与 M2 `validateMajorsForCreate` 同源，
    // 不能用全校专业列表，否则教师会选到必然报「超出本人专业范围」的专业。
    const [allMajors, current] = await Promise.all([
      listPublicMajors(auth.schoolId),
      me(),
    ])
    account.value = current
    if (!current.teacher) {
      majors.value = []
      majorsError.value = '只有教师账号可以创建课程'
      return
    }
    const allowed = new Set(current.teacher.majors.map((major) => major.id))
    majors.value = allMajors.filter((major) => allowed.has(major.id))
    if (majors.value.length === 0) {
      majorsError.value = '当前账号还没有配置可创建课程的专业，请联系管理员在教师管理中设置'
    }
  } catch (error) {
    majorsError.value = error instanceof ApiError
      ? `专业列表加载失败：${error.message}`
      : '专业列表加载失败'
  } finally {
    loadingMajors.value = false
  }
}

async function submit(): Promise<void> {
  errorMessage.value = ''
  if (!validate()) {
    confirmVisible.value = false
    return
  }
  submitting.value = true
  try {
    const created = await createCourse({
      name: form.name.trim(),
      code: form.code.trim() || null,
      description: form.description.trim() || null,
      major_ids: [...form.majorIds],
      teacher_ids: [...form.teacherIds],
      end_at: form.endAt ? new Date(`${form.endAt}T23:59:59`).toISOString() : null,
    })
    ElMessage.success('课程已创建，已进入课程详情')
    await router.push(`/courses/${created.id}`)
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '创建课程失败，请稍后重试'
  } finally {
    submitting.value = false
    confirmVisible.value = false
  }
}

onMounted(loadMajors)
</script>

<template>
  <div class="page page--form">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">CREATE COURSE / 创建课程</p>
        <h1 class="page-title">创建学生课程</h1>
        <p class="page-lead">为在课学生创建课程，设置专业范围、老师组与结束日期。创建后课程立即启用，学生可在课程列表中看到并加入。</p>
      </div>
      <div class="head-actions">
        <router-link to="/courses" class="btn btn--secondary">
          <AppIcon name="arrow-left" />返回课程
        </router-link>
        <button type="button" class="btn btn--primary" :disabled="!canSubmit || submitting" @click="openConfirm">
          <AppIcon name="check" />创建课程
        </button>
      </div>
    </header>

    <div v-if="errorMessage" class="alert alert--danger create-alert" role="alert">
      <AppIcon name="alert-triangle" />
      <div>
        <div class="alert__title">{{ errorMessage }}</div>
        <ul v-if="fieldErrors.length" class="field-errors">
          <li v-for="item in fieldErrors" :key="item">{{ item }}</li>
        </ul>
      </div>
    </div>

    <div class="create-layout">
      <div class="create-main">
        <section class="form-card">
          <div class="form-card__head">
            <span class="form-card__num">01</span>
            <div><h2>基本信息</h2><p>课程名称、代码与简介；创建后可继续维护课程信息。</p></div>
          </div>
          <div class="form-card__body">
            <div class="form-grid">
              <label class="field span-2">
                <span class="label">课程名称 <span class="req">*</span></span>
                <input v-model="form.name" class="input" maxlength="150" placeholder="例如：2026 级语文教学论">
              </label>
              <label class="field">
                <span class="label">课程代码</span>
                <input v-model="form.code" class="input" maxlength="50" placeholder="例如：CHN-2026-01（可选）">
                <span class="field-hint">编码在本校范围内唯一；留空表示不设置。</span>
              </label>
              <label class="field">
                <span class="label">学期</span>
                <input class="input" :value="`${new Date().getFullYear()} 秋季学期`" disabled>
              </label>
              <label class="field span-2">
                <span class="label">课程简介</span>
                <textarea v-model="form.description" class="textarea" rows="4" maxlength="500" placeholder="面向学生展示的课程说明（可选）"></textarea>
                <span class="field-hint">会在课程详情页向学生展示，最多 500 字。</span>
              </label>
            </div>
          </div>
        </section>

        <section class="form-card">
          <div class="form-card__head">
            <span class="form-card__num">02</span>
            <div><h2>学生范围</h2><p>选择课程面向的专业与结课日期；专业范围用于课程分类与教师校验，学生可跨专业加入。</p></div>
          </div>
          <div class="form-card__body">
            <span class="label">专业范围 <span class="req">*</span></span>
            <div v-if="majors.length" class="chip-select">
              <button
                v-for="major in majors"
                :key="major.id"
                type="button"
                class="select-chip"
                :class="{ 'is-selected': form.majorIds.includes(major.id) }"
                @click="toggleMajor(major.id)"
              >
                <AppIcon :name="form.majorIds.includes(major.id) ? 'check' : 'plus'" />{{ major.name }}
              </button>
            </div>
            <p v-else class="field-hint">{{ loadingMajors ? '正在加载专业…' : '暂无可选专业。' }}</p>
            <p class="field-hint create-field-note">至少选择一个专业；停用专业不可选。专业范围仅用于课程分类与教师校验，学生可跨专业加入。</p>
            <div class="form-grid create-date-grid">
              <label class="field">
                <span class="label">结束日期</span>
                <input v-model="form.endAt" class="input" type="date">
                <span class="field-hint">结束时间用于停止加入、加人与新建任务；留空长期有效。</span>
              </label>
              <label class="field">
                <span class="label">学生加入方式</span>
                <select class="select" aria-label="学生加入方式" disabled>
                  <option>学生可自行加入</option>
                </select>
              </label>
            </div>
            <div v-if="majorsError" class="alert alert--warning create-alert">
              <AppIcon name="alert-triangle" /><span>{{ majorsError }}</span>
            </div>
          </div>
        </section>

        <section class="form-card">
          <div class="form-card__head">
            <span class="form-card__num">03</span>
            <div><h2>老师组</h2><p>课程创建者默认为 owner；可添加本专业教师共同管理课程。</p></div>
          </div>
          <div class="form-card__body">
            <div class="teacher-list">
              <div class="teacher-row">
                <span class="avatar avatar--sm avatar--gold">{{ (account?.username ?? '创').slice(0, 1) }}</span>
                <div class="teacher-row__main">
                  <strong>{{ account?.username ?? '当前教师' }}</strong>
                  <span>课程创建者 · owner</span>
                </div>
                <span class="badge badge--success">owner</span>
              </div>
              <div v-for="teacher in selectedTeachers" :key="teacher.account_id" class="teacher-row">
                <span class="avatar avatar--sm avatar--cinnabar">{{ (teacher.username || '师').slice(0, 1) }}</span>
                <div class="teacher-row__main">
                  <strong>{{ teacher.username || teacher.account_id }}</strong>
                  <span>可管理课程与评分</span>
                </div>
                <button type="button" class="btn btn--ghost btn--xs" @click="removeTeacher(teacher.account_id)">移除</button>
              </div>
            </div>
            <div class="teacher-add-row">
              <select v-model="selectedTeacherId" class="select" :disabled="form.majorIds.length === 0 || loadingCandidates">
                <option value="">
                  {{ form.majorIds.length === 0 ? '先选择专业范围' : loadingCandidates ? '正在加载教师…' : '选择同专业教师（可选）' }}
                </option>
                <option v-for="teacher in availableTeachers" :key="teacher.account_id" :value="teacher.account_id">
                  {{ teacher.username || teacher.account_id }}
                </option>
              </select>
              <button type="button" class="btn btn--secondary btn--sm" :disabled="!selectedTeacherId" @click="addTeacher">
                <AppIcon name="plus" />添加
              </button>
            </div>
            <p class="field-hint create-field-note">老师组平权；创建后仍可在课程详情继续增删。</p>
            <div v-if="candidateError" class="alert alert--warning create-alert">
              <AppIcon name="alert-triangle" /><span>{{ candidateError }}</span>
            </div>
          </div>
        </section>

        <section class="form-card">
          <div class="form-card__head">
            <span class="form-card__num">04</span>
            <div><h2>课程预览</h2><p>创建后学生看到的课程封面与摘要。</p></div>
          </div>
          <div class="form-card__body">
            <div class="course-cover-preview">
              <span>{{ form.code.trim() || 'COURSE' }} · {{ new Date().getFullYear() }} 秋季学期</span>
              <h3>{{ form.name.trim() || '未命名课程' }}</h3>
              <p>{{ majorNames() }} · {{ teacherNames() }}</p>
            </div>
          </div>
        </section>
      </div>

      <aside>
        <section class="summary-card">
          <div class="summary-card__head">
            <p class="eyebrow eyebrow--plain">COURSE SUMMARY</p>
            <h2>课程摘要</h2>
            <p>创建后立即启用</p>
          </div>
          <dl class="summary-list">
            <div class="summary-row"><dt>课程名称</dt><dd>{{ form.name.trim() || '未填写' }}</dd></div>
            <div class="summary-row"><dt>课程代码</dt><dd>{{ form.code.trim() || '不设置' }}</dd></div>
            <div class="summary-row"><dt>专业范围</dt><dd>{{ majorNames() }}</dd></div>
            <div class="summary-row"><dt>老师组</dt><dd>{{ teacherNames() }}</dd></div>
            <div class="summary-row"><dt>结束日期</dt><dd>{{ formatEndAt() }}</dd></div>
            <div class="summary-row"><dt>学生加入</dt><dd>学生可自行加入</dd></div>
          </dl>
          <div class="summary-card__foot">
            <button type="button" class="btn btn--primary btn--block" :disabled="!canSubmit || submitting" @click="openConfirm">
              <AppIcon name="check" />创建课程
            </button>
            <router-link to="/courses" class="btn btn--ghost btn--block btn--sm summary-cancel">
              取消
            </router-link>
            <p>创建后可在课程详情继续维护老师组、学生与任务。</p>
          </div>
        </section>
      </aside>
    </div>

    <AppModal v-model="confirmVisible" title="创建课程？" subtitle="创建后立即启用，学生可在课程列表中看到。">
      <div class="create-confirm-list">
        <div class="check-item"><AppIcon name="check-circle" /><span>课程名称：{{ form.name.trim() }}</span></div>
        <div class="check-item"><AppIcon name="check-circle" /><span>专业范围 {{ form.majorIds.length }} 个</span></div>
        <div class="check-item"><AppIcon name="check-circle" /><span>老师组 {{ form.teacherIds.length + 1 }} 人</span></div>
        <div class="check-item"><AppIcon name="check-circle" /><span>结束日期 {{ formatEndAt() }}</span></div>
      </div>
      <div class="alert alert--note create-confirm-note">
        <AppIcon name="info" />
        <div><span>创建后学生即可加入；如果需要限制加入，可由教师在学生管理中控制名单。</span></div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="confirmVisible = false">返回修改</button>
        <button type="button" class="btn btn--primary" :disabled="submitting" @click="submit">
          <AppIcon name="check" />{{ submitting ? '创建中…' : '确认创建' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/teacher-course-create.css"></style>

<style scoped>
.create-alert {
  margin: 12px 0;
}

.create-field-note {
  margin-top: 6px;
}

.create-date-grid {
  margin-top: 18px;
}

.summary-cancel {
  margin-top: 7px;
}

.field-errors {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 11px;
}

.create-confirm-list {
  display: grid;
  gap: 8px;
}

.create-confirm-note {
  margin-top: 16px;
}
</style>
