import { apiClient } from './client'

/**
 * M9 消息与通知 API（docs/design/02 §4.8、17 §4）。
 * 后端 JSON 为 snake_case；这里只声明契约字段，页面层做展示转换。
 */

export type ChatRole = 'student' | 'teacher' | 'admin' | 'unknown'

export interface SharedCourse {
  id: string
  name: string
}

export interface ChatContact {
  account_id: string
  username: string
  role: ChatRole
  shared_courses: SharedCourse[]
  online: boolean
}

export interface ChatMessage {
  id: string
  conversation_id: string
  sender_account_id: string
  body: string
  created_at: string
  read: boolean
}

export interface ChatConversation {
  id: string
  peer: ChatContact
  course_id: string | null
  course_name: string | null
  last_message: ChatMessage | null
  last_message_at: string
  unread_count: number
}

export interface ChatOpenView {
  conversation: ChatConversation
  created: boolean
}

export interface ChatThread {
  items: ChatMessage[]
  has_more: boolean
}

export interface ChatWsTicket {
  ticket: string
  expires_at: string
}

export type NotificationType = 'message' | 'system'

export interface NotificationItem {
  id: string
  type: NotificationType
  title: string
  body: string
  link: string | null
  created_at: string
  read: boolean
  unread_count: number | null
  conversation_id: string | null
  actor_account_id: string | null
  actor_name: string | null
  actor_initial: string | null
}

export interface NotificationList {
  items: NotificationItem[]
  message_unread: number
  system_unread: number
  total_unread: number
}

export interface NotificationSummary {
  message_unread: number
  system_unread: number
  total_unread: number
}

export async function listContacts(q?: string, limit = 100): Promise<ChatContact[]> {
  const response = await apiClient.get<{ items: ChatContact[] }>('/chat/contacts', {
    params: { q: q?.trim() || undefined, limit },
  })
  return response.data.items
}

export async function listConversations(): Promise<ChatConversation[]> {
  const response = await apiClient.get<{ items: ChatConversation[] }>('/chat/conversations')
  return response.data.items
}

export async function openConversation(peerAccountId: string): Promise<ChatOpenView> {
  const response = await apiClient.post<ChatOpenView>('/chat/conversations', {
    peer_account_id: peerAccountId,
  })
  return response.data
}

export async function listMessages(
  conversationId: string,
  before?: string,
  limit = 50,
): Promise<ChatThread> {
  const response = await apiClient.get<ChatThread>(
    `/chat/conversations/${conversationId}/messages`,
    { params: { before, limit } },
  )
  return response.data
}

export async function sendMessage(
  conversationId: string,
  body: string,
  clientMessageId: string,
): Promise<ChatMessage> {
  const response = await apiClient.post<ChatMessage>(
    `/chat/conversations/${conversationId}/messages`,
    { body, client_message_id: clientMessageId },
  )
  return response.data
}

export async function markRead(conversationId: string): Promise<void> {
  await apiClient.post(`/chat/conversations/${conversationId}/read`)
}

export async function getChatWsTicket(): Promise<ChatWsTicket> {
  const response = await apiClient.post<ChatWsTicket>('/chat/ws-ticket')
  return response.data
}

export async function listNotifications(limit = 30): Promise<NotificationList> {
  const response = await apiClient.get<NotificationList>('/notifications', {
    params: { limit },
  })
  return response.data
}

export async function getNotificationSummary(): Promise<NotificationSummary> {
  const response = await apiClient.get<NotificationSummary>(
    '/notifications/unread-count',
  )
  return response.data
}

export async function markAllNotificationsRead(): Promise<void> {
  await apiClient.post('/notifications/read-all')
}

export async function markNotificationRead(notificationId: string): Promise<void> {
  await apiClient.post(`/notifications/${encodeURIComponent(notificationId)}/read`)
}
