<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  listGrades,
  listPublicClasses,
  listPublicMajors,
  listSchools,
  register,
  setToken,
} from '../../api/auth'
import type { AccountType, ClassView, MajorView, SchoolView } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'
import AppIcon from '../../components/common/AppIcon.vue'

/**
 * 注册页（03 §3.1 / 03 §3.9 /register）。
 *
 * The prototype merges the former two steps into one dossier: identity and
 * organisation first, account credentials last. Account type is still fixed at
 * submit time and cannot be changed later.
 */
const router = useRouter()

const accountType = ref<AccountType>('student')
const confirmed = ref(false)
const submitting = ref(false)
const showPassword = ref(false)
const showConfirmPassword = ref(false)

const schools = ref<SchoolView[]>([])
const majors = ref<MajorView[]>([])
const grades = ref<string[]>([])
const classes = ref<ClassView[]>([])

const form = reactive({
  username: '',
  password: '',
  confirmPassword: '',
  email: '',
  schoolId: '',
  majorId: '',
  grade: '',
  classId: '',
  majorIds: [] as string[],
})

const ACCOUNT_TYPES = [
  { key: 'student', title: '学生', icon: 'graduation', desc: '参加课程、试讲任务与训练，查看自己的报告。' },
  { key: 'teacher', title: '教师', icon: 'podium', desc: '创建课程与任务、管理题库、评分与统计。' },
  { key: 'admin', title: '学校管理员', icon: 'shield', desc: '创建学校、维护本校组织与教师权限。' },
] as const

const typeLabel = computed(() => {
  switch (accountType.value) {
    case 'student':
      return '学生'
    case 'teacher':
      return '教师'
    case 'admin':
      return '学校管理员'
    default:
      return ''
  }
})

const selectedSchoolName = computed(
  () => schools.value.find((school) => school.school_id === form.schoolId)?.name ?? '待选择',
)
const selectedMajorName = computed(() => {
  if (accountType.value === 'teacher') {
    return (
      form.majorIds
        .map((id) => majors.value.find((major) => major.id === id)?.name)
        .filter(Boolean)
        .join('、') || '待选择'
    )
  }
  return majors.value.find((major) => major.id === form.majorId)?.name ?? '待选择'
})
const selectedClassName = computed(
  () => classes.value.find((item) => item.id === form.classId)?.name ?? '待选择',
)

function chooseType(type: AccountType): void {
  accountType.value = type
}

function toggleMajor(id: string): void {
  const index = form.majorIds.indexOf(id)
  if (index >= 0) {
    form.majorIds.splice(index, 1)
  } else {
    form.majorIds.push(id)
  }
}

watch(
  () => form.schoolId,
  async (schoolId) => {
    form.majorId = ''
    form.grade = ''
    form.classId = ''
    form.majorIds = []
    majors.value = []
    grades.value = []
    classes.value = []
    if (!schoolId) {
      return
    }
    ;[majors.value, grades.value] = await Promise.all([
      listPublicMajors(schoolId),
      listGrades(schoolId),
    ])
  },
)

async function loadClasses(): Promise<void> {
  if (!form.schoolId || !form.majorId || !form.grade) {
    classes.value = []
    return
  }
  classes.value = await listPublicClasses(form.schoolId, form.majorId, form.grade)
  // 恰好一个班时自动选中；多个由学生自选；没有则不能提交（FR-M1-05）
  form.classId = classes.value.length === 1 ? classes.value[0].id : ''
}

watch(() => [form.majorId, form.grade], loadClasses)

async function submit(): Promise<void> {
  if (!form.username.trim()) {
    ElMessage.warning('请输入用户名（真实姓名）')
    return
  }
  if (form.password.length < 8 || form.password.length > 64) {
    ElMessage.warning('密码需为 8—64 位')
    return
  }
  if (form.password !== form.confirmPassword) {
    ElMessage.warning('两次输入的密码不一致')
    return
  }
  if (accountType.value !== 'admin' && !form.schoolId) {
    ElMessage.warning('请选择学校')
    return
  }
  if (accountType.value === 'student' && !form.classId) {
    ElMessage.warning('请选择班级')
    return
  }
  if (accountType.value === 'teacher' && form.majorIds.length === 0) {
    ElMessage.warning('请至少选择一个专业')
    return
  }
  if (!confirmed.value) {
    ElMessage.warning('请先确认账号类型不可变更并同意使用说明与隐私规则')
    return
  }

  submitting.value = true
  try {
    const result = await register({
      account_type: accountType.value,
      username: form.username.trim(),
      password: form.password,
      email: form.email.trim() || null,
      school_id: accountType.value === 'admin' ? null : form.schoolId,
      class_id: accountType.value === 'student' ? form.classId : null,
      major_ids: accountType.value === 'teacher' ? form.majorIds : [],
    })
    setToken(result.token)
    useAuthStore().syncFromToken()
    ElMessage.success('注册成功')
    if (accountType.value === 'admin') {
      void router.push('/admin/setup')
    } else if (accountType.value === 'student') {
      void router.push('/student')
    } else {
      void router.push('/courses')
    }
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '注册失败')
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  schools.value = await listSchools()
})
</script>

<template>
  <header class="register-top">
    <router-link to="/login" class="brand" aria-label="三尺讲台">
      <span class="seal seal--sm" aria-hidden="true">三</span>
      <span class="brand__text">
        <span class="brand__name">三尺讲台</span>
        <span class="brand__sub">TEACHING STUDIO</span>
      </span>
    </router-link>
    <div class="register-top__right">
      <span>已有账号？</span>
      <router-link to="/login">去登录</router-link>
    </div>
  </header>

  <main class="register-shell">
    <div>
      <header class="register-head">
        <p class="eyebrow">CREATE ACCOUNT</p>
        <h1>先选身份，再进课堂。</h1>
        <p>账号类型提交后不可变更；学生和教师需要绑定学校、专业与班级，学校管理员注册后进入建校流程。</p>
        <div class="step-indicator" aria-label="注册步骤">
          <span class="step-indicator__item is-active">
            <span class="step-indicator__num">1</span>身份与组织
          </span>
          <span class="step-indicator__line"></span>
          <span class="step-indicator__item">
            <span class="step-indicator__num">2</span>账号与密码
          </span>
          <span class="step-indicator__line"></span>
          <span class="step-indicator__item">
            <span class="step-indicator__num">3</span>完成
          </span>
        </div>
      </header>

      <form class="reg-card" @submit.prevent="submit">
        <section class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">01</span>
            <div>
              <h2>选择账号类型</h2>
              <p>学生 / 教师 / 学校管理员；注册后不可变更。</p>
            </div>
          </div>

          <div class="account-types" role="tablist" aria-label="账号类型">
            <button
              v-for="item in ACCOUNT_TYPES"
              :key="item.key"
              type="button"
              role="tab"
              class="type-card"
              :class="{ 'is-selected': accountType === item.key }"
              :aria-selected="accountType === item.key"
              @click="chooseType(item.key)"
            >
              <span class="type-card__check"><AppIcon name="check-circle" /></span>
              <span class="type-card__icon"><AppIcon :name="item.icon" /></span>
              <span class="type-card__title">{{ item.title }}</span>
              <span class="type-card__desc">{{ item.desc }}</span>
            </button>
          </div>
        </section>

        <section v-if="accountType === 'student'" class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">02</span>
            <div>
              <h2>学校与专业</h2>
              <p>班级必须属于所选学校 / 专业 / 年级。</p>
            </div>
          </div>
          <div class="field-grid">
            <label class="field span-2">
              <span class="label">学校 <span class="req">*</span></span>
              <select v-model="form.schoolId" class="select">
                <option value="">请选择学校</option>
                <option v-for="school in schools" :key="school.school_id" :value="school.school_id">
                  {{ school.name }}
                </option>
              </select>
            </label>
            <label class="field">
              <span class="label">年级 <span class="req">*</span></span>
              <select v-model="form.grade" class="select" :disabled="!form.schoolId">
                <option value="">请选择年级</option>
                <option v-for="grade in grades" :key="grade" :value="grade">{{ grade }}</option>
              </select>
            </label>
            <label class="field">
              <span class="label">专业 <span class="req">*</span></span>
              <select v-model="form.majorId" class="select" :disabled="!form.schoolId">
                <option value="">请选择专业</option>
                <option v-for="major in majors" :key="major.id" :value="major.id">{{ major.name }}</option>
              </select>
            </label>
            <div class="field span-2">
              <span class="label">班级 <span class="req">*</span></span>
              <div v-if="classes.length" class="major-chips">
                <button
                  v-for="item in classes"
                  :key="item.id"
                  type="button"
                  class="major-chip"
                  :class="{ 'is-active': form.classId === item.id }"
                  @click="form.classId = item.id"
                >
                  {{ item.name }}
                </button>
              </div>
              <span v-else class="field-hint">
                {{ form.majorId && form.grade ? '该专业年级暂无班级，请联系学校管理员。' : '先选择学校、年级与专业后加载班级。' }}
              </span>
            </div>
          </div>
        </section>

        <section v-else-if="accountType === 'teacher'" class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">02</span>
            <div>
              <h2>学校与专业范围</h2>
              <p>教师至少选择一个本校启用专业；可多选。</p>
            </div>
          </div>
          <div class="field-grid">
            <label class="field span-2">
              <span class="label">学校 <span class="req">*</span></span>
              <select v-model="form.schoolId" class="select">
                <option value="">请选择学校</option>
                <option v-for="school in schools" :key="school.school_id" :value="school.school_id">
                  {{ school.name }}
                </option>
              </select>
            </label>
            <div class="field span-2">
              <span class="label">专业范围 <span class="req">*</span></span>
              <div v-if="majors.length" class="major-chips">
                <button
                  v-for="major in majors"
                  :key="major.id"
                  type="button"
                  class="major-chip"
                  :class="{ 'is-active': form.majorIds.includes(major.id) }"
                  @click="toggleMajor(major.id)"
                >
                  {{ major.name }}
                </button>
              </div>
              <span v-else class="field-hint">选择学校后加载可申报专业。</span>
              <span class="field-hint">教师可进入对应专业的课程与任务；学校管理员可后续调整。</span>
            </div>
          </div>
        </section>

        <section v-else class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">02</span>
            <div>
              <h2>学校管理员说明</h2>
              <p>学校管理员不绑定学校；注册后先创建学校。</p>
            </div>
          </div>
          <div class="alert alert--note">
            <AppIcon name="info" />
            <div>
              <div class="alert__title">下一步：创建学校</div>
              <span>注册成功后将进入建校流程；建校完成后才能维护专业、班级与教师。</span>
            </div>
          </div>
        </section>

        <section class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">03</span>
            <div>
              <h2>账号与密码</h2>
              <p>用户名即真实姓名；平台内唯一，重名请自行加后缀。</p>
            </div>
          </div>

          <div class="field-grid">
            <label class="field">
              <span class="label">用户名 <span class="req">*</span></span>
              <input v-model="form.username" class="input" maxlength="64" placeholder="例如：林小雨">
              <span class="field-hint">登录时使用，注册后不可修改。</span>
            </label>
            <label class="field">
              <span class="label">邮箱（可选）</span>
              <input v-model="form.email" class="input" type="email" placeholder="user@example.com">
              <span class="field-hint">绑定并验证后可用于邮箱验证码登录。</span>
            </label>
            <label class="field">
              <span class="label">密码 <span class="req">*</span></span>
              <span class="password-wrap">
                <input
                  v-model="form.password"
                  class="input"
                  :type="showPassword ? 'text' : 'password'"
                  autocomplete="new-password"
                  placeholder="8—64 位"
                >
                <button
                  type="button"
                  class="icon-btn"
                  :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                  @click="showPassword = !showPassword"
                >
                  <AppIcon :name="showPassword ? 'eye-off' : 'eye'" />
                </button>
              </span>
            </label>
            <label class="field">
              <span class="label">确认密码 <span class="req">*</span></span>
              <span class="password-wrap">
                <input
                  v-model="form.confirmPassword"
                  class="input"
                  :type="showConfirmPassword ? 'text' : 'password'"
                  autocomplete="new-password"
                  placeholder="再次输入密码"
                >
                <button
                  type="button"
                  class="icon-btn"
                  :aria-label="showConfirmPassword ? '隐藏密码' : '显示密码'"
                  @click="showConfirmPassword = !showConfirmPassword"
                >
                  <AppIcon :name="showConfirmPassword ? 'eye-off' : 'eye'" />
                </button>
              </span>
            </label>
          </div>

          <label class="check-row confirm-row">
            <input v-model="confirmed" type="checkbox" hidden>
            <span class="check-box"><AppIcon v-if="confirmed" name="check" /></span>
            <span>我已确认账号类型不可变更，并同意平台的使用说明与隐私规则。</span>
          </label>
        </section>

        <div class="reg-foot">
          <span class="reg-foot__hint">提交前请确认身份与组织信息；学生班级必须属于所选学校、专业和年级。</span>
          <div class="reg-foot__actions">
            <router-link to="/login" class="btn btn--ghost btn--sm">返回登录</router-link>
            <button type="submit" class="btn btn--primary" :disabled="submitting">
              <AppIcon name="arrow-right" />{{ submitting ? '提交中…' : '创建账号' }}
            </button>
          </div>
        </div>
      </form>
    </div>

    <aside class="reg-aside">
      <section class="summary-card">
        <div class="summary-card__head">
          <p class="eyebrow">YOUR DOSSIER</p>
          <h2>注册摘要</h2>
        </div>
        <dl class="summary-list">
          <div class="summary-item"><dt>账号类型</dt><dd>{{ typeLabel || '待选择' }}</dd></div>
          <div v-if="accountType !== 'admin'" class="summary-item"><dt>学校</dt><dd>{{ selectedSchoolName }}</dd></div>
          <div v-if="accountType !== 'admin'" class="summary-item"><dt>专业</dt><dd>{{ selectedMajorName }}</dd></div>
          <div v-if="accountType === 'student'" class="summary-item"><dt>年级</dt><dd>{{ form.grade || '待选择' }}</dd></div>
          <div v-if="accountType === 'student'" class="summary-item"><dt>班级</dt><dd>{{ selectedClassName }}</dd></div>
          <div class="summary-item"><dt>用户名</dt><dd>{{ form.username || '待填写' }}</dd></div>
        </dl>
        <div class="summary-card__foot">
          <p class="field-hint">账号类型提交后不可变更。选错类型只能重新注册。</p>
        </div>
      </section>

      <section class="reg-notes">
        <h3>注册前请确认</h3>
        <ul>
          <li>学生班级必须属于所选学校、专业和年级。</li>
          <li>教师至少选择一个本校启用专业。</li>
          <li>学校管理员注册后先建校，再维护组织与教师。</li>
          <li>用户名平台唯一，建议使用真实姓名；重名可加后缀。</li>
        </ul>
      </section>
    </aside>
  </main>
</template>

<style scoped>
.register-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  max-width: 1280px;
  margin: 0 auto;
  padding: 22px 40px;
}

.register-top__right {
  display: flex;
  align-items: center;
  gap: 16px;
  color: var(--text-3);
  font-size: 11px;
}

.register-shell {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 48px;
  align-items: start;
  max-width: 1280px;
  margin: 0 auto;
  padding: 34px 40px 80px;
}

.register-head {
  margin-bottom: 28px;
}

.register-head h1 {
  margin-top: 10px;
  font-size: 42px;
  letter-spacing: -0.01em;
}

.register-head p {
  max-width: 48em;
  margin-top: 10px;
  color: var(--text-2);
  font-size: 12.5px;
  line-height: 1.75;
}

.step-indicator {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 24px;
}

.step-indicator__item {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--text-3);
  font-size: 11px;
  font-weight: 600;
}

.step-indicator__num {
  display: inline-grid;
  width: 22px;
  height: 22px;
  place-items: center;
  border: 1px solid var(--line-strong);
  border-radius: 50%;
  background: var(--surface);
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 9px;
}

.step-indicator__item.is-active {
  color: var(--text);
}

.step-indicator__item.is-active .step-indicator__num {
  border-color: var(--brand);
  background: var(--brand);
  color: var(--on-brand);
}

.step-indicator__line {
  width: 42px;
  height: 1px;
  background: var(--line-strong);
}

.reg-card {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-1);
}

.reg-section {
  position: relative;
  padding: 26px 28px;
  border-bottom: 1px solid var(--line);
}

.reg-section:last-of-type {
  border-bottom: 0;
}

.reg-section__head {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  margin-bottom: 22px;
}

.reg-section__num {
  display: inline-grid;
  width: 28px;
  height: 28px;
  flex: none;
  place-items: center;
  border: 1px solid var(--line-strong);
  border-radius: 50%;
  background: var(--paper-0);
  color: var(--accent);
  font-family: var(--font-mono);
  font-size: 10px;
}

.reg-section__head h2 {
  font-size: 20px;
}

.reg-section__head p {
  margin-top: 3px;
  color: var(--text-3);
  font-size: 11px;
}

.account-types {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.type-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 15px;
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  background: var(--surface);
  cursor: pointer;
  text-align: left;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}

.type-card:hover {
  border-color: var(--ink-300);
}

.type-card.is-selected {
  border-color: var(--brand);
  background: var(--brand-wash);
  box-shadow: inset 0 0 0 1px var(--brand);
}

.type-card__icon {
  display: grid;
  width: 32px;
  height: 32px;
  place-items: center;
  border-radius: var(--r-sm);
  background: var(--paper-2);
  color: var(--text-2);
}

.type-card.is-selected .type-card__icon {
  background: var(--brand);
  color: var(--on-brand);
}

.type-card__icon [data-icon] > svg {
  width: 16px;
  height: 16px;
}

.type-card__title {
  color: var(--text);
  font-size: 12.5px;
  font-weight: 600;
}

.type-card__desc {
  color: var(--text-3);
  font-size: 10px;
  line-height: 1.5;
}

.type-card__check {
  position: absolute;
  top: 10px;
  right: 10px;
  color: var(--brand);
  opacity: 0;
  transition: opacity var(--dur-1) var(--ease);
}

.type-card.is-selected .type-card__check {
  opacity: 1;
}

.type-card__check [data-icon] > svg {
  width: 14px;
  height: 14px;
}

.field-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px 18px;
}

.field-grid .span-2 {
  grid-column: 1 / -1;
}

.major-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  margin-top: 2px;
}

.major-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 9px;
  border: 1px solid var(--line);
  border-radius: var(--r-pill);
  background: var(--surface);
  color: var(--text-2);
  font-size: 10.5px;
}

.major-chip.is-active {
  border-color: var(--brand);
  background: var(--brand-soft);
  color: var(--brand);
}

.password-wrap {
  position: relative;
  display: block;
}

.password-wrap .input {
  padding-right: 42px;
}

.password-wrap .icon-btn {
  position: absolute;
  top: 3px;
  right: 3px;
  width: 36px;
  height: 36px;
}

.confirm-row {
  margin-top: 18px;
}

.reg-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 18px 28px;
  border-top: 1px solid var(--line);
  background: var(--paper-0);
}

.reg-foot__hint {
  color: var(--text-3);
  font-size: 10.5px;
}

.reg-foot__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.reg-aside {
  position: sticky;
  top: 30px;
  display: grid;
  gap: 14px;
}

.summary-card {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-1);
}

.summary-card__head {
  padding: 18px 20px;
  border-bottom: 1px solid var(--line);
  background:
    linear-gradient(135deg, rgba(42, 103, 88, 0.08), transparent 65%),
    var(--surface);
}

.summary-card__head .eyebrow {
  color: var(--accent);
}

.summary-card__head h2 {
  margin-top: 6px;
  font-size: 22px;
}

.summary-list {
  display: grid;
  gap: 0;
  padding: 6px 20px;
}

.summary-item {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 14px;
  padding: 10px 0;
  border-bottom: 1px solid var(--line);
  font-size: 11.5px;
}

.summary-item:last-child {
  border-bottom: 0;
}

.summary-item dt {
  color: var(--text-3);
}

.summary-item dd {
  margin: 0;
  color: var(--text);
  font-weight: 500;
  text-align: right;
}

.summary-card__foot {
  padding: 16px 20px;
  border-top: 1px solid var(--line);
}

.reg-notes {
  padding: 18px 20px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--r-lg);
  background: rgba(255, 253, 248, 0.5);
}

.reg-notes h3 {
  font-size: 14px;
}

.reg-notes ul {
  display: grid;
  gap: 8px;
  margin-top: 10px;
}

.reg-notes li {
  display: flex;
  gap: 8px;
  color: var(--text-3);
  font-size: 10.5px;
  line-height: 1.6;
}

.reg-notes li::before {
  color: var(--accent);
  content: '·';
}

@media (max-width: 1080px) {
  .register-shell {
    grid-template-columns: minmax(0, 1fr);
    gap: 24px;
  }

  .reg-aside {
    position: static;
    grid-template-columns: 1fr 1fr;
  }
}

@media (max-width: 760px) {
  .register-top,
  .register-shell {
    padding-right: 18px;
    padding-left: 18px;
  }

  .account-types,
  .field-grid,
  .reg-aside {
    grid-template-columns: minmax(0, 1fr);
  }

  .field-grid .span-2 {
    grid-column: auto;
  }

  .register-head h1 {
    font-size: 34px;
  }

  .reg-section {
    padding: 22px 18px;
  }

  .reg-foot {
    flex-direction: column;
    align-items: flex-start;
    padding: 16px 18px;
  }
}
</style>
