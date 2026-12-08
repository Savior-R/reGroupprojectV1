<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import {
  listContacts,
  listConversations,
  listMessages,
  markRead,
  openConversation,
  sendMessage,
} from '../../api/chat'
import type {
  ChatContact,
  ChatConversation,
  ChatMessage,
} from '../../api/chat'
import { getToken } from '../../api/auth'
import { decodeJwt, hasRole } from '../../api/jwt'
import { useChatStore } from '../../stores/chat'
import { ApiError } from '../../types/api'

/** M9 消息中心（docs/design/17 §8；原型 docs/prototype/messages.html V1.6）。 */

type ChatFilter = 'all' | 'unread' | 'teacher' | 'student' | 'peer'

const route = useRoute()
const router = useRouter()
const chatStore = useChatStore()
const claims = computed(() => decodeJwt(getToken()))
const currentAccountId = computed(() => claims.value?.sub ?? '')

const conversations = ref<ChatConversation[]>([])
const contacts = ref<ChatContact[]>([])
const activeId = ref<string | null>(null)
const messages = ref<ChatMessage[]>([])
const loading = ref(true)
const messagesLoading = ref(false)
const errorMessage = ref('')
const search = ref('')
const filter = ref<ChatFilter>('all')
const composer = ref('')
const sending = ref(false)
const threadBody = ref<HTMLElement | null>(null)

const contactOpen = ref(false)
const contactSearch = ref('')
const contactsLoading = ref(false)

let loadToken = 0

const peerFilterLabel = computed(() =>
  hasRole(claims.value, 'student') ? '同学' : '同事',
)

const filters = computed(() => [
  { key: 'all' as const, label: '全部' },
  { key: 'unread' as const, label: '未读' },
  { key: 'teacher' as const, label: '教师' },
  { key: 'student' as const, label: '学生' },
  { key: 'peer' as const, label: peerFilterLabel.value },
])

const activeConversation = computed(
  () => conversations.value.find((item) => item.id === activeId.value) ?? null,
)

const unreadTotal = computed(() =>
  conversations.value.reduce((sum, item) => sum + item.unread_count, 0),
)

const visibleConversations = computed(() => {
  const query = search.value.trim().toLowerCase()
  return conversations.value.filter((item) => {
    if (filter.value === 'unread' && item.unread_count === 0) {
      return false
    }
    if (filter.value !== 'all' && filter.value !== 'unread') {
      if (item.peer.role !== filter.value) {
        return false
      }
    }
    if (!query) {
      return true
    }
    const haystack = [
      item.peer.username,
      item.course_name ?? '',
      item.last_message?.body ?? '',
    ].join(' ').toLowerCase()
    return haystack.includes(query)
  })
})

const messageGroups = computed(() => {
  const groups: Array<{ day: string; messages: ChatMessage[] }> = []
  for (const message of messages.value) {
    const day = dayLabel(message.created_at)
    const last = groups[groups.length - 1]
    if (!last || last.day !== day) {
      groups.push({ day, messages: [message] })
    } else {
      last.messages.push(message)
    }
  }
  return groups
})

const canSend = computed(
  () => Boolean(activeConversation.value) && composer.value.trim().length > 0 && !sending.value,
)

const filteredContacts = computed(() => {
  const query = contactSearch.value.trim().toLowerCase()
  if (!query) {
    return contacts.value
  }
  return contacts.value.filter((contact) =>
    [contact.username, roleLabel(contact.role), ...contact.shared_courses.map((course) => course.name)]
      .join(' ').toLowerCase().includes(query),
  )
})

const contactGroups = computed(() => {
  const groups = new Map<string, ChatContact[]>()
  for (const contact of filteredContacts.value) {
    const group = contact.shared_courses[0]?.name ?? '同校联系人'
    if (!groups.has(group)) {
      groups.set(group, [])
    }
    groups.get(group)?.push(contact)
  }
  return [...groups.entries()].map(([name, items]) => ({ name, items }))
})

function roleLabel(role: string): string {
  return ({ student: '学生', teacher: '教师', admin: '管理员', unknown: '用户' } as Record<string, string>)[role] ?? role
}

function avatarTone(role: string): string {
  return role === 'teacher' ? 'avatar--gold' : role === 'admin' ? 'avatar--blue' : 'avatar--cinnabar'
}

function initial(name: string | null | undefined): string {
  return (name ?? '?').trim().slice(0, 1) || '?'
}

function isOwn(message: ChatMessage): boolean {
  return message.sender_account_id === currentAccountId.value
}

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

function parseDate(value: string): Date {
  return new Date(value)
}

function formatTime(value: string | null | undefined): string {
  if (!value) {
    return ''
  }
  const date = parseDate(value)
  const now = new Date()
  if (sameDay(date, now)) {
    return `${pad(date.getHours())}:${pad(date.getMinutes())}`
  }
  const yesterday = new Date(now)
  yesterday.setDate(now.getDate() - 1)
  if (sameDay(date, yesterday)) {
    return '昨天'
  }
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function dayLabel(value: string): string {
  const date = parseDate(value)
  const now = new Date()
  if (sameDay(date, now)) {
    return '今天'
  }
  const yesterday = new Date(now)
  yesterday.setDate(now.getDate() - 1)
  if (sameDay(date, yesterday)) {
    return '昨天'
  }
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function sameDay(left: Date, right: Date): boolean {
  return left.getFullYear() === right.getFullYear()
    && left.getMonth() === right.getMonth()
    && left.getDate() === right.getDate()
}

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

function newClientId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `${Date.now()}-${Math.random().toString(16).slice(2)}`
}

async function scrollToBottom(): Promise<void> {
  await nextTick()
  await new Promise<void>((resolve) => {
    if (typeof requestAnimationFrame === 'function') {
      requestAnimationFrame(() => resolve())
    } else {
      setTimeout(resolve, 0)
    }
  })
  if (threadBody.value) {
    threadBody.value.scrollTop = threadBody.value.scrollHeight
  }
}

async function loadConversations(): Promise<void> {
  conversations.value = await listConversations()
}

function upsertConversation(conversation: ChatConversation): ChatConversation {
  const index = conversations.value.findIndex((item) => item.id === conversation.id)
  if (index >= 0) {
    conversations.value[index] = conversation
  } else {
    conversations.value.unshift(conversation)
  }
  return conversation
}

async function selectConversation(id: string): Promise<void> {
  const conversation = conversations.value.find((item) => item.id === id)
  if (!conversation) {
    return
  }
  activeId.value = id
  messages.value = []
  messagesLoading.value = true
  const token = ++loadToken
  try {
    const thread = await listMessages(id)
    if (token !== loadToken) {
      return
    }
    messages.value = thread.items
    void scrollToBottom()
    await markActiveRead()
  } catch (error) {
    if (token === loadToken) {
      errorMessage.value = errorText(error, '消息加载失败。')
    }
  } finally {
    if (token === loadToken) {
      messagesLoading.value = false
    }
  }
  if (String(route.query.conversation ?? '') !== id) {
    void router.replace({ query: { conversation: id } })
  }
}

async function markActiveRead(): Promise<void> {
  const conversation = activeConversation.value
  if (!conversation) {
    return
  }
  try {
    await markRead(conversation.id)
    conversation.unread_count = 0
    await chatStore.refreshSummary()
  } catch {
    // A read receipt is best-effort; the next list refresh corrects it.
  }
}

async function refreshConversations(): Promise<void> {
  try {
    await loadConversations()
    const active = activeConversation.value
    if (active) {
      active.unread_count = 0
    }
  } catch {
    // keep the current list on a transient refresh failure
  }
}

async function loadAll(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    await loadConversations()
    const requestedConversation = String(route.query.conversation ?? '')
    const requestedPeer = String(route.query.peer ?? '')
    let target: ChatConversation | null = null
    if (requestedConversation) {
      target = conversations.value.find((item) => item.id === requestedConversation) ?? null
    }
    if (!target && requestedPeer) {
      const opened = await openConversation(requestedPeer)
      target = upsertConversation(opened.conversation)
    }
    if (!target) {
      target = conversations.value[0] ?? null
    }
    if (target) {
      await selectConversation(target.id)
    }
  } catch (error) {
    errorMessage.value = errorText(error, '会话加载失败。')
  } finally {
    loading.value = false
  }
}

async function loadContacts(): Promise<void> {
  contactsLoading.value = true
  try {
    contacts.value = await listContacts()
  } catch (error) {
    ElMessage.error(errorText(error, '联系人加载失败。'))
  } finally {
    contactsLoading.value = false
  }
}

function openContacts(): void {
  contactOpen.value = true
  contactSearch.value = ''
  if (contacts.value.length === 0) {
    void loadContacts()
  }
}

async function startChat(contact: ChatContact): Promise<void> {
  try {
    const opened = await openConversation(contact.account_id)
    upsertConversation(opened.conversation)
    contactOpen.value = false
    await selectConversation(opened.conversation.id)
  } catch (error) {
    ElMessage.error(errorText(error, '无法发起会话。'))
  }
}

async function send(): Promise<void> {
  const conversation = activeConversation.value
  const body = composer.value.trim()
  if (!conversation || !body || sending.value) {
    return
  }
  sending.value = true
  try {
    const message = await sendMessage(conversation.id, body, newClientId())
    if (!messages.value.some((item) => item.id === message.id)) {
      messages.value.push(message)
    }
    conversation.last_message = message
    conversation.last_message_at = message.created_at
    conversation.unread_count = 0
    composer.value = ''
    void scrollToBottom()
    void refreshConversations()
    void chatStore.refreshSummary()
  } catch (error) {
    ElMessage.error(errorText(error, '消息发送失败。'))
  } finally {
    sending.value = false
  }
}

function onComposerKeydown(event: KeyboardEvent): void {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void send()
  }
}

function placeholder(message: string): void {
  ElMessage.info(message)
}

watch(
  () => chatStore.lastEvent,
  (event) => {
    if (!event) {
      return
    }
    if (event.type === 'message.created') {
      const inbound = event.message
      if (inbound && event.conversation_id === activeId.value) {
        if (!messages.value.some((item) => item.id === inbound.id)) {
          messages.value.push(inbound)
          void scrollToBottom()
        }
        if (inbound.sender_account_id !== currentAccountId.value) {
          void markActiveRead()
        }
      }
      void refreshConversations()
    } else if (event.type === 'connected') {
      void refreshConversations()
    } else if (event.type === 'conversation.read' && event.conversation_id === activeId.value) {
      messages.value = messages.value.map((message) =>
        isOwn(message) ? { ...message, read: true } : message,
      )
    }
  },
)

watch(
  () => route.query.conversation,
  (value) => {
    const id = typeof value === 'string' ? value : ''
    if (id && id !== activeId.value && !loading.value) {
      void selectConversation(id)
    }
  },
)

watch(
  () => route.query.peer,
  (value) => {
    const peer = typeof value === 'string' ? value : ''
    if (peer && !loading.value) {
      void (async () => {
        try {
          const opened = await openConversation(peer)
          upsertConversation(opened.conversation)
          await selectConversation(opened.conversation.id)
        } catch (error) {
          ElMessage.error(errorText(error, '无法发起会话。'))
        }
      })()
    }
  },
)

onMounted(() => {
  chatStore.connect()
  void loadAll()
})

onUnmounted(() => {
  loadToken += 1
})
</script>

<template>
  <div class="page messages-page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">COMMUNICATION / 消息</p>
        <h1 class="page-title">消息</h1>
        <p class="page-lead">
          与课程老师、同学保持联系。会话按课程归档，只对同校且有课程关系的用户开放；跨校不可见。
        </p>
      </div>
      <div class="head-actions">
        <span class="badge badge--outline">1:1 私聊</span>
        <button type="button" class="btn btn--primary" @click="openContacts">
          <AppIcon name="plus" />发起聊天
        </button>
      </div>
    </header>

    <LoadingState v-if="loading" text="会话加载中…" />
    <ErrorState
      v-else-if="errorMessage"
      title="消息加载失败"
      :message="errorMessage"
      @retry="loadAll"
    />

    <div v-else class="chat-shell card">
      <aside class="chat-side" aria-label="会话列表">
        <div class="chat-side__top">
          <label class="input-affix">
            <AppIcon name="search" />
            <input
              v-model="search"
              class="input"
              type="search"
              autocomplete="off"
              placeholder="搜索姓名、课程或消息"
              aria-label="搜索会话"
            >
          </label>
          <div class="chat-filters" role="group" aria-label="会话筛选">
            <button
              v-for="item in filters"
              :key="item.key"
              type="button"
              class="chip"
              :class="{ 'is-active': filter === item.key }"
              :aria-pressed="filter === item.key"
              @click="filter = item.key"
            >
              {{ item.label }}
              <span v-if="item.key === 'unread' && unreadTotal > 0" class="count-badge">
                {{ unreadTotal }}
              </span>
            </button>
          </div>
        </div>

        <div class="chat-side__list">
          <button
            v-for="conversation in visibleConversations"
            :key="conversation.id"
            type="button"
            class="conversation"
            :class="{
              'is-active': conversation.id === activeId,
              'is-unread': conversation.unread_count > 0,
            }"
            @click="selectConversation(conversation.id)"
          >
            <span class="conversation__avatar">
              <span class="avatar" :class="avatarTone(conversation.peer.role)">
                {{ initial(conversation.peer.username) }}
              </span>
              <span
                v-if="conversation.peer.online"
                class="conversation__online"
                aria-label="在线"
              />
            </span>
            <span class="conversation__main">
              <span class="conversation__top">
                <span class="conversation__name">{{ conversation.peer.username }}</span>
                <span class="conversation__role">{{ roleLabel(conversation.peer.role) }}</span>
              </span>
              <span class="conversation__preview">
                {{ conversation.last_message?.body || '开始一段新会话' }}
              </span>
            </span>
            <span class="conversation__meta">
              <span class="conversation__time">{{ formatTime(conversation.last_message_at) }}</span>
              <span v-if="conversation.unread_count > 0" class="count-badge">
                {{ conversation.unread_count }}
              </span>
            </span>
          </button>

          <EmptyState
            v-if="visibleConversations.length === 0"
            class="chat-empty"
            icon="message"
            title="没有匹配的会话"
            description="换一个关键词或筛选条件，或点右上角「发起聊天」选择联系人。"
          />
        </div>

        <div class="chat-side__foot">
          <AppIcon name="lock" />
          <span>消息仅本人与对方可见</span>
        </div>
      </aside>

      <section class="chat-thread" aria-label="当前会话">
        <header v-if="activeConversation" class="chat-thread__head">
          <div class="chat-thread__identity">
            <span class="conversation__avatar">
              <span class="avatar avatar--lg" :class="avatarTone(activeConversation.peer.role)">
                {{ initial(activeConversation.peer.username) }}
              </span>
              <span
                v-if="activeConversation.peer.online"
                class="conversation__online"
                aria-label="在线"
              />
            </span>
            <div>
              <div class="chat-thread__name-row">
                <span class="chat-thread__name">{{ activeConversation.peer.username }}</span>
                <router-link
                  v-if="activeConversation.course_id"
                  class="chip"
                  :to="`/courses/${activeConversation.course_id}`"
                >
                  <AppIcon name="book" />{{ activeConversation.course_name }}
                </router-link>
                <span v-else-if="activeConversation.course_name" class="chip chip--muted">
                  <AppIcon name="book" />{{ activeConversation.course_name }}
                </span>
              </div>
              <div class="chat-thread__meta">
                <span>
                  {{ roleLabel(activeConversation.peer.role) }} ·
                  {{ activeConversation.course_name || '同校' }}
                </span>
                <span v-if="activeConversation.peer.online" class="chat-thread__online">在线</span>
                <span v-else>离线</span>
              </div>
            </div>
          </div>
          <div class="chat-thread__actions">
            <router-link
              v-if="activeConversation.course_id"
              class="btn btn--ghost btn--sm"
              :to="`/courses/${activeConversation.course_id}`"
            >
              <AppIcon name="book" />查看课程
            </router-link>
            <button
              type="button"
              class="icon-btn"
              aria-label="会话设置"
              @click="placeholder('会话设置（免打扰 / 举报 / 清空记录）将在后续版本补充。')"
            >
              <AppIcon name="more" />
            </button>
          </div>
        </header>

        <div ref="threadBody" class="chat-thread__body" role="log" aria-live="polite">
          <template v-if="activeConversation">
            <div class="chat-system">
              <AppIcon name="lock" />
              <span>仅你与 {{ activeConversation.peer.username }} 可见</span>
            </div>
            <template v-for="group in messageGroups" :key="group.day">
              <div class="chat-day">{{ group.day }}</div>
              <div
                v-for="message in group.messages"
                :key="message.id"
                class="message"
                :class="{ 'message--out': isOwn(message) }"
              >
                <span
                  v-if="!isOwn(message)"
                  class="avatar avatar--sm"
                  :class="avatarTone(activeConversation.peer.role)"
                >
                  {{ initial(activeConversation.peer.username) }}
                </span>
                <div class="message__stack">
                  <div class="message__bubble">{{ message.body }}</div>
                  <div class="message__meta">
                    <span>{{ formatTime(message.created_at) }}</span>
                    <span v-if="isOwn(message) && message.read" class="message__status">· 已读</span>
                  </div>
                </div>
              </div>
            </template>
            <LoadingState v-if="messagesLoading" inline text="消息加载中…" />
          </template>
          <div v-else class="chat-thread__empty">
            <EmptyState
              icon="message"
              title="选择一个会话"
              description="从左侧选择联系人，或发起一段新的聊天。"
            />
          </div>
        </div>

        <footer class="chat-composer">
          <div class="chat-composer__tools">
            <button
              type="button"
              class="icon-btn"
              aria-label="发送附件"
              @click="placeholder('附件 / 图片发送尚未开放；本轮只支持文本消息。')"
            >
              <AppIcon name="paperclip" />
            </button>
            <button
              type="button"
              class="icon-btn"
              aria-label="插入表情"
              @click="placeholder('表情面板尚未开放；本轮只支持文本消息。')"
            >
              <AppIcon name="smile" />
            </button>
            <span class="chat-composer__hint">
              Enter 发送 · Shift + Enter 换行 · {{ composer.length }} / 2000
            </span>
          </div>
          <div class="chat-composer__row">
            <textarea
              v-model="composer"
              class="textarea"
              rows="2"
              maxlength="2000"
              placeholder="输入消息…"
              aria-label="消息内容"
              :disabled="!activeConversation"
              @keydown="onComposerKeydown"
            />
            <button
              type="button"
              class="btn btn--primary"
              :disabled="!canSend"
              @click="send"
            >
              <AppIcon name="send" />{{ sending ? '发送中…' : '发送' }}
            </button>
          </div>
        </footer>
      </section>
    </div>

    <AppModal
      v-model="contactOpen"
      title="发起聊天"
      subtitle="只显示同校且有课程关系的联系人；跨校账号不会出现在列表中。"
    >
      <label class="input-affix contact-search">
        <AppIcon name="search" />
        <input
          v-model="contactSearch"
          class="input"
          type="search"
          autocomplete="off"
          placeholder="搜索姓名、课程或角色"
          aria-label="搜索联系人"
        >
      </label>
      <LoadingState v-if="contactsLoading" inline text="联系人加载中…" />
      <div v-else class="contact-list">
        <template v-for="group in contactGroups" :key="group.name">
          <div class="contact-group__title">{{ group.name }}</div>
          <button
            v-for="contact in group.items"
            :key="contact.account_id"
            type="button"
            class="contact-row"
            @click="startChat(contact)"
          >
            <span class="avatar" :class="avatarTone(contact.role)">
              {{ initial(contact.username) }}
            </span>
            <span class="contact-row__main">
              <span class="contact-row__name">
                {{ contact.username }}
                <span class="conversation__role">{{ roleLabel(contact.role) }}</span>
              </span>
              <span class="contact-row__meta">
                {{ contact.shared_courses[0]?.name || '同校联系人' }} ·
                {{ contact.online ? '在线' : '离线' }}
              </span>
            </span>
            <span class="contact-row__go">发消息</span>
          </button>
        </template>
        <EmptyState
          v-if="contactGroups.length === 0"
          class="contact-empty"
          icon="search"
          title="没有匹配的联系人"
          description="只显示同校且有课程关系的用户；换一个关键词再试。"
        />
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="contactOpen = false">
          关闭
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/messages.css"></style>
