import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { routes } from '../../app/router'
import MessagesPage from './MessagesPage.vue'
import {
  getChatWsTicket,
  getNotificationSummary,
  listContacts,
  listConversations,
  listMessages,
  markRead,
  openConversation,
  sendMessage,
} from '../../api/chat'
import type { ChatConversation, ChatMessage } from '../../api/chat'

vi.mock('../../api/chat', () => ({
  getChatWsTicket: vi.fn(),
  getNotificationSummary: vi.fn(),
  listNotifications: vi.fn(),
  markAllNotificationsRead: vi.fn(),
  listContacts: vi.fn(),
  listConversations: vi.fn(),
  listMessages: vi.fn(),
  markRead: vi.fn(),
  openConversation: vi.fn(),
  sendMessage: vi.fn(),
}))

class FakeWebSocket {
  onopen: (() => void) | null = null
  onmessage: ((event: { data: string }) => void) | null = null
  onclose: (() => void) | null = null
  onerror: (() => void) | null = null
  url: string

  constructor(url: string) {
    this.url = url
  }

  close(): void {}
}

const peer = {
  account_id: 'peer-1',
  username: '王宁',
  role: 'teacher' as const,
  shared_courses: [{ id: 'course-1', name: '语文教学论' }],
  online: true,
}

function conversation(id: string, name: string, unread: number): ChatConversation {
  return {
    id,
    peer: { ...peer, account_id: `peer-${id}`, username: name },
    course_id: 'course-1',
    course_name: '语文教学论',
    last_message: null,
    last_message_at: '2026-12-05T10:00:00Z',
    unread_count: unread,
  }
}

function message(id: string, sender: string, body: string): ChatMessage {
  return {
    id,
    conversation_id: 'conv-1',
    sender_account_id: sender,
    body,
    created_at: '2026-12-05T10:00:00Z',
    read: true,
  }
}

async function mountPage(): Promise<ReturnType<typeof mount>> {
  const router = createRouter({ history: createMemoryHistory(), routes })
  await router.push('/messages')
  await router.isReady()
  const wrapper = mount(MessagesPage, {
    global: { plugins: [router, createPinia()] },
  })
  await flushPromises()
  await flushPromises()
  return wrapper
}

describe('MessagesPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.stubGlobal('WebSocket', FakeWebSocket)
    vi.mocked(getChatWsTicket).mockResolvedValue({
      ticket: 'ticket-1',
      expires_at: '2026-12-05T10:01:00Z',
    })
    vi.mocked(getNotificationSummary).mockResolvedValue({
      message_unread: 2,
      system_unread: 0,
      total_unread: 2,
    })
    vi.mocked(listConversations).mockResolvedValue([
      conversation('conv-1', '王宁', 2),
      conversation('conv-2', '李静', 0),
    ])
    vi.mocked(listMessages).mockResolvedValue({
      items: [message('m1', 'peer-conv-1', '你好老师')],
      has_more: false,
    })
    vi.mocked(markRead).mockResolvedValue()
    vi.mocked(listContacts).mockResolvedValue([peer])
    vi.mocked(openConversation).mockResolvedValue({
      conversation: conversation('conv-1', '王宁', 0),
      created: false,
    })
    vi.mocked(sendMessage).mockResolvedValue(
      message('m2', 'me', '收到，谢谢老师'),
    )
  })

  it('renders conversations and loads the first thread', async () => {
    const wrapper = await mountPage()
    expect(wrapper.findAll('.conversation')).toHaveLength(2)
    expect(wrapper.find('.chat-thread__name').text()).toBe('王宁')
    expect(wrapper.find('.message__bubble').text()).toBe('你好老师')
  })

  it('switches conversation and sends a text message', async () => {
    const wrapper = await mountPage()
    await wrapper.findAll('.conversation')[1].trigger('click')
    await flushPromises()
    expect(wrapper.find('.chat-thread__name').text()).toBe('李静')

    const textarea = wrapper.find('.chat-composer textarea')
    await textarea.setValue('收到，谢谢老师')
    await wrapper.find('.chat-composer .btn--primary').trigger('click')
    await flushPromises()

    expect(sendMessage).toHaveBeenCalledWith(
      'conv-2',
      '收到，谢谢老师',
      expect.any(String),
    )
  })

  it('opens the contact picker and starts a chat', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.head-actions .btn--primary').trigger('click')
    await flushPromises()
    expect(listContacts).toHaveBeenCalled()
    expect(document.body.textContent).toContain('发起聊天')
    expect(document.body.textContent).toContain('语文教学论')
  })
})
