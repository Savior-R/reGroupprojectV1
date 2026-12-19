<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  bindEmail,
  bindWechat,
  createWechatQr,
  listSecurityEvents,
  me,
  sendBindCode,
  unbindEmail,
  unbindWechat,
  wechatStatus,
} from '../../api/auth'
import type { AccountView, SecurityEventView } from '../../api/auth'
import AppIcon from '../../components/common/AppIcon.vue'
import AppDrawer from '../../components/common/AppDrawer.vue'

/**
 * 账号安全（FR-M1-09 / FR-M1-11 / 03 §3.9 /settings/security）：
 * 绑定 / 换绑 / 解绑邮箱与微信，均需当前密码 + 重新验证；
 * 末尾展示本人登录记录（只读，GET /auth/security/events）。
 */

const account = ref<AccountView | null>(null)
const loading = ref(false)
const countdown = ref(0)
const events = ref<SecurityEventView[]>([])
const eventsLoading = ref(false)
const emailDrawerOpen = ref(false)
const wechatDrawerOpen = ref(false)
let timer: number | undefined

const emailForm = reactive({ email: '', code: '', password: '' })
const wechat = reactive({ ticket: '', password: '', state: '' })

async function reload(): Promise<void> {
  account.value = await me()
  // 绑定 / 解绑成功后列表会新增记录，随 reload 一起刷新
  await loadEvents()
}

async function loadEvents(): Promise<void> {
  eventsLoading.value = true
  try {
    events.value = await listSecurityEvents(20)
  } catch {
    // 登录记录属辅助信息，失败不阻塞绑定 / 解绑主流程
    events.value = []
  } finally {
    eventsLoading.value = false
  }
}

const EVENT_LABELS: Record<string, string> = {
  login: '登录',
  bind: '绑定',
  unbind: '解绑',
}

const METHOD_LABELS: Record<string, string> = {
  password: '密码',
  email: '邮箱验证码',
  wechat: '微信扫码',
}

const backTarget = computed(() => {
  if (account.value?.account_type === 'system_admin') {
    return '/system/dashboard'
  }
  if (account.value?.account_type === 'admin') {
    return '/admin/org'
  }
  if (account.value?.account_type === 'teacher') {
    return '/courses'
  }
  return '/student'
})

const roleLabel = computed(() => {
  const roles = account.value?.roles ?? []
  const labels: Record<string, string> = {
    student: '学生',
    teacher: '教师',
    admin: '学校管理员',
    system_admin: '系统管理员',
  }
  return roles.map((role) => labels[role] ?? role).join(' / ') || '账号'
})

const avatarTone = computed(() => {
  if (account.value?.student) {
    return 'avatar--cinnabar'
  }
  if (account.value?.teacher) {
    return 'avatar--gold'
  }
  return 'avatar--blue'
})

const accountMeta = computed(() => {
  const value = account.value
  if (!value) {
    return []
  }
  const items: Array<{ icon: string; text: string }> = [
    { icon: 'user', text: value.username },
    {
      icon: 'shield',
      text: value.account_type === 'system_admin' ? '平台系统管理员' : value.school_name ?? '未绑定学校',
    },
  ]
  if (value.student) {
    if (value.student.major_name) {
      items.push({ icon: 'graduation', text: value.student.major_name })
    }
    items.push({ icon: 'book', text: `${value.student.grade}${value.student.class_name}` })
  }
  if (value.teacher) {
    const majors = value.teacher.majors.map((major) => major.name).join('、')
    if (majors) {
      items.push({ icon: 'graduation', text: majors })
    }
  }
  return items
})

const wechatBound = computed(() =>
  events.value.some((event) => event.event_type === 'bind' && event.method === 'wechat' && event.success),
)

const recentEvents = computed(() => events.value.slice(0, 3))

function eventLabel(type: string): string {
  return EVENT_LABELS[type] ?? type
}

function methodLabel(method: string): string {
  return METHOD_LABELS[method] ?? method
}

function formatTime(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN')
}

function startCountdown(): void {
  countdown.value = 60
  window.clearInterval(timer)
  timer = window.setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) {
      window.clearInterval(timer)
    }
  }, 1000)
}

function openEmailDrawer(): void {
  emailDrawerOpen.value = true
}

function openWechatDrawer(): void {
  wechatDrawerOpen.value = true
}

async function requestBindCode(): Promise<void> {
  if (!emailForm.email) {
    ElMessage.warning('请输入待绑定邮箱')
    return
  }
  try {
    await sendBindCode(emailForm.email.trim())
    ElMessage.success('验证码已发送')
    startCountdown()
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '发送失败')
  }
}

async function submitBindEmail(): Promise<void> {
  if (!emailForm.email || !emailForm.code || !emailForm.password) {
    ElMessage.warning('请填写邮箱、验证码与当前密码')
    return
  }
  loading.value = true
  try {
    await bindEmail(emailForm.email.trim(), emailForm.code.trim(), emailForm.password)
    ElMessage.success('邮箱绑定成功')
    emailForm.email = ''
    emailForm.code = ''
    emailForm.password = ''
    emailDrawerOpen.value = false
    await reload()
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '绑定失败')
  } finally {
    loading.value = false
  }
}

async function removeEmail(): Promise<void> {
  if (!emailForm.password) {
    ElMessage.warning('请输入当前密码')
    return
  }
  try {
    await unbindEmail(emailForm.password)
    ElMessage.success('邮箱已解绑')
    emailForm.password = ''
    emailDrawerOpen.value = false
    await reload()
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '解绑失败')
  }
}

async function startWechatBind(): Promise<void> {
  const qr = await createWechatQr()
  wechat.state = qr.state
  ElMessage.info('请扫码，完成后点击“我已扫码”')
}

async function confirmWechatBind(): Promise<void> {
  if (!wechat.state) {
    ElMessage.warning('请先生成二维码')
    return
  }
  try {
    const state = await wechatStatus(wechat.state)
    if (state.status === 'needs_registration' && state.ticket) {
      wechat.ticket = state.ticket
      ElMessage.success('扫码成功，请输入密码完成绑定')
    } else if (state.status === 'authorized') {
      ElMessage.warning('该微信已绑定账号，无法再次绑定')
    } else {
      ElMessage.info(`当前状态：${state.status}`)
    }
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '查询失败')
  }
}

async function submitBindWechat(): Promise<void> {
  if (!wechat.ticket || !wechat.password) {
    ElMessage.warning('请先扫码并输入当前密码')
    return
  }
  try {
    await bindWechat(wechat.ticket, wechat.password)
    ElMessage.success('微信绑定成功')
    wechat.ticket = ''
    wechat.password = ''
    wechatDrawerOpen.value = false
    await reload()
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '绑定失败')
  }
}

async function removeWechat(): Promise<void> {
  if (!wechat.password) {
    ElMessage.warning('请输入当前密码')
    return
  }
  try {
    await unbindWechat(wechat.password)
    ElMessage.success('微信已解绑')
    wechat.password = ''
    wechatDrawerOpen.value = false
    await reload()
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '解绑失败')
  }
}

onMounted(reload)
</script>

<template>
  <div class="page page--narrow">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">ACCOUNT / 账号与安全</p>
        <h1 class="page-title">账号与安全</h1>
        <p class="page-lead">查看账号信息、绑定邮箱与微信，并管理登录方式。解绑前需要当前密码或重新验证。</p>
      </div>
      <div class="head-actions">
        <router-link :to="backTarget" class="btn btn--secondary">
          <AppIcon name="arrow-left" />返回首页
        </router-link>
      </div>
    </header>

    <div class="security-layout">
      <div class="security-main">
        <section class="account-hero">
          <span class="avatar avatar--xl" :class="avatarTone">{{ account?.username?.slice(0, 1) || '?' }}</span>
          <div class="account-hero__main">
            <p class="eyebrow eyebrow--plain">{{ roleLabel }} ACCOUNT</p>
            <h1>{{ account?.username ?? '加载中…' }}</h1>
            <div class="account-hero__meta">
              <span v-for="item in accountMeta" :key="item.text">
                <AppIcon :name="item.icon" />{{ item.text }}
              </span>
            </div>
          </div>
          <span class="badge badge--success">账号正常</span>
        </section>

        <div class="method-section-head">
          <h2>登录方式</h2>
          <span>至少保留一种登录方式 · 密码始终保留</span>
        </div>

        <section class="method-card">
          <span class="method-card__icon"><AppIcon name="key" /></span>
          <div class="method-card__main">
            <h2>密码</h2>
            <p>已设置 · 用于用户名密码登录</p>
          </div>
          <div class="method-card__actions">
            <span class="badge badge--success">已启用</span>
            <button type="button" class="btn btn--secondary btn--sm" @click="ElMessage.info('修改密码将在下一迭代接入。')">
              修改
            </button>
          </div>
        </section>

        <section class="method-card">
          <span class="method-card__icon method-card__icon--blue"><AppIcon name="mail" /></span>
          <div class="method-card__main">
            <h2>邮箱</h2>
            <p>
              {{ account?.email ?? '未绑定' }}
              <template v-if="account?.email"> · {{ account.email_verified ? '已验证' : '待验证' }} · 可用于邮箱验证码登录</template>
            </p>
          </div>
          <div class="method-card__actions">
            <span class="badge" :class="account?.email_verified ? 'badge--success' : 'badge--outline'">
              {{ account?.email ? '已绑定' : '未绑定' }}
            </span>
            <button type="button" class="btn btn--ghost btn--sm" @click="openEmailDrawer">
              {{ account?.email ? '换绑' : '绑定' }}
            </button>
            <button
              v-if="account?.email"
              type="button"
              class="btn btn--ghost btn--sm"
              @click="openEmailDrawer"
            >
              解绑
            </button>
          </div>
        </section>

        <section class="method-card">
          <span class="method-card__icon method-card__icon--gold"><AppIcon name="wechat" /></span>
          <div class="method-card__main">
            <h2>微信</h2>
            <p>{{ wechatBound ? '已绑定 · 可用于微信扫码登录' : '未绑定 · 可绑定后使用微信扫码登录' }}</p>
          </div>
          <div class="method-card__actions">
            <span class="badge" :class="wechatBound ? 'badge--success' : 'badge--outline'">
              {{ wechatBound ? '已绑定' : '未绑定' }}
            </span>
            <button type="button" class="btn btn--ghost btn--sm" @click="openWechatDrawer">
              {{ wechatBound ? '换绑' : '绑定' }}
            </button>
            <button
              v-if="wechatBound"
              type="button"
              class="btn btn--ghost btn--sm"
              @click="openWechatDrawer"
            >
              解绑
            </button>
          </div>
        </section>

        <div class="alert alert--note">
          <AppIcon name="info" />
          <div><span>账号必有密码，因此不会出现“解绑最后一个登录方式”的情况；换绑邮箱需验证新邮箱，换绑微信需重新扫码。</span></div>
        </div>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">安全建议</h2>
            </div>
          </div>
          <div class="card-body">
            <div class="security-list">
              <div class="security-item"><AppIcon name="check-circle" /><span>使用 8—64 位密码，不要与其他网站共用。</span></div>
              <div class="security-item"><AppIcon name="check-circle" /><span>绑定常用邮箱，便于接收验证码与安全通知。</span></div>
              <div class="security-item"><AppIcon name="check-circle" /><span>在公共电脑登录后，退出并关闭浏览器标签页。</span></div>
              <div class="security-item"><AppIcon name="check-circle" /><span>不要把验证码或微信扫码结果发给他人。</span></div>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">最近登录</h2>
              <p class="card-sub">审计事件 · 仅本人可见</p>
            </div>
          </div>
          <div class="card-body side-card__body--tight">
            <div v-if="eventsLoading" class="field-hint">正在加载登录记录…</div>
            <div v-else-if="recentEvents.length === 0" class="field-hint">暂无安全事件记录。</div>
            <div v-else class="login-list">
              <div v-for="event in recentEvents" :key="event.id" class="login-item">
                <AppIcon :name="event.method === 'wechat' ? 'wechat' : event.method === 'email' ? 'mail' : 'monitor'" />
                <div class="login-item__main">
                  <strong>
                    {{ eventLabel(event.event_type) }} · {{ event.success ? '成功' : '失败' }}
                  </strong>
                  <span>{{ formatTime(event.created_at) }} · {{ event.ip ?? '—' }} · {{ methodLabel(event.method) }}</span>
                </div>
              </div>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">账号说明</h2>
            </div>
          </div>
          <div class="card-body">
            <p class="field-hint">账号类型、姓名与学校由注册时确定；如需修改，请联系管理员。账号抽屉在本轮只读，不提供资料编辑。</p>
          </div>
        </section>
      </aside>
    </div>

    <AppDrawer
      v-model="emailDrawerOpen"
      :title="account?.email ? '换绑邮箱' : '绑定邮箱'"
      subtitle="需验证新邮箱 · 当前密码"
    >
      <label class="field">
        <span class="label">新邮箱</span>
        <input v-model="emailForm.email" class="input" type="email" placeholder="new@example.edu.cn">
      </label>
      <label class="field drawer-field">
        <span class="label">验证码</span>
        <span class="input-group">
          <input v-model="emailForm.code" class="input" inputmode="numeric" maxlength="6" placeholder="6 位数字">
          <button type="button" class="btn btn--secondary" :disabled="countdown > 0" @click="requestBindCode">
            {{ countdown > 0 ? `${countdown}s` : '发送验证码' }}
          </button>
        </span>
      </label>
      <label class="field drawer-field">
        <span class="label">当前密码</span>
        <input v-model="emailForm.password" class="input" type="password" placeholder="用于确认身份">
      </label>
      <div class="alert alert--info drawer-alert">
        <AppIcon name="info" />
        <div><span>换绑后旧邮箱立即不能用于登录；验证码 5 分钟内有效。</span></div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="emailDrawerOpen = false">取消</button>
        <button
          v-if="account?.email"
          type="button"
          class="btn btn--danger"
          @click="removeEmail"
        >
          解绑邮箱
        </button>
        <button type="button" class="btn btn--primary" :disabled="loading" @click="submitBindEmail">
          {{ loading ? '提交中…' : '确认绑定' }}
        </button>
      </template>
    </AppDrawer>

    <AppDrawer v-model="wechatDrawerOpen" title="绑定 / 换绑微信" subtitle="扫码后输入当前密码完成绑定">
      <div class="qr-box">
        <div class="qr-frame" aria-label="微信绑定二维码">
          <div class="qr-pattern" aria-hidden="true"></div>
          <span class="qr-scan" aria-hidden="true">三</span>
        </div>
        <span class="qr-status">{{ wechat.ticket ? '已扫码，请输入密码' : wechat.state ? '等待扫码' : '尚未生成二维码' }}</span>
        <div class="qr-actions">
          <button type="button" class="btn btn--secondary btn--sm" @click="startWechatBind">生成二维码</button>
          <button type="button" class="btn btn--ghost btn--sm" :disabled="!wechat.state" @click="confirmWechatBind">
            我已扫码
          </button>
        </div>
      </div>
      <label class="field drawer-field">
        <span class="label">当前密码</span>
        <input v-model="wechat.password" class="input" type="password" placeholder="用于确认身份">
      </label>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="wechatDrawerOpen = false">取消</button>
        <button v-if="wechatBound" type="button" class="btn btn--danger" @click="removeWechat">解绑微信</button>
        <button type="button" class="btn btn--primary" :disabled="!wechat.ticket" @click="submitBindWechat">
          确认绑定
        </button>
      </template>
    </AppDrawer>
  </div>
</template>

<style scoped>
.security-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 24px;
  align-items: start;
}

.security-main {
  display: grid;
  gap: 16px;
}

.account-hero {
  display: flex;
  align-items: center;
  gap: 18px;
  padding: 22px;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background:
    linear-gradient(135deg, rgba(42, 103, 88, 0.08), transparent 65%),
    var(--surface);
  box-shadow: var(--shadow-1);
}

.account-hero__main {
  min-width: 0;
  flex: 1;
}

.account-hero__main h1 {
  margin-top: 4px;
  font-size: 26px;
}

.account-hero__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 7px 14px;
  margin-top: 7px;
  color: var(--text-3);
  font-size: 10px;
}

.account-hero__meta span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.account-hero__meta [data-icon] > svg {
  width: 12px;
  height: 12px;
}

.method-card {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 16px 18px;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-1);
}

.method-card__icon {
  display: grid;
  width: 40px;
  height: 40px;
  flex: none;
  place-items: center;
  border-radius: var(--r-sm);
  background: var(--brand-soft);
  color: var(--brand);
}

.method-card__icon--gold {
  background: var(--gold-soft);
  color: var(--gold);
}

.method-card__icon--blue {
  background: var(--info-soft);
  color: var(--info);
}

.method-card__icon [data-icon] > svg {
  width: 18px;
  height: 18px;
}

.method-card__main {
  min-width: 0;
  flex: 1;
}

.method-card__main h2 {
  font-size: 16px;
}

.method-card__main p {
  margin-top: 3px;
  color: var(--text-3);
  font-size: 10px;
  line-height: 1.5;
}

.method-card__actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: none;
}

.method-section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
}

.method-section-head h2 {
  font-size: 20px;
}

.method-section-head span {
  color: var(--text-3);
  font-size: 9.5px;
}

.side-stack {
  display: grid;
  gap: 14px;
}

.side-card {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-1);
}

.side-card .card-head,
.side-card .card-body {
  padding: 16px 18px;
}

.side-card__body--tight {
  padding-top: 6px;
  padding-bottom: 6px;
}

.security-list {
  display: grid;
  gap: 8px;
}

.security-item {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  color: var(--text-2);
  font-size: 9.5px;
  line-height: 1.6;
}

.security-item [data-icon] > svg {
  width: 13px;
  height: 13px;
  flex: none;
  margin-top: 1px;
  color: var(--success);
}

.login-list {
  display: grid;
  gap: 0;
}

.login-item {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  padding: 9px 0;
  border-bottom: 1px solid var(--line);
}

.login-item:last-child {
  border-bottom: 0;
}

.login-item [data-icon] > svg {
  width: 14px;
  height: 14px;
  margin-top: 1px;
  color: var(--text-3);
}

.login-item__main {
  min-width: 0;
  flex: 1;
}

.login-item__main strong {
  display: block;
  color: var(--text);
  font-size: 9.5px;
  font-weight: 600;
}

.login-item__main span {
  display: block;
  margin-top: 1px;
  color: var(--text-3);
  font-size: 8.5px;
  line-height: 1.5;
}

.drawer-field {
  margin-top: 14px;
}

.drawer-alert {
  margin-top: 16px;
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

.qr-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--warning);
  font-size: 10.5px;
}

.qr-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 6px;
}

@media (max-width: 1180px) {
  .security-layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .side-stack {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .side-stack {
    grid-template-columns: minmax(0, 1fr);
  }

  .method-card {
    flex-wrap: wrap;
  }

  .method-card__actions {
    width: 100%;
    margin-left: 54px;
  }
}
</style>
