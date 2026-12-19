<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import AppDrawer from '../../components/common/AppDrawer.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { querySystemAudit } from '../../api/systemAudit'
import type { AuditCategory, SystemAuditEntry } from '../../api/systemAudit'

/**
 * 系统管理员只读审计（16 §12 / 20 §3.3，/system/audit）：
 * 登录审计、课程审计、课堂事件三个只读页签；来源为业务库审计表，不是 Loki 运行日志。
 */
const TABS: Array<{ value: AuditCategory; label: string; desc: string }> = [
  {
    value: 'login',
    label: '登录审计',
    desc: '账号登录、绑定、解绑事件（auth_login_events）',
  },
  {
    value: 'course',
    label: '课程审计',
    desc: '课程创建、修改、归档与老师组成员变更（course_audit_logs）',
  },
  {
    value: 'classroom',
    label: '课堂事件',
    desc: '课堂 / 训练过程事件流（m3_classroom.events）',
  },
]
const RANGES = [
  { value: 'all', label: '全部时间', ms: 0 },
  { value: '24h', label: '最近 24 小时', ms: 24 * 60 * 60 * 1000 },
  { value: '7d', label: '最近 7 天', ms: 7 * 24 * 60 * 60 * 1000 },
  { value: '30d', label: '最近 30 天', ms: 30 * 24 * 60 * 60 * 1000 },
] as const

const LOGIN_EVENT_LABELS: Record<string, string> = {
  login: '登录',
  bind: '绑定',
  unbind: '解绑',
}
const COURSE_ACTION_LABELS: Record<string, string> = {
  COURSE_CREATED: '创建课程',
  COURSE_UPDATED: '修改课程',
  COURSE_ARCHIVED: '归档课程',
  COURSE_RESTORED: '恢复课程',
  TEACHER_ADDED: '新增老师',
  TEACHER_REMOVED: '移出老师',
}
const CLASSROOM_EVENT_LABELS: Record<string, string> = {
  'session.started': '课堂开始',
  'session.ended': '课堂结束',
  'session.failed': '会话失败',
  'session.time_tick': '课堂计时',
  'classroom.state_changed': '课堂阶段切换',
  'classroom.question_asked': '课堂提问',
  'student.hand_raised': '学生举手',
  'student.question': '学生提问',
  'teacher.intent_classified': '教师意图识别',
  'recording.ready_ack': '录制就绪',
  'perception.screen_changed': '画面变化',
}
const DETAIL_LABELS: Record<string, string> = {
  account_id: '账号 ID',
  event_type: '事件类型',
  method: '方式',
  provider: 'Provider',
  success: '结果',
  ip: 'IP',
  user_agent: 'User-Agent',
  course_id: '课程 ID',
  course_name: '课程名称',
  actor_account_id: '操作人账号 ID',
  action: '动作',
  session_id: '会话 ID',
  seq: '序号',
  type: '事件类型',
  actor: '操作者',
  target: '目标',
  student_username: '学生账号',
  session_type: '会话类型',
  mode: '模式',
  payload: '载荷 payload',
}

const category = ref<AuditCategory>('login')
const keyword = ref('')
const range = ref<'all' | '24h' | '7d' | '30d'>('all')
const entries = ref<SystemAuditEntry[]>([])
const loading = ref(false)
const error = ref('')
const lastRefreshed = ref<Date | null>(null)
const selected = ref<SystemAuditEntry | null>(null)
const drawerOpen = ref(false)
let requestSeq = 0

const activeTab = computed(() => TABS.find((tab) => tab.value === category.value) ?? TABS[0]!)
const fatalError = computed(() => entries.value.length === 0 && !!error.value)
const detailItems = computed(() => {
  if (!selected.value) {
    return []
  }
  return Object.entries(selected.value.detail ?? {})
})

function rangeParams(): { from?: string; to?: string } {
  const selectedRange = RANGES.find((item) => item.value === range.value)
  if (!selectedRange || selectedRange.ms === 0) {
    return {}
  }
  const now = new Date()
  return {
    from: new Date(now.getTime() - selectedRange.ms).toISOString(),
    to: now.toISOString(),
  }
}

async function fetchEntries(): Promise<void> {
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  try {
    const result = await querySystemAudit({
      category: category.value,
      keyword: keyword.value.trim() || undefined,
      limit: 100,
      ...rangeParams(),
    })
    if (seq !== requestSeq) {
      return
    }
    entries.value = result.entries
    lastRefreshed.value = new Date()
  } catch (cause) {
    if (seq !== requestSeq) {
      return
    }
    error.value = (cause as { message?: string }).message ?? '审计数据加载失败'
  } finally {
    if (seq === requestSeq) {
      loading.value = false
    }
  }
}

function selectCategory(next: AuditCategory): void {
  if (category.value === next) {
    return
  }
  category.value = next
}

function actionLabel(entry: SystemAuditEntry): string {
  if (entry.category === 'login') {
    return LOGIN_EVENT_LABELS[entry.action] ?? entry.action
  }
  if (entry.category === 'course') {
    return COURSE_ACTION_LABELS[entry.action] ?? entry.action
  }
  return CLASSROOM_EVENT_LABELS[entry.action] ?? entry.action
}

function detailHint(entry: SystemAuditEntry): string {
  if (entry.category === 'login') {
    const ip = entry.detail.ip
    return ip ? `IP ${String(ip)}` : '—'
  }
  if (entry.category === 'course') {
    const course = entry.detail.course_name
    return course ? String(course) : '—'
  }
  const sessionId = String(entry.detail.session_id ?? '')
  const seq = entry.detail.seq ?? '—'
  return `会话 ${sessionId.slice(0, 8) || '—'}… · #${String(seq)}`
}

function detailLabel(key: string): string {
  return DETAIL_LABELS[key] ?? key
}

function isComplex(value: unknown): boolean {
  return value !== null && typeof value === 'object'
}

function pretty(value: unknown): string {
  return JSON.stringify(value, null, 2)
}

function displayValue(value: unknown): string {
  if (value == null || value === '') {
    return '—'
  }
  if (typeof value === 'boolean') {
    return value ? '是' : '否'
  }
  return String(value)
}

function openDetail(entry: SystemAuditEntry): void {
  selected.value = entry
  drawerOpen.value = true
}

function formatTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return value
  }
  return date.toLocaleString('zh-CN', { hour12: false })
}

watch([category, range], () => {
  entries.value = []
  selected.value = null
  drawerOpen.value = false
  void fetchEntries()
})

onMounted(() => {
  void fetchEntries()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">SYSTEM / 操作审计</p>
        <h1 class="page-title">审计日志</h1>
        <p class="page-lead">
          只读查看登录审计、课程审计与课堂事件；数据来自业务库审计表，与 Loki 运行日志相互独立。
        </p>
      </div>
      <div class="head-actions audit-status">
        <span class="badge badge--neutral">只读视图</span>
        <span v-if="lastRefreshed" class="field-hint">
          最近刷新 {{ lastRefreshed.toLocaleTimeString('zh-CN', { hour12: false }) }}
        </span>
        <button type="button" class="btn btn--secondary btn--sm" @click="fetchEntries">
          刷新
        </button>
      </div>
    </header>

    <div class="audit-tabs" role="tablist" aria-label="审计类别">
      <button
        v-for="tab in TABS"
        :key="tab.value"
        type="button"
        role="tab"
        class="audit-tab"
        :class="{ 'audit-tab--active': category === tab.value }"
        :aria-selected="category === tab.value"
        @click="selectCategory(tab.value)"
      >
        <strong>{{ tab.label }}</strong>
        <span>{{ tab.desc }}</span>
      </button>
    </div>

    <section class="audit-toolbar">
      <label class="field audit-field audit-field--wide">
        <span class="label">关键字</span>
        <input
          v-model.trim="keyword"
          class="input"
          :placeholder="`搜索${activeTab.label}：账号 / 摘要 / 事件类型 / 载荷`"
          @keydown.enter="fetchEntries"
        >
      </label>
      <label class="field audit-field">
        <span class="label">时间范围</span>
        <select v-model="range" class="input">
          <option v-for="item in RANGES" :key="item.value" :value="item.value">
            {{ item.label }}
          </option>
        </select>
      </label>
      <button type="button" class="btn btn--primary btn--sm audit-search" @click="fetchEntries">
        查询
      </button>
      <span class="field-hint audit-count">
        共 {{ entries.length }} 条（最多显示 100 条）
      </span>
    </section>

    <section class="audit-panel">
      <LoadingState v-if="loading && entries.length === 0" text="正在加载审计记录…" />
      <ErrorState
        v-else-if="fatalError"
        title="审计数据不可用"
        :message="error"
        @retry="fetchEntries"
      />
      <EmptyState
        v-else-if="entries.length === 0"
        title="暂无审计记录"
        :description="`当前筛选条件下没有${activeTab.label}记录。`"
        icon="file"
      />
      <template v-else>
        <p v-if="error" class="audit-error">{{ error }}</p>
        <div class="audit-table-wrap">
          <table class="audit-table">
            <thead>
              <tr>
                <th>时间</th>
                <th>账号 / 操作者</th>
                <th>动作 / 事件</th>
                <th>摘要</th>
                <th>详情</th>
                <th></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="entry in entries" :key="entry.id">
                <td class="audit-table__time">{{ formatTime(entry.occurred_at) }}</td>
                <td class="audit-table__actor">{{ entry.actor }}</td>
                <td>
                  <span class="audit-action">{{ actionLabel(entry) }}</span>
                  <code class="audit-code">{{ entry.action }}</code>
                </td>
                <td class="audit-table__summary" :title="entry.summary">{{ entry.summary }}</td>
                <td class="audit-table__hint">{{ detailHint(entry) }}</td>
                <td class="audit-table__ops">
                  <button type="button" class="btn btn--ghost btn--sm" @click="openDetail(entry)">
                    详情
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </section>

    <AppDrawer v-model="drawerOpen" title="审计详情" :subtitle="selected ? actionLabel(selected) : ''">
      <div v-if="selected" class="audit-detail">
        <dl class="audit-detail__meta">
          <div><dt>时间</dt><dd>{{ formatTime(selected.occurred_at) }}</dd></div>
          <div><dt>类别</dt><dd>{{ activeTab.label }}</dd></div>
          <div><dt>账号 / 操作者</dt><dd>{{ selected.actor }}</dd></div>
          <div><dt>动作</dt><dd>{{ actionLabel(selected) }}（{{ selected.action }}）</dd></div>
          <div><dt>摘要</dt><dd>{{ selected.summary }}</dd></div>
          <div v-for="[key, value] in detailItems" :key="key">
            <dt>{{ detailLabel(key) }}</dt>
            <dd v-if="isComplex(value)">
              <pre class="audit-detail__json">{{ pretty(value) }}</pre>
            </dd>
            <dd v-else>{{ displayValue(value) }}</dd>
          </div>
        </dl>
      </div>
    </AppDrawer>
  </div>
</template>

<style scoped>
.audit-status {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.badge--neutral {
  background: #eef2f0;
  color: #3f5b52;
}

.audit-tabs {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin: 16px 0 12px;
}

.audit-tab {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid var(--line, #dfe7e3);
  border-radius: var(--r-lg, 12px);
  background: var(--surface, #fff);
  color: var(--text-2, #53645e);
  text-align: left;
  cursor: pointer;
}

.audit-tab strong {
  color: var(--text-1, #1e2e29);
  font-size: 14px;
}

.audit-tab span {
  font-size: 12px;
  line-height: 1.5;
}

.audit-tab--active {
  border-color: var(--accent, #2f6b58);
  box-shadow: 0 0 0 1px var(--accent, #2f6b58) inset;
}

.audit-toolbar {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  flex-wrap: wrap;
  margin: 0 0 14px;
  padding: 12px 14px;
  border: 1px solid var(--line, #dfe7e3);
  border-radius: var(--r-lg, 12px);
  background: var(--surface, #fff);
}

.audit-field {
  min-width: 160px;
  gap: 4px;
}

.audit-field--wide {
  flex: 1;
  min-width: 240px;
}

.audit-search {
  margin-bottom: 1px;
}

.audit-count {
  padding-bottom: 8px;
}

.audit-panel {
  border: 1px solid var(--line, #dfe7e3);
  border-radius: var(--r-lg, 12px);
  background: var(--surface, #fff);
  overflow: hidden;
}

.audit-error {
  margin: 0;
  padding: 10px 14px;
  color: #a33a2a;
  background: #fdf1ee;
  border-bottom: 1px solid #f2d6cf;
  font-size: 13px;
}

.audit-table-wrap {
  overflow: auto;
  max-height: calc(100vh - 360px);
}

.audit-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}

.audit-table th {
  position: sticky;
  top: 0;
  z-index: 1;
  padding: 10px 12px;
  background: #f6f9f7;
  color: var(--text-2, #53645e);
  font-weight: 600;
  text-align: left;
  white-space: nowrap;
  border-bottom: 1px solid var(--line, #dfe7e3);
}

.audit-table td {
  padding: 10px 12px;
  border-bottom: 1px solid #edf2ef;
  vertical-align: top;
}

.audit-table tbody tr:hover {
  background: #fafcfb;
}

.audit-table__time {
  white-space: nowrap;
  color: var(--text-2, #53645e);
  font-variant-numeric: tabular-nums;
}

.audit-table__actor {
  font-weight: 600;
  white-space: nowrap;
}

.audit-action {
  display: block;
  color: var(--text-1, #1e2e29);
  font-weight: 600;
}

.audit-code {
  display: inline-block;
  margin-top: 3px;
  padding: 1px 5px;
  border-radius: 4px;
  background: #eef4f1;
  color: #417061;
  font-size: 11px;
}

.audit-table__summary {
  max-width: 360px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.audit-table__hint {
  color: var(--text-2, #53645e);
  white-space: nowrap;
}

.audit-table__ops {
  white-space: nowrap;
  text-align: right;
}

.audit-detail__meta {
  display: grid;
  gap: 10px;
  margin: 0;
}

.audit-detail__meta > div {
  display: grid;
  grid-template-columns: 130px minmax(0, 1fr);
  gap: 10px;
}

.audit-detail__meta dt {
  color: var(--text-2, #53645e);
  font-size: 12px;
}

.audit-detail__meta dd {
  margin: 0;
  word-break: break-word;
}

.audit-detail__json {
  margin: 0;
  padding: 10px 12px;
  max-height: 320px;
  overflow: auto;
  border-radius: 8px;
  background: #10171e;
  color: #d7e0e8;
  font-size: 12px;
  line-height: 1.5;
}

@media (max-width: 820px) {
  .audit-tabs {
    grid-template-columns: 1fr;
  }
}
</style>
