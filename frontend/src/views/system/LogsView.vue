<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElOption, ElSelect } from 'element-plus'
import AppDrawer from '../../components/common/AppDrawer.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { queryLogs } from '../../api/logs'
import type { LogEntryView, LogLevel } from '../../api/logs'
import { countNewEntries, entryKey, mergeEntries } from './logsMerge'
import {
  formatLogEntry,
  isHealthCheckEntry,
  levelLabel,
  serviceLabel,
} from './logsFormat'

/**
 * 日志中心（16 §11 /system/logs，仅系统管理员）：
 * 服务 / 级别 / trace_id / 关键字 / 时间筛选，5 秒轮询，行详情与时间游标加载更早。
 */

const SERVICE_OPTIONS = [
  { value: 'app', label: 'Java app' },
  { value: 'ai', label: 'Python ai' },
  { value: 'eval-worker', label: '评测 worker' },
  { value: 'nginx', label: 'Nginx' },
  { value: 'postgres', label: 'PostgreSQL' },
  { value: 'redis', label: 'Redis' },
  { value: 'minio', label: 'MinIO' },
  { value: 'elasticsearch', label: 'Elasticsearch' },
  { value: 'kafka', label: 'Kafka' },
  { value: 'connect', label: 'Kafka Connect' },
  { value: 'search-indexer', label: 'Search indexer' },
]
const LEVELS: LogLevel[] = ['DEBUG', 'INFO', 'WARN', 'ERROR']
const RANGES = [
  { value: '15m', label: '最近 15 分钟', ms: 15 * 60 * 1000 },
  { value: '1h', label: '最近 1 小时', ms: 60 * 60 * 1000 },
  { value: '6h', label: '最近 6 小时', ms: 6 * 60 * 60 * 1000 },
  { value: '24h', label: '最近 24 小时', ms: 24 * 60 * 60 * 1000 },
  { value: '7d', label: '最近 7 天', ms: 7 * 24 * 60 * 60 * 1000 },
] as const

const services = ref<string[]>(['app', 'ai', 'eval-worker', 'nginx'])
const levels = ref<LogLevel[]>(['DEBUG', 'INFO', 'WARN', 'ERROR'])
const traceId = ref('')
const keyword = ref('')
const range = ref('1h')
const autoRefresh = ref(true)
const paused = ref(false)
const hideHealthChecks = ref(true)
const entries = ref<LogEntryView[]>([])
const loading = ref(false)
const loadingOlder = ref(false)
const error = ref('')
const lastRefreshed = ref<Date | null>(null)
const olderCursor = ref<string | null>(null)
const hasMoreOlder = ref(false)
const pendingNew = ref(0)
const selected = ref<LogEntryView | null>(null)
const drawerOpen = ref(false)
const logPanel = ref<HTMLElement | null>(null)
let timer: number | undefined

const rows = computed(() =>
  entries.value
    .map((entry) => ({ entry, view: formatLogEntry(entry) }))
    .filter(({ view }) => !hideHealthChecks.value || !view.isHealthCheck),
)
const hiddenCount = computed(() => entries.value.length - rows.value.length)
const selectedView = computed(() => (selected.value ? formatLogEntry(selected.value) : null))
const fatalError = computed(() => entries.value.length === 0 && !!error.value)

function rangeMs(): number {
  return RANGES.find((item) => item.value === range.value)?.ms ?? 60 * 60 * 1000
}

function queryParams(from?: string, to?: string) {
  return {
    service: services.value,
    level: levels.value.length === LEVELS.length ? undefined : levels.value,
    trace_id: traceId.value || undefined,
    keyword: keyword.value || undefined,
    from: from ?? new Date(Date.now() - rangeMs()).toISOString(),
    to: to ?? new Date().toISOString(),
    limit: 200,
  }
}

async function fetchLatest(mode: 'replace' | 'append'): Promise<void> {
  if (mode === 'replace') {
    loading.value = true
    error.value = ''
  }
  try {
    const result = await queryLogs(queryParams())
    if (mode === 'replace') {
      entries.value = result.entries
      pendingNew.value = 0
      olderCursor.value = result.next_to
      hasMoreOlder.value = result.has_more && result.next_to != null
    } else {
      const incoming = hideHealthChecks.value
        ? result.entries.filter((entry) => !isHealthCheckEntry(entry))
        : result.entries
      const freshCount = countNewEntries(entries.value, incoming)
      const panel = logPanel.value
      const previousHeight = panel?.scrollHeight ?? 0
      const previousTop = panel?.scrollTop ?? 0
      entries.value = mergeEntries(entries.value, result.entries)
      if (previousTop > 24) {
        await nextTick()
        if (panel) {
          panel.scrollTop = previousTop + Math.max(0, panel.scrollHeight - previousHeight)
        }
        if (freshCount > 0) {
          pendingNew.value += freshCount
        }
      }
    }
    lastRefreshed.value = new Date()
    error.value = ''
  } catch (cause) {
    error.value = (cause as { message?: string }).message ?? '日志加载失败'
  } finally {
    loading.value = false
  }
}

async function loadOlder(): Promise<void> {
  if (!olderCursor.value || !hasMoreOlder.value || loadingOlder.value) {
    return
  }
  loadingOlder.value = true
  try {
    const to = olderCursor.value
    const from = new Date(new Date(to).getTime() - rangeMs()).toISOString()
    const result = await queryLogs(queryParams(from, to))
    entries.value = mergeEntries(entries.value, result.entries)
    olderCursor.value = result.entries.length > 0 ? result.next_to : null
    hasMoreOlder.value = result.has_more && olderCursor.value != null
  } catch (cause) {
    error.value = (cause as { message?: string }).message ?? '加载更早日志失败'
  } finally {
    loadingOlder.value = false
  }
}

function resetAndLoad(): void {
  entries.value = []
  olderCursor.value = null
  hasMoreOlder.value = false
  pendingNew.value = 0
  void fetchLatest('replace')
}

function openEntry(entry: LogEntryView): void {
  selected.value = entry
  drawerOpen.value = true
}

function onlyTrace(entry: LogEntryView): void {
  if (!entry.trace_id) {
    return
  }
  traceId.value = entry.trace_id
  range.value = '24h'
  drawerOpen.value = false
}

async function copyTrace(): Promise<void> {
  if (selected.value?.trace_id) {
    await navigator.clipboard.writeText(selected.value.trace_id)
  }
}

function jumpToLatest(): void {
  pendingNew.value = 0
  if (logPanel.value) {
    logPanel.value.scrollTop = 0
  }
  void fetchLatest('replace')
}

function onScroll(): void {
  if (logPanel.value && logPanel.value.scrollTop < 24) {
    pendingNew.value = 0
  }
}

function levelClass(level: LogLevel | null): string {
  return level ? `log-row--${level.toLowerCase()}` : 'log-row--raw'
}

function formatTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return value
  }
  return date.toLocaleString('zh-CN', { hour12: false })
}

watch([services, levels, traceId, keyword, range], resetAndLoad, { deep: true })

onMounted(() => {
  void fetchLatest('replace')
  timer = window.setInterval(() => {
    if (autoRefresh.value && !paused.value && !drawerOpen.value
        && document.visibilityState === 'visible') {
      void fetchLatest('append')
    }
  }, 5000)
})

onUnmounted(() => {
  window.clearInterval(timer)
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">SYSTEM / 可观测性</p>
        <h1 class="page-title">日志中心</h1>
        <p class="page-lead">统一查看 Java、Python、Nginx 与基础设施容器日志，按服务、级别、trace_id 快速定位。</p>
      </div>
      <div class="head-actions log-status">
        <span class="badge" :class="error ? 'badge--danger' : 'badge--success'">
          {{ error ? '日志服务异常' : '日志服务正常' }}
        </span>
        <span v-if="lastRefreshed" class="field-hint">
          最近刷新 {{ lastRefreshed.toLocaleTimeString('zh-CN', { hour12: false }) }}
        </span>
        <button type="button" class="btn btn--secondary btn--sm" @click="paused = !paused">
          {{ paused ? '继续刷新' : '暂停刷新' }}
        </button>
        <button type="button" class="btn btn--secondary btn--sm" @click="fetchLatest('replace')">
          刷新
        </button>
      </div>
    </header>

    <section class="log-toolbar">
      <label class="field log-field">
        <span class="label">服务</span>
        <ElSelect v-model="services" multiple collapse-tags collapse-tags-tooltip placeholder="选择服务">
          <ElOption v-for="item in SERVICE_OPTIONS" :key="item.value" :label="item.label" :value="item.value" />
        </ElSelect>
      </label>
      <label class="field log-field">
        <span class="label">级别</span>
        <ElSelect v-model="levels" multiple collapse-tags placeholder="全部级别">
          <ElOption v-for="level in LEVELS" :key="level" :label="level" :value="level" />
        </ElSelect>
      </label>
      <label class="field log-field">
        <span class="label">trace_id</span>
        <input v-model.trim="traceId" class="input" placeholder="8f14e45fceea">
      </label>
      <label class="field log-field log-field--wide">
        <span class="label">关键字</span>
        <input v-model.trim="keyword" class="input" placeholder="错误信息 / 路径 / 事件名">
      </label>
      <label class="field log-field log-field--range">
        <span class="label">时间范围</span>
        <select v-model="range" class="input">
          <option v-for="item in RANGES" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </label>
      <label class="log-auto">
        <input v-model="autoRefresh" type="checkbox"> 自动刷新 5s
      </label>
      <label class="log-auto">
        <input v-model="hideHealthChecks" type="checkbox"> 隐藏健康检查
      </label>
    </section>

    <section ref="logPanel" class="log-console" @scroll="onScroll">
      <LoadingState v-if="loading && entries.length === 0" text="正在加载日志…" />
      <ErrorState
        v-else-if="fatalError"
        title="日志服务不可用"
        :message="error"
        @retry="fetchLatest('replace')"
      />
      <EmptyState
        v-else-if="entries.length === 0"
        title="暂无日志"
        description="当前时间范围内没有日志。"
        icon="file"
      />
      <div v-else class="log-rows">
        <p v-if="error" class="log-row-error">{{ error }}</p>
        <div
          v-for="row in rows"
          :key="entryKey(row.entry)"
          class="log-row"
          :class="levelClass(row.view.level)"
          role="button"
          tabindex="0"
          @click="openEntry(row.entry)"
          @keydown.enter="openEntry(row.entry)"
          @keydown.space.prevent="openEntry(row.entry)"
        >
          <span class="log-row__time">{{ formatTime(row.entry.timestamp) }}</span>
          <span class="log-row__service">{{ row.view.serviceLabel }}</span>
          <span class="log-row__level">{{ row.view.levelLabel }}</span>
          <button
            v-if="row.entry.trace_id"
            type="button"
            class="log-row__trace"
            title="只看该 trace"
            @click.stop="onlyTrace(row.entry)"
          >
            {{ row.entry.trace_id }}
          </button>
          <span v-else class="log-row__trace">—</span>
          <span class="log-row__message" :title="row.entry.message">{{ row.view.summary }}</span>
        </div>
      </div>

      <div class="log-footer">
        <button
          type="button"
          class="btn btn--ghost btn--sm"
          :disabled="!olderCursor || !hasMoreOlder || loadingOlder"
          @click="loadOlder"
        >
          {{ loadingOlder ? '加载中…' : '加载更早' }}
        </button>
        <span class="field-hint">
          显示 {{ rows.length }} 条<template v-if="hiddenCount > 0">（已隐藏 {{ hiddenCount }} 条健康检查）</template>
        </span>
        <button v-if="pendingNew > 0" type="button" class="btn btn--primary btn--sm" @click="jumpToLatest">
          有 {{ pendingNew }} 条新日志，跳到最新
        </button>
      </div>
    </section>

    <AppDrawer v-model="drawerOpen" title="日志详情" :subtitle="selected?.service">
      <div v-if="selected" class="log-detail">
        <dl class="log-detail__meta">
          <div><dt>时间</dt><dd>{{ formatTime(selected.timestamp) }}</dd></div>
          <div><dt>服务</dt><dd>{{ serviceLabel(selected.service) }}（{{ selected.service }}）</dd></div>
          <div><dt>输出</dt><dd>{{ selected.stream }}</dd></div>
          <div><dt>级别</dt><dd>{{ levelLabel(selectedView?.level ?? null) }}{{ selectedView?.level ? `（${selectedView.level}）` : '' }}</dd></div>
        </dl>
        <div class="log-detail__trace">
          <span class="label">trace_id</span>
          <code>{{ selected.trace_id ?? '—' }}</code>
          <button v-if="selected.trace_id" type="button" class="btn btn--ghost btn--sm" @click="copyTrace">复制</button>
          <button v-if="selected.trace_id" type="button" class="btn btn--secondary btn--sm" @click="onlyTrace(selected)">
            只看该 trace
          </button>
        </div>
        <div class="log-detail__summary">
          <span class="label">中文摘要</span>
          <p>{{ selectedView?.summary }}</p>
        </div>
        <span class="label">原始日志</span>
        <pre class="log-detail__message">{{ selected.message }}</pre>
      </div>
    </AppDrawer>
  </div>
</template>

<style scoped>
.log-status {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.log-toolbar {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  flex-wrap: wrap;
  margin: 14px 0;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
}

.log-field {
  min-width: 140px;
  gap: 4px;
}

.log-field--wide {
  flex: 1;
  min-width: 200px;
}

.log-field--range {
  min-width: 150px;
}

.log-auto {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding-bottom: 8px;
  color: var(--text-2);
  font-size: 12px;
  white-space: nowrap;
}

.log-console {
  overflow: auto;
  max-height: calc(100vh - 300px);
  border: 1px solid #1f2933;
  border-radius: var(--r-lg);
  background: #10171e;
  color: #d7e0e8;
  font-family: ui-monospace, SFMono-Regular, Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
}

.log-rows {
  min-width: 760px;
}

.log-row-error {
  margin: 0;
  padding: 8px 12px;
  color: #ffc857;
  background: rgba(255, 200, 87, 0.1);
  border-bottom: 1px solid rgba(255, 200, 87, 0.2);
}

.log-row {
  display: grid;
  grid-template-columns: 160px 72px 44px 128px minmax(280px, 1fr);
  gap: 8px;
  width: 100%;
  padding: 7px 12px;
  border: 0;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.log-row:hover {
  background: rgba(255, 255, 255, 0.05);
}

.log-row__time,
.log-row__trace {
  overflow: hidden;
  color: #8fa3b5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.log-row__service {
  color: #7fd1b9;
  font-weight: 600;
}

.log-row__level {
  color: #c9d6e2;
  font-weight: 700;
}

.log-row__trace {
  border: 0;
  background: transparent;
  padding: 0;
  text-align: left;
  text-decoration: underline;
  cursor: pointer;
}

.log-row__message {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.log-row--error .log-row__level { color: #ff7a7a; }
.log-row--warn .log-row__level { color: #ffc857; }
.log-row--info .log-row__level { color: #7fb3ff; }
.log-row--debug .log-row__level { color: #8c98a4; }
.log-row--raw .log-row__level { color: #8c98a4; }

.log-footer {
  position: sticky;
  bottom: 0;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  background: #10171e;
}

.log-detail__meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin: 0 0 14px;
}

.log-detail__meta dt {
  color: var(--text-3);
  font-size: 10px;
}

.log-detail__meta dd {
  margin: 2px 0 0;
  font-size: 12px;
}

.log-detail__trace {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.log-detail__trace code {
  padding: 3px 6px;
  border-radius: 4px;
  background: var(--surface-2);
}

.log-detail__summary {
  margin-bottom: 14px;
}

.log-detail__summary p {
  margin: 4px 0 0;
  padding: 10px 12px;
  border-radius: var(--r-sm);
  background: var(--surface-2);
  color: var(--text);
  font-size: 13px;
  line-height: 1.6;
  word-break: break-word;
}

.log-detail__message {
  overflow: auto;
  max-height: 50vh;
  margin: 4px 0 0;
  padding: 12px;
  border-radius: var(--r-sm);
  background: #10171e;
  color: #d7e0e8;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11.5px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
