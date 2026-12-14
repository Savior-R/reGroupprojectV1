import { expect, test } from '@playwright/test'
import { addStudentByClass, auth, createCourse, uniqueName } from '../helpers/api'
import { loadState, loginAs } from '../helpers/seed'

/**
 * M9 消息与通知 E2E（10 §6.8A）：
 * 同课程师生可建会话、文本消息幂等、未读推进、通知中心、非参与者 404、自聊 403，
 * 以及消息中心页面发送 / 展示。
 */
test.describe('M9 消息与通知', () => {
  test('师生会话、消息幂等、未读通知与权限边界', async ({ page, request }) => {
    const state = loadState()
    const course = await createCourse(
      request,
      state.api,
      state.teacher.token,
      uniqueName('E2E消息课程'),
      [state.major.id],
    )
    await addStudentByClass(
      request,
      state.api,
      state.teacher.token,
      course.id,
      state.klass.id,
    )

    const studentContacts = (await (
      await request.get(`${state.api}/api/v1/chat/contacts`, {
        headers: auth(state.student.token),
      })
    ).json()) as { items: Array<{ account_id: string; username: string }> }
    expect(
      studentContacts.items.some((item) => item.account_id === state.teacher.accountId),
    ).toBeTruthy()

    const teacherContacts = (await (
      await request.get(`${state.api}/api/v1/chat/contacts`, {
        headers: auth(state.teacher.token),
      })
    ).json()) as { items: Array<{ account_id: string; username: string }> }
    expect(
      teacherContacts.items.some((item) => item.account_id === state.student.accountId),
    ).toBeTruthy()

    // 学生发起与教师的会话。
    const openRes = await request.post(`${state.api}/api/v1/chat/conversations`, {
      headers: auth(state.student.token),
      data: { peer_account_id: state.teacher.accountId },
    })
    expect(openRes.ok(), await openRes.text()).toBeTruthy()
    const opened = (await openRes.json()) as {
      conversation: { id: string }
      created: boolean
    }
    const conversationId = opened.conversation.id

    // 自己与自己不能建会话。
    const selfOpen = await request.post(`${state.api}/api/v1/chat/conversations`, {
      headers: auth(state.student.token),
      data: { peer_account_id: state.student.accountId },
    })
    expect(selfOpen.status()).toBe(403)
    expect(((await selfOpen.json()) as { code: string }).code).toBe('CHAT_NOT_ELIGIBLE')

    // 发送消息：相同 client_message_id 幂等，不重复插入。
    const body = uniqueName('E2E消息内容')
    const clientMessageId = crypto.randomUUID()
    const send = await request.post(
      `${state.api}/api/v1/chat/conversations/${conversationId}/messages`,
      {
        headers: auth(state.student.token),
        data: { body, client_message_id: clientMessageId },
      },
    )
    expect(send.status(), await send.text()).toBe(201)
    const message = (await send.json()) as {
      id: string
      conversation_id: string
      sender_account_id: string
      body: string
    }
    expect(message.body).toBe(body)
    expect(message.sender_account_id).toBe(state.student.accountId)

    const duplicateSend = await request.post(
      `${state.api}/api/v1/chat/conversations/${conversationId}/messages`,
      {
        headers: auth(state.student.token),
        data: { body, client_message_id: clientMessageId },
      },
    )
    expect(duplicateSend.status()).toBe(201)
    expect(((await duplicateSend.json()) as { id: string }).id).toBe(message.id)

    const thread = (await (
      await request.get(`${state.api}/api/v1/chat/conversations/${conversationId}/messages`, {
        headers: auth(state.student.token),
      })
    ).json()) as { items: Array<{ id: string; body: string }> }
    expect(thread.items.filter((item) => item.body === body)).toHaveLength(1)

    // 教师收到未读会话与通知；标记已读后未读清零。
    const teacherConversations = (await (
      await request.get(`${state.api}/api/v1/chat/conversations`, {
        headers: auth(state.teacher.token),
      })
    ).json()) as {
      items: Array<{ id: string; unread_count: number; peer: { account_id: string } }>
    }
    const teacherConversation = teacherConversations.items.find(
      (item) => item.id === conversationId,
    )
    expect(teacherConversation?.unread_count ?? 0).toBeGreaterThanOrEqual(1)
    expect(teacherConversation?.peer.account_id).toBe(state.student.accountId)

    const notifications = (await (
      await request.get(`${state.api}/api/v1/notifications`, {
        headers: auth(state.teacher.token),
      })
    ).json()) as {
      items: Array<{ type: string; conversation_id: string | null }>
      total_unread: number
    }
    expect(
      notifications.items.some(
        (item) => item.type === 'message' && item.conversation_id === conversationId,
      ),
    ).toBeTruthy()
    expect(notifications.total_unread).toBeGreaterThanOrEqual(1)

    const read = await request.post(
      `${state.api}/api/v1/chat/conversations/${conversationId}/read`,
      { headers: auth(state.teacher.token) },
    )
    expect(read.status(), await read.text()).toBe(204)
    const readAll = await request.post(`${state.api}/api/v1/notifications/read-all`, {
      headers: auth(state.teacher.token),
    })
    expect(readAll.status()).toBe(204)
    const unread = (await (
      await request.get(`${state.api}/api/v1/notifications/unread-count`, {
        headers: auth(state.teacher.token),
      })
    ).json()) as { total_unread: number }
    expect(unread.total_unread).toBe(0)

    // 非参与者不能读取会话消息（管理员不在此会话）。
    const adminRead = await request.get(
      `${state.api}/api/v1/chat/conversations/${conversationId}/messages`,
      { headers: auth(state.adminWithSchool.token) },
    )
    expect(adminRead.status()).toBe(404)

    // 页面层：学生打开消息页，看到教师会话并通过输入框发送消息。
    await loginAs(page, state.student)
    await page.goto('/messages')
    await expect(page.getByRole('heading', { name: '消息' })).toBeVisible()
    const conversationButton = page
      .locator('.conversation')
      .filter({ hasText: state.teacher.username })
      .first()
    await expect(conversationButton).toBeVisible()
    await conversationButton.click()
    const uiBody = uniqueName('E2E页面消息')
    await page.getByPlaceholder('输入消息…').fill(uiBody)
    await page.getByRole('button', { name: '发送', exact: true }).click()
    await expect(page.locator('.message__bubble').filter({ hasText: uiBody }).first()).toBeVisible()
  })
})
