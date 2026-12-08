import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import {
  getChatWsTicket,
  getNotificationSummary,
  listNotifications,
  markAllNotificationsRead,
} from '../api/chat'
import type {
  ChatMessage,
  NotificationItem,
  NotificationSummary,
} from '../api/chat'
import { createLogger } from '../utils/logger'

const log = createLogger('chat')

export interface ChatRealtimeEvent {
  type: string
  conversation_id?: string
  message?: ChatMessage
  reader_account_id?: string
  unread_count?: number
}

/**
 * App-wide chat state: unread counters, notification list, and the push-only
 * `/ws/v1/chat` connection. REST remains the source of truth on reconnect.
 */
export const useChatStore = defineStore('chat', () => {
  const summary = ref<NotificationSummary>({
    message_unread: 0,
    system_unread: 0,
    total_unread: 0,
  })
  const notifications = ref<NotificationItem[]>([])
  const notificationsLoading = ref(false)
  const lastEvent = ref<ChatRealtimeEvent | null>(null)

  const totalUnread = computed(() => summary.value.total_unread)
  const messageUnread = computed(() => summary.value.message_unread)

  let socket: WebSocket | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let retryDelayMs = 1000
  let started = false

  async function refreshSummary(): Promise<void> {
    try {
      summary.value = await getNotificationSummary()
    } catch (error) {
      log.debug('notification_summary_failed', {
        error: error instanceof Error ? error.message : String(error),
      })
    }
  }

  async function loadNotifications(): Promise<void> {
    notificationsLoading.value = true
    try {
      const result = await listNotifications(30)
      notifications.value = result.items
      summary.value = {
        message_unread: result.message_unread,
        system_unread: result.system_unread,
        total_unread: result.total_unread,
      }
    } catch (error) {
      log.warn('notification_load_failed', {
        error: error instanceof Error ? error.message : String(error),
      })
    } finally {
      notificationsLoading.value = false
    }
  }

  async function markAllRead(): Promise<void> {
    await markAllNotificationsRead()
    summary.value = { message_unread: 0, system_unread: 0, total_unread: 0 }
    notifications.value = notifications.value.map((item) => ({ ...item, read: true }))
  }

  function socketUrl(ticket: string): string {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    return `${protocol}//${window.location.host}/ws/v1/chat?ticket=${encodeURIComponent(ticket)}`
  }

  function handleEvent(event: ChatRealtimeEvent): void {
    lastEvent.value = event
    if (event.type === 'message.created') {
      void refreshSummary()
      if (notifications.value.length > 0) {
        void loadNotifications()
      }
    }
  }

  async function openSocket(): Promise<void> {
    if (!started || socket) {
      return
    }
    try {
      const ticket = await getChatWsTicket()
      if (!started) {
        return
      }
      const next = new WebSocket(socketUrl(ticket.ticket))
      socket = next
      next.onopen = () => {
        retryDelayMs = 1000
        log.debug('realtime_connected')
        void refreshSummary()
      }
      next.onmessage = (message) => {
        try {
          const event = JSON.parse(String(message.data)) as ChatRealtimeEvent
          handleEvent(event)
        } catch {
          log.debug('realtime_message_invalid')
        }
      }
      next.onclose = () => {
        if (socket === next) {
          socket = null
        }
        scheduleReconnect()
      }
      next.onerror = () => {
        next.close()
      }
    } catch (error) {
      log.warn('realtime_ticket_failed', {
        error: error instanceof Error ? error.message : String(error),
      })
      scheduleReconnect()
    }
  }

  function scheduleReconnect(): void {
    if (!started || reconnectTimer) {
      return
    }
    const delay = retryDelayMs
    retryDelayMs = Math.min(retryDelayMs * 2, 30_000)
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null
      void openSocket()
    }, delay)
  }

  function connect(): void {
    if (started) {
      return
    }
    started = true
    void refreshSummary()
    void openSocket()
  }

  function disconnect(): void {
    started = false
    if (reconnectTimer) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (socket) {
      socket.onclose = null
      socket.close()
      socket = null
    }
  }

  function reset(): void {
    disconnect()
    summary.value = { message_unread: 0, system_unread: 0, total_unread: 0 }
    notifications.value = []
    lastEvent.value = null
  }

  return {
    summary,
    notifications,
    notificationsLoading,
    lastEvent,
    totalUnread,
    messageUnread,
    refreshSummary,
    loadNotifications,
    markAllRead,
    connect,
    disconnect,
    reset,
  }
})
