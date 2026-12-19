<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import {
  listGrades,
  listPublicClasses,
  listPublicMajors,
  listSchools,
  registerWithWechat,
  setToken,
} from '../../api/auth'
import type { AccountType, ClassView, MajorView, SchoolView } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'

/**
 * OAuth 引导注册（FR-M1-11 / 03 §3.2.3）：未绑定微信扫码后补齐账号信息，
 * 账号 + 档案 + 微信身份由后端在同一事务内创建。
 */

const route = useRoute()
const router = useRouter()

const ticket = ref(typeof route.query.ticket === 'string' ? route.query.ticket : '')
const accountType = ref<AccountType>('student')
const submitting = ref(false)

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

const typeLabel = computed(() =>
  accountType.value === 'student' ? '学生' : accountType.value === 'teacher' ? '教师' : '学校管理员',
)
const selectedSchoolName = computed(
  () => schools.value.find((school) => school.school_id === form.schoolId)?.name ?? '待选择',
)
const selectedMajorName = computed(() => {
  if (accountType.value === 'teacher') {
    return form.majorIds
      .map((id) => majors.value.find((major) => major.id === id)?.name)
      .filter(Boolean)
      .join('、') || '待选择'
  }
  return majors.value.find((major) => major.id === form.majorId)?.name ?? '待选择'
})
const selectedClassName = computed(
  () => classes.value.find((item) => item.id === form.classId)?.name ?? '待选择',
)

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

watch(
  () => [form.majorId, form.grade] as const,
  async () => {
    if (!form.schoolId || !form.majorId || !form.grade) {
      classes.value = []
      return
    }
    classes.value = await listPublicClasses(form.schoolId, form.majorId, form.grade)
    form.classId = classes.value.length === 1 ? classes.value[0].id : ''
  },
)

function toggleMajor(id: string): void {
  const index = form.majorIds.indexOf(id)
  if (index >= 0) {
    form.majorIds.splice(index, 1)
  } else {
    form.majorIds.push(id)
  }
}

async function submit(): Promise<void> {
  if (!ticket.value) {
    ElMessage.error('扫码凭证缺失，请重新扫码')
    return
  }
  if (!form.username.trim() || form.password.length < 8) {
    ElMessage.warning('请填写用户名与 8 位以上密码')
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

  submitting.value = true
  try {
    const result = await registerWithWechat(ticket.value, {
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
    ElMessage.success('注册成功，已绑定微信')
    if (accountType.value === 'admin') {
      void router.push('/admin/setup')
    } else if (accountType.value === 'student') {
      void router.push('/student')
    } else {
      void router.push('/courses')
    }
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '注册失败，请重新扫码')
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
        <p class="eyebrow">WECHAT REGISTRATION</p>
        <h1>完善微信账号。</h1>
        <p>微信尚未绑定账号，补齐信息后完成注册。账号与微信身份由后端在同一事务内创建。</p>
        <div class="step-indicator" aria-label="注册步骤">
          <span class="step-indicator__item is-active"><span class="step-indicator__num">1</span>身份与组织</span>
          <span class="step-indicator__line"></span>
          <span class="step-indicator__item"><span class="step-indicator__num">2</span>账号与密码</span>
          <span class="step-indicator__line"></span>
          <span class="step-indicator__item"><span class="step-indicator__num">3</span>完成</span>
        </div>
      </header>

      <form class="reg-card" @submit.prevent="submit">
        <section class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">01</span>
            <div><h2>选择账号类型</h2><p>学生 / 教师 / 学校管理员；注册后不可变更。</p></div>
          </div>
          <div class="account-types" role="tablist" aria-label="账号类型">
            <button type="button" role="tab" class="type-card" :class="{ 'is-selected': accountType === 'student' }" :aria-selected="accountType === 'student'" @click="accountType = 'student'">
              <span class="type-card__check"><AppIcon name="check-circle" /></span>
              <span class="type-card__icon"><AppIcon name="graduation" /></span>
              <span class="type-card__title">学生</span>
              <span class="type-card__desc">参加课程、试讲任务与训练，查看自己的报告。</span>
            </button>
            <button type="button" role="tab" class="type-card" :class="{ 'is-selected': accountType === 'teacher' }" :aria-selected="accountType === 'teacher'" @click="accountType = 'teacher'">
              <span class="type-card__check"><AppIcon name="check-circle" /></span>
              <span class="type-card__icon"><AppIcon name="podium" /></span>
              <span class="type-card__title">教师</span>
              <span class="type-card__desc">创建课程与任务、管理题库、评分与统计。</span>
            </button>
            <button type="button" role="tab" class="type-card" :class="{ 'is-selected': accountType === 'admin' }" :aria-selected="accountType === 'admin'" @click="accountType = 'admin'">
              <span class="type-card__check"><AppIcon name="check-circle" /></span>
              <span class="type-card__icon"><AppIcon name="shield" /></span>
              <span class="type-card__title">学校管理员</span>
              <span class="type-card__desc">创建学校、维护本校组织与教师权限。</span>
            </button>
          </div>
        </section>

        <section v-if="accountType === 'student'" class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">02</span>
            <div><h2>学校与专业</h2><p>班级必须属于所选学校 / 专业 / 年级。</p></div>
          </div>
          <div class="field-grid">
            <label class="field span-2">
              <span class="label">学校 <span class="req">*</span></span>
              <select v-model="form.schoolId" class="select">
                <option value="">请选择学校</option>
                <option v-for="school in schools" :key="school.school_id" :value="school.school_id">{{ school.name }}</option>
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
                <button v-for="item in classes" :key="item.id" type="button" class="major-chip" :class="{ 'is-active': form.classId === item.id }" @click="form.classId = item.id">{{ item.name }}</button>
              </div>
              <span v-else class="field-hint">{{ form.majorId && form.grade ? '该专业年级暂无班级，请联系学校管理员。' : '先选择学校、年级与专业后加载班级。' }}</span>
            </div>
          </div>
        </section>

        <section v-else-if="accountType === 'teacher'" class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">02</span>
            <div><h2>学校与专业范围</h2><p>教师至少选择一个本校启用专业；可多选。</p></div>
          </div>
          <div class="field-grid">
            <label class="field span-2">
              <span class="label">学校 <span class="req">*</span></span>
              <select v-model="form.schoolId" class="select">
                <option value="">请选择学校</option>
                <option v-for="school in schools" :key="school.school_id" :value="school.school_id">{{ school.name }}</option>
              </select>
            </label>
            <div class="field span-2">
              <span class="label">专业范围 <span class="req">*</span></span>
              <div v-if="majors.length" class="major-chips">
                <button v-for="major in majors" :key="major.id" type="button" class="major-chip" :class="{ 'is-active': form.majorIds.includes(major.id) }" @click="toggleMajor(major.id)">{{ major.name }}</button>
              </div>
              <span v-else class="field-hint">选择学校后加载可申报专业。</span>
            </div>
          </div>
        </section>

        <section v-else class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">02</span>
            <div><h2>学校管理员说明</h2><p>学校管理员不绑定学校；注册后先创建学校。</p></div>
          </div>
          <div class="alert alert--note">
            <AppIcon name="info" />
            <div><div class="alert__title">下一步：创建学校</div><span>注册成功后将进入建校流程；建校完成后才能维护专业、班级与教师。</span></div>
          </div>
        </section>

        <section class="reg-section">
          <div class="reg-section__head">
            <span class="reg-section__num">03</span>
            <div><h2>账号与密码</h2><p>用户名即真实姓名；平台内唯一，重名请自行加后缀。</p></div>
          </div>
          <div class="field-grid">
            <label class="field">
              <span class="label">用户名 <span class="req">*</span></span>
              <input v-model="form.username" class="input" maxlength="64" placeholder="例如：林小雨">
            </label>
            <label class="field">
              <span class="label">邮箱（可选）</span>
              <input v-model="form.email" class="input" type="email" placeholder="user@example.com">
            </label>
            <label class="field">
              <span class="label">密码 <span class="req">*</span></span>
              <input v-model="form.password" class="input" type="password" autocomplete="new-password" placeholder="8—64 位">
            </label>
            <label class="field">
              <span class="label">确认密码 <span class="req">*</span></span>
              <input v-model="form.confirmPassword" class="input" type="password" autocomplete="new-password" placeholder="再次输入密码">
            </label>
          </div>
        </section>

        <div class="reg-foot">
          <span class="reg-foot__hint">提交前请确认身份与组织信息；微信身份将与账号绑定。</span>
          <div class="reg-foot__actions">
            <router-link to="/login" class="btn btn--ghost btn--sm">返回登录</router-link>
            <button type="submit" class="btn btn--primary" :disabled="submitting">
              <AppIcon name="arrow-right" />{{ submitting ? '提交中…' : '完成注册' }}
            </button>
          </div>
        </div>
      </form>
    </div>

    <aside class="reg-aside">
      <section class="summary-card">
        <div class="summary-card__head">
          <p class="eyebrow">WECHAT BINDING</p>
          <h2>注册摘要</h2>
        </div>
        <dl class="summary-list">
          <div class="summary-item"><dt>账号类型</dt><dd>{{ typeLabel }}</dd></div>
          <div v-if="accountType !== 'admin'" class="summary-item"><dt>学校</dt><dd>{{ selectedSchoolName }}</dd></div>
          <div v-if="accountType !== 'admin'" class="summary-item"><dt>专业</dt><dd>{{ selectedMajorName }}</dd></div>
          <div v-if="accountType === 'student'" class="summary-item"><dt>班级</dt><dd>{{ selectedClassName }}</dd></div>
          <div class="summary-item"><dt>用户名</dt><dd>{{ form.username || '待填写' }}</dd></div>
        </dl>
        <div class="summary-card__foot">
          <p class="field-hint">微信扫码凭证已就绪；提交后账号与微信身份同时创建。</p>
        </div>
      </section>
      <section class="reg-notes">
        <h3>注册前请确认</h3>
        <ul>
          <li>学生班级必须属于所选学校、专业和年级。</li>
          <li>教师至少选择一个本校启用专业。</li>
          <li>账号类型提交后不可变更。</li>
        </ul>
      </section>
    </aside>
  </main>
</template>

<style scoped src="../../styles/pages/register.css"></style>
