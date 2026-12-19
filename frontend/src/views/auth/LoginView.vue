<script setup lang="ts">
import { computed, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  createWechatQr,
  exchangeWechatTicket,
  login,
  loginWithEmail,
  sendEmailCode,
  setToken,
  wechatStatus,
} from '../../api/auth'
import type { AuthResult, QrView } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'
import { decodeJwt, homeFor } from '../../api/jwt'
import AppIcon from '../../components/common/AppIcon.vue'

/** 登录页（03 §3.9 /login）：密码、邮箱验证码、微信扫码三 tab，登录后按角色进入首页。 */

const router = useRouter()
const route = useRoute()

const activeTab = ref<'password' | 'email' | 'wechat'>('password')
const loading = ref(false)
const keepLoggedIn = ref(false)
const showPassword = ref(false)
const showDemoEntry = import.meta.env.DEV

const DEMO_ACCOUNTS = [
  { username: 'student.a01', label: '学生 · 林小雨' },
  { username: 'teacher.a1', label: '教师 · 王宁' },
  { username: 'admin.a', label: '学校管理员 · 陈明' },
  { username: 'sysadmin', label: '系统管理员' },
] as const

const passwordForm = reactive({
  username: showDemoEntry ? 'student.a01' : '',
  password: showDemoEntry ? 'Demo1234!' : '',
})
const loginError = ref('')
const emailForm = reactive({ email: '', code: '' })
const countdown = ref(0)
let countdownTimer: number | undefined

const qr = ref<QrView | null>(null)
const qrStatus = ref<string>('')
let pollTimer: number | undefined

const qrStatusText = computed(() => {
  const labels: Record<string, string> = {
    pending: '等待扫码',
    scanned: '已扫码，等待确认',
    authorized: '已授权，正在登录',
    needs_registration: '需要完善注册信息',
    expired: '二维码已过期',
    failed: '二维码已失效',
  }
  return labels[qrStatus.value] ?? '等待生成二维码'
})

/** 开发期 Mock provider 的授权地址是本地地址，此时展示“模拟扫码”按钮。 */
const isMockProvider = computed(
  () => qr.value?.authorize_url.startsWith('http://localhost') ?? false,
)

function startCountdown(): void {
  countdown.value = 60
  window.clearInterval(countdownTimer)
  countdownTimer = window.setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) {
      window.clearInterval(countdownTimer)
    }
  }, 1000)
}

function finish(result: AuthResult): void {
  setToken(result.token, keepLoggedIn.value)
  // M2/M3 的请求头身份来自这个 store，登录后必须立刻按新 token 同步一次。
  useAuthStore().syncFromToken()
  const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : null
  if (redirect) {
    void router.push(redirect)
    return
  }
  const claims = decodeJwt(result.token)
  if (claims) {
    // 与根路径重定向、路由守卫共用同一套角色落地规则。
    void router.push(homeFor(claims))
    return
  }
  if (result.me.account_type === 'system_admin') {
    void router.push('/system/dashboard')
    return
  }
  void router.push(result.me.account_type === 'admin' ? '/admin/org' : '/courses')
}

async function submitPassword(): Promise<void> {
  if (!passwordForm.username || !passwordForm.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  await signIn(passwordForm.username.trim(), passwordForm.password)
}

async function signIn(username: string, password: string): Promise<void> {
  loading.value = true
  loginError.value = ''
  try {
    finish(await login(username, password))
  } catch (error) {
    const message = (error as { message?: string }).message ?? '登录失败'
    loginError.value = `${message}（提交账号：${username}）。演示账号请使用下方「学生 / 教师 / 学校管理员 / 系统管理员」快捷登录，密码 Demo1234!。`
    ElMessage.error(message)
  } finally {
    loading.value = false
  }
}

/** Local demo shortcut: post the documented demo credentials directly, bypassing autofill. */
async function quickLogin(username: string): Promise<void> {
  activeTab.value = 'password'
  passwordForm.username = username
  passwordForm.password = 'Demo1234!'
  await signIn(username, 'Demo1234!')

}

async function requestCode(): Promise<void> {
  if (!emailForm.email) {
    ElMessage.warning('请输入邮箱')
    return
  }
  try {
    await sendEmailCode(emailForm.email.trim())
    ElMessage.success('验证码已发送，5 分钟内有效')
    startCountdown()
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '发送失败')
  }
}

async function submitEmail(): Promise<void> {
  if (!emailForm.email || !emailForm.code) {
    ElMessage.warning('请输入邮箱和验证码')
    return
  }
  loading.value = true
  try {
    finish(await loginWithEmail(emailForm.email.trim(), emailForm.code.trim()))
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '登录失败')
  } finally {
    loading.value = false
  }
}

function stopPolling(): void {
  window.clearInterval(pollTimer)
  pollTimer = undefined
}

async function loadQr(): Promise<void> {
  stopPolling()
  qrStatus.value = 'pending'
  try {
    qr.value = await createWechatQr()
    pollTimer = window.setInterval(() => void poll(), 2000)
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '二维码加载失败')
  }
}

async function poll(): Promise<void> {
  if (!qr.value) {
    return
  }
  try {
    const state = await wechatStatus(qr.value.state)
    qrStatus.value = state.status
    if (state.status === 'authorized' && state.ticket) {
      stopPolling()
      finish(await exchangeWechatTicket(state.ticket))
    } else if (state.status === 'needs_registration' && state.ticket) {
      stopPolling()
      void router.push({ path: '/register/oauth', query: { ticket: state.ticket } })
    } else if (state.status === 'expired' || state.status === 'failed') {
      stopPolling()
    }
  } catch {
    stopPolling()
  }
}

/** 开发期模拟扫码：直接触发回调，走通「未绑定 → 引导注册」与「已绑定 → 登录」两条路径。 */
async function simulateScan(bound: boolean): Promise<void> {
  if (!qr.value) {
    return
  }
  const code = bound ? 'mock-openid-dev-1' : `mock-openid-${Date.now()}`
  await fetch(
    `/api/v1/auth/oauth/wechat/callback?code=${encodeURIComponent(code)}&state=${encodeURIComponent(qr.value.state)}`,
  )
  await poll()
}

onUnmounted(() => {
  window.clearInterval(countdownTimer)
  stopPolling()
})
</script>

<template>
  <main class="auth-page">
    <section class="auth-brand" aria-label="产品介绍">
      <div class="auth-brand__top">
        <router-link to="/login" class="brand" aria-label="三尺讲台">
          <span class="seal" aria-hidden="true">三</span>
          <span class="brand__text">
            <span class="brand__name">三尺讲台</span>
            <span class="brand__sub">TEACHING STUDIO</span>
          </span>
        </router-link>
        <span class="auth-brand__meta">EST. 2026 · 师范生教学训练</span>
      </div>

      <div class="auth-brand__body">
        <p class="auth-brand__eyebrow">AI 虚拟试讲 · 多维度评测</p>
        <h1>讲台三分钟，<br /><em>功夫在课外。</em></h1>
        <div class="auth-brand__rule"></div>
        <p class="auth-brand__lead">
          面向师范生的课堂试讲训练与考核平台。录课、复盘、AI 评分与教师点评，在一处完成。
          不是模拟一个“假课堂”，而是把每一次练习都变成可以回看的证据。
        </p>
        <div class="auth-brand__points">
          <span class="auth-brand__point"><AppIcon name="users" />虚拟学生 · 真实课堂互动</span>
          <span class="auth-brand__point"><AppIcon name="camera" />三路录制 · 完整回看</span>
          <span class="auth-brand__point"><AppIcon name="sparkles" />AI 五维评测 · 可执行建议</span>
        </div>
      </div>

      <div class="auth-brand__foot">
        <div>
          <strong>三尺讲台</strong>
          教学设计 · 课堂训练 · 教学评测
        </div>
        <span>V1.5 / 2026.11</span>
      </div>
    </section>

    <section class="auth-form" aria-labelledby="login-title">
      <div class="auth-form__inner">
        <header class="auth-form__head">
          <p class="eyebrow">WELCOME BACK</p>
          <h1 id="login-title">登录</h1>
          <p>使用用户名密码、邮箱验证码或微信扫码进入讲台。</p>
        </header>

        <div class="tabs-line auth-tabs" role="tablist" aria-label="登录方式">
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'password'"
            @click="activeTab = 'password'"
          >
            密码登录
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'email'"
            @click="activeTab = 'email'"
          >
            邮箱验证码
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'wechat'"
            @click="activeTab = 'wechat'"
          >
            微信扫码
          </button>
        </div>

        <form v-if="activeTab === 'password'" role="tabpanel" @submit.prevent="submitPassword">
          <label class="field">
            <span class="label">用户名（真实姓名）</span>
            <input
              v-model="passwordForm.username"
              class="input"
              type="text"
              autocomplete="username"
              placeholder="请输入用户名"
            >
          </label>
          <label class="field">
            <span class="label">密码</span>
            <span class="password-wrap">
              <input
                v-model="passwordForm.password"
                class="input"
                :type="showPassword ? 'text' : 'password'"
                autocomplete="current-password"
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
          <div class="auth-form__row">
            <label class="check-row">
              <input v-model="keepLoggedIn" type="checkbox" hidden>
              <span class="check-box"><AppIcon v-if="keepLoggedIn" name="check" /></span>
              <span>保持登录</span>
            </label>
            <span class="auth-form__link" title="本轮暂不支持找回密码">忘记密码暂不支持</span>
          </div>
          <p v-if="loginError" class="alert alert--danger login-error" role="alert">
            <AppIcon name="alert-triangle" />
            <span>{{ loginError }}</span>
          </p>
          <button type="submit" class="btn btn--primary btn--lg btn--block" :disabled="loading">
            <AppIcon name="arrow-right" />{{ loading ? '正在进入…' : '进入讲台' }}
          </button>
          <p class="auth-form__hint">登录后按账号类型进入对应首页；演示环境可直接使用下方角色入口。</p>
        </form>

        <form v-else-if="activeTab === 'email'" role="tabpanel" @submit.prevent="submitEmail">
          <label class="field">
            <span class="label">已验证邮箱</span>
            <input
              v-model="emailForm.email"
              class="input"
              type="email"
              autocomplete="email"
              placeholder="user@example.com"
            >
          </label>
          <label class="field">
            <span class="label">验证码</span>
            <span class="code-row">
              <input
                v-model="emailForm.code"
                class="input"
                type="text"
                inputmode="numeric"
                maxlength="6"
                placeholder="6 位数字"
              >
              <button
                type="button"
                class="btn btn--secondary"
                :disabled="countdown > 0"
                @click="requestCode"
              >
                {{ countdown > 0 ? `${countdown}s` : '发送验证码' }}
              </button>
            </span>
            <span class="field-hint">仅已绑定并验证的邮箱可登录；未绑定的请先用密码登录后绑定。</span>
          </label>
          <button
            type="submit"
            class="btn btn--primary btn--lg btn--block email-submit"
            :disabled="loading"
          >
            <AppIcon name="mail" />{{ loading ? '正在进入…' : '使用邮箱登录' }}
          </button>
        </form>

        <div v-else class="qr-box" role="tabpanel">
          <div class="qr-frame" aria-label="微信登录二维码">
            <div class="qr-pattern" aria-hidden="true"></div>
            <span class="qr-scan" aria-hidden="true">三</span>
          </div>
          <span class="qr-status">{{ qrStatusText }}</span>
          <p class="qr-hint">使用微信扫码登录。未绑定微信将进入引导注册。</p>
          <div class="qr-actions">
            <button type="button" class="btn btn--ghost btn--sm" @click="loadQr">
              <AppIcon name="refresh" />{{ qr ? '刷新二维码' : '获取二维码' }}
            </button>
            <template v-if="qr && isMockProvider">
              <button type="button" class="btn btn--ghost btn--sm" @click="simulateScan(false)">
                模拟未绑定扫码
              </button>
              <button type="button" class="btn btn--ghost btn--sm" @click="simulateScan(true)">
                模拟已绑定扫码
              </button>
            </template>
          </div>
        </div>

        <div class="auth-form__foot">
          还没有账号？<router-link to="/register">去注册</router-link>
        </div>

        <div v-if="showDemoEntry" class="auth-demo">
          <div class="auth-demo__label">Demo quick entry / 演示账号快捷登录</div>
          <div class="auth-demo__links">
            <button
              v-for="account in DEMO_ACCOUNTS"
              :key="account.username"
              type="button"
              class="auth-demo__link"
              @click="quickLogin(account.username)"
            >
              {{ account.label }}
            </button>
          </div>
          <p class="auth-demo__hint">密码统一 Demo1234!；仅本地演示环境使用。</p>
        </div>
      </div>
    </section>
  </main>
</template>

<style scoped>
body {
  background: var(--paper-1);
}

.auth-page {
  display: grid;
  min-height: 100vh;
  grid-template-columns: minmax(0, 1.08fr) minmax(460px, 0.92fr);
}

.auth-brand {
  position: relative;
  display: flex;
  min-height: 100vh;
  flex-direction: column;
  justify-content: space-between;
  overflow: hidden;
  padding: 48px 56px 42px;
  background:
    radial-gradient(900px 600px at 82% 12%, rgba(224, 164, 74, 0.11), transparent 62%),
    radial-gradient(700px 500px at 0% 100%, rgba(42, 103, 88, 0.3), transparent 65%),
    linear-gradient(150deg, #143f35 0%, #0e2f28 52%, #0a231e 100%);
  color: #eef3ee;
}

.auth-brand::before {
  position: absolute;
  inset: 0;
  background-image:
    repeating-linear-gradient(0deg, rgba(255, 255, 255, 0.025) 0 1px, transparent 1px 5px),
    radial-gradient(circle at 15% 20%, rgba(255, 255, 255, 0.04), transparent 40%);
  content: '';
  pointer-events: none;
}

.auth-brand::after {
  position: absolute;
  right: -80px;
  bottom: -130px;
  width: 460px;
  height: 460px;
  border: 1px solid rgba(238, 243, 238, 0.1);
  border-radius: 50%;
  box-shadow:
    0 0 0 38px rgba(238, 243, 238, 0.03),
    0 0 0 78px rgba(238, 243, 238, 0.02);
  content: '';
  pointer-events: none;
}

.auth-brand__top,
.auth-brand__body,
.auth-brand__foot {
  position: relative;
  z-index: 1;
}

.auth-brand__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
}

.auth-brand .brand {
  color: #eef3ee;
}

.auth-brand .brand:hover {
  color: #eef3ee;
}

.auth-brand .brand__name {
  font-size: 19px;
}

.auth-brand .brand__sub {
  color: rgba(238, 243, 238, 0.48);
}

.auth-brand .seal {
  background: var(--cinnabar-600);
  box-shadow:
    inset 0 0 0 1px rgba(255, 248, 244, 0.32),
    inset 0 0 0 4px rgba(255, 248, 244, 0.08);
}

.auth-brand__meta {
  color: rgba(238, 243, 238, 0.46);
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 0.12em;
}

.auth-brand__body {
  max-width: 560px;
  padding: 44px 0 36px;
}

.auth-brand__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  color: rgba(238, 243, 238, 0.6);
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.2em;
  text-transform: uppercase;
}

.auth-brand__eyebrow::before {
  width: 22px;
  height: 1px;
  background: rgba(238, 243, 238, 0.4);
  content: '';
}

.auth-brand h1 {
  margin-top: 22px;
  color: #f5f7f2;
  font-size: clamp(44px, 4.4vw, 66px);
  font-weight: 600;
  line-height: 1.24;
  letter-spacing: 0.01em;
}

.auth-brand h1 em {
  color: #e6b45d;
  font-style: normal;
}

.auth-brand__rule {
  width: 54px;
  height: 2px;
  margin: 28px 0 24px;
  background: var(--cinnabar-500);
}

.auth-brand__lead {
  max-width: 34em;
  color: rgba(238, 243, 238, 0.66);
  font-size: 13.5px;
  line-height: 1.9;
}

.auth-brand__points {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 22px;
  margin-top: 30px;
}

.auth-brand__point {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: rgba(238, 243, 238, 0.72);
  font-size: 11px;
}

.auth-brand__point [data-icon] > svg {
  width: 14px;
  height: 14px;
  color: #e6b45d;
}

.auth-brand__foot {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  padding-top: 24px;
  border-top: 1px solid rgba(238, 243, 238, 0.13);
  color: rgba(238, 243, 238, 0.4);
  font-size: 10px;
  letter-spacing: 0.04em;
}

.auth-brand__foot strong {
  display: block;
  color: rgba(238, 243, 238, 0.72);
  font-family: var(--font-serif);
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.08em;
}

.auth-form {
  display: flex;
  min-height: 100vh;
  flex-direction: column;
  justify-content: center;
  padding: 48px 56px;
}

.auth-form__inner {
  width: 100%;
  max-width: 420px;
  margin: 0 auto;
}

.auth-form__head {
  margin-bottom: 26px;
}

.auth-form__head h1 {
  margin-top: 10px;
  font-size: 36px;
  letter-spacing: 0.01em;
}

.auth-form__head p {
  margin-top: 8px;
  color: var(--text-2);
  font-size: 12.5px;
  line-height: 1.65;
}

.auth-tabs {
  margin-bottom: 22px;
}

.auth-form .field + .field {
  margin-top: 16px;
}

.auth-form__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 14px 0 20px;
}

.auth-form__link {
  color: var(--text-3);
  font-size: 11.5px;
}

.auth-form__link:hover {
  color: var(--accent);
}

.auth-form__hint {
  margin-top: 12px;
  color: var(--text-3);
  font-size: 11px;
  line-height: 1.65;
}

.auth-form__foot {
  margin-top: 24px;
  padding-top: 18px;
  border-top: 1px solid var(--line);
  color: var(--text-3);
  font-size: 11.5px;
  text-align: center;
}

.auth-form__foot a {
  color: var(--accent);
  font-weight: 600;
}

.login-error {
  margin: 0 0 14px;
  font-size: 11px;
}

.email-submit {
  margin-top: 20px;
}

.auth-demo {
  margin-top: 20px;
  padding: 12px 14px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--r-md);
  background: rgba(255, 253, 248, 0.55);
}

.auth-demo__label {
  color: var(--text-3);
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.12em;
  text-transform: uppercase;
}

.auth-demo__links {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}

.auth-demo__link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 8px;
  border: 1px solid var(--line);
  border-radius: var(--r-pill);
  background: var(--surface);
  color: var(--text-2);
  font-size: 10.5px;
}

.auth-demo__link:hover {
  border-color: var(--brand);
  color: var(--brand);
}

.auth-demo__hint {
  margin-top: 8px;
  color: var(--text-3);
  font-size: 9.5px;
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

.code-row {
  display: flex;
  gap: 8px;
}

.code-row .input {
  flex: 1;
}

.qr-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  padding: 8px 0 4px;
}

.qr-frame {
  position: relative;
  display: grid;
  width: 184px;
  height: 184px;
  place-items: center;
  border: 1px solid var(--line-strong);
  background: var(--surface);
}

.qr-frame::before,
.qr-frame::after {
  position: absolute;
  width: 18px;
  height: 18px;
  border-color: var(--accent);
  border-style: solid;
  content: '';
}

.qr-frame::before {
  top: -1px;
  left: -1px;
  border-width: 2px 0 0 2px;
}

.qr-frame::after {
  right: -1px;
  bottom: -1px;
  border-width: 0 2px 2px 0;
}

.qr-pattern {
  width: 136px;
  height: 136px;
  background-image:
    linear-gradient(90deg, var(--ink-900) 50%, transparent 50%),
    linear-gradient(0deg, var(--ink-900) 50%, transparent 50%),
    radial-gradient(circle at 20% 20%, var(--ink-900) 0 8px, transparent 8px),
    radial-gradient(circle at 80% 80%, var(--ink-900) 0 8px, transparent 8px);
  background-size: 12px 12px, 12px 12px, 100% 100%, 100% 100%;
  opacity: 0.82;
  mask-image: radial-gradient(circle at 50% 50%, #000 0 62%, transparent 62%);
}

.qr-scan {
  position: absolute;
  right: 8px;
  bottom: 8px;
  display: grid;
  width: 28px;
  height: 28px;
  place-items: center;
  border: 2px solid var(--surface);
  border-radius: 4px;
  background: var(--brand);
  color: var(--on-brand);
  font-family: var(--font-serif);
  font-size: 13px;
}

.qr-hint {
  color: var(--text-3);
  font-size: 11px;
  text-align: center;
}

.qr-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--warning);
  font-size: 10.5px;
}

.qr-status::before {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: currentColor;
  content: '';
  animation: livePulse 1.6s ease-in-out infinite;
}

.qr-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 6px;
}

@media (max-width: 1080px) {
  .auth-page {
    grid-template-columns: minmax(0, 1fr);
  }

  .auth-brand {
    min-height: 300px;
    padding: 30px 32px;
  }

  .auth-brand__body {
    padding: 26px 0 20px;
  }

  .auth-brand h1 {
    font-size: 42px;
  }

  .auth-brand__lead,
  .auth-brand__points,
  .auth-brand__foot {
    display: none;
  }

  .auth-form {
    min-height: auto;
    padding: 36px 24px 56px;
  }
}

@media (max-width: 640px) {
  .auth-brand {
    min-height: 220px;
  }

  .auth-brand h1 {
    font-size: 34px;
  }

  .auth-brand__meta {
    display: none;
  }
}
</style>
