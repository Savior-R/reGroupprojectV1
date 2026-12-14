import { expect, type APIRequestContext } from '@playwright/test'
import type { SeededAccount } from './seed'

export const PASSWORD = 'Passw0rd!23'

export interface E2EState {
  api: string
  adminNoSchool: SeededAccount
  adminWithSchool: SeededAccount
  teacher: SeededAccount
  student: SeededAccount
  school: { id: string; name: string }
  major: { id: string; name: string }
  klass: { id: string; grade: string; name: string }
}

export interface Account extends SeededAccount {
  accountId: string
}

export function auth(token: string) {
  return { Authorization: `Bearer ${token}` }
}

export function uniqueName(prefix: string) {
  return `${prefix}-${Date.now().toString(36)}-${Math.floor(Math.random() * 10000)}`
}

export async function loginAccount(
  request: APIRequestContext,
  api: string,
  username: string,
  password = PASSWORD,
): Promise<Account> {
  const response = await request.post(`${api}/api/v1/auth/login`, {
    data: { username, password },
  })
  if (!response.ok()) {
    throw new Error(`登录失败 ${username}: ${response.status()} ${await response.text()}`)
  }
  const body = (await response.json()) as { token: string; me: { account_id: string } }
  return { username, password, token: body.token, accountId: body.me.account_id }
}

export async function registerOrLogin(
  request: APIRequestContext,
  api: string,
  username: string,
  data: Record<string, unknown>,
): Promise<Account> {
  const register = await request.post(`${api}/api/v1/auth/register`, {
    data: { username, password: PASSWORD, ...data },
  })
  if (register.ok()) {
    const body = (await register.json()) as { token: string; me: { account_id: string } }
    return {
      username,
      password: PASSWORD,
      token: body.token,
      accountId: body.me.account_id,
    }
  }
  if (register.status() === 409 || register.status() === 400) {
    return loginAccount(request, api, username)
  }
  throw new Error(`注册失败 ${username}: ${register.status()} ${await register.text()}`)
}

export async function createCourse(
  request: APIRequestContext,
  api: string,
  token: string,
  name: string,
  majorIds: string[],
) {
  const response = await request.post(`${api}/api/v1/courses`, {
    headers: auth(token),
    data: {
      name,
      major_ids: majorIds,
      end_at: new Date(Date.now() + 30 * 24 * 3600 * 1000).toISOString(),
      description: 'E2E 全流程测试课程',
    },
  })
  expect(response.status(), await response.text()).toBe(201)
  return (await response.json()) as {
    id: string
    name: string
    school_id: string
    status: string
  }
}

export async function addStudentByClass(
  request: APIRequestContext,
  api: string,
  token: string,
  courseId: string,
  classId: string,
) {
  const response = await request.post(`${api}/api/v1/courses/${courseId}/students/class`, {
    headers: auth(token),
    data: { class_id: classId },
  })
  expect(response.ok(), await response.text()).toBeTruthy()
  return response
}

export function virtualStudentPayload(name: string) {
  return {
    name,
    avatar: 'avatar-01',
    personality_text: '认真听讲',
    activity: 0.5,
    question_rate: 0.5,
    ability: 0.5,
    attention_baseline: 0.5,
    discipline_probability: 0.5,
    seat_no: 1,
    sort_order: 1,
  }
}

export async function createFreeTask(
  request: APIRequestContext,
  api: string,
  token: string,
  courseId: string,
  topic: string,
) {
  const config = {
    mode: 'free',
    topic,
    textbook_version: '人教版',
    duration_recommended_seconds: 600,
    duration_max_seconds: 900,
    rubric_weights: {
      content: 30,
      expression: 20,
      interaction: 20,
      board: 15,
      time: 15,
    },
    virtual_students: [virtualStudentPayload('E2E虚拟学生')],
  }
  const materialText =
    '这是一份用于 E2E 全流程测试的参考材料。教师会依据本材料引导学生完成试讲与反思。'.repeat(6)
  const response = await request.post(`${api}/api/v1/courses/${courseId}/tasks`, {
    headers: auth(token),
    multipart: {
      config: {
        name: 'config.json',
        mimeType: 'application/json',
        buffer: Buffer.from(JSON.stringify(config), 'utf-8'),
      },
      material: {
        name: 'e2e-material.txt',
        mimeType: 'text/plain',
        buffer: Buffer.from(materialText, 'utf-8'),
      },
    },
  })
  expect(response.ok(), await response.text()).toBeTruthy()
  return (await response.json()) as {
    task_id: string
    course_id: string
    status: string
    topic: string
    mode: string
    published_questions: Array<{
      question_id: string
      stem: string
      answer_points?: string
    }>
  }
}

export async function createInterviewTask(
  request: APIRequestContext,
  api: string,
  token: string,
  courseId: string,
  topic: string,
  questionIds: string[],
  totalSeconds = 300,
) {
  const response = await request.post(`${api}/api/v1/courses/${courseId}/tasks`, {
    headers: auth(token),
    data: {
      mode: 'interview',
      topic,
      duration_recommended_seconds: totalSeconds,
      duration_max_seconds: totalSeconds,
      rubric_weights: { content: 40, expression: 30, time: 30 },
      virtual_students: [],
      question_config: {
        question_ids: questionIds,
        total_duration_seconds: totalSeconds,
      },
    },
  })
  expect(response.ok(), await response.text()).toBeTruthy()
  return (await response.json()) as {
    task_id: string
    status: string
    published_questions: Array<{
      question_id: string
      stem: string
      answer_points?: string
    }>
  }
}

export async function createCategory(
  request: APIRequestContext,
  api: string,
  token: string,
  name: string,
) {
  const response = await request.post(`${api}/api/v1/question-bank/categories`, {
    headers: auth(token),
    data: { name },
  })
  expect(response.ok(), await response.text()).toBeTruthy()
  return (await response.json()) as { category_id: string; name: string }
}

export async function createQuestion(
  request: APIRequestContext,
  api: string,
  token: string,
  categoryId: string,
  stem: string,
  answerPoints: string,
) {
  const response = await request.post(`${api}/api/v1/question-bank/questions`, {
    headers: auth(token),
    data: { category_id: categoryId, stem, answer_points: answerPoints },
  })
  expect(response.ok(), await response.text()).toBeTruthy()
  return (await response.json()) as { question_id: string; stem: string }
}

export async function createTrainingTemplate(
  request: APIRequestContext,
  api: string,
  token: string,
  name: string,
  topic: string,
) {
  const response = await request.post(`${api}/api/v1/training/my-templates`, {
    headers: auth(token),
    data: { name, training_level: 'progressive', topic },
  })
  expect(response.ok(), await response.text()).toBeTruthy()
  return (await response.json()) as {
    template_id: string
    name: string
    status: string
    owner_role: string
  }
}

export async function publishTemplate(
  request: APIRequestContext,
  api: string,
  token: string,
  templateId: string,
  courseId: string,
) {
  const response = await request.post(
    `${api}/api/v1/training/my-templates/${templateId}/publications`,
    { headers: auth(token), data: { course_id: courseId } },
  )
  expect(response.ok(), await response.text()).toBeTruthy()
  return (await response.json()) as { publication_id: string; status: string }
}

export interface SchoolBSeed {
  admin: Account
  teacher: Account
  student: Account
  schoolId: string
  majorId: string
  classId: string
}

/** 幂等创建学校 B（跨校隔离场景用）。 */
export async function ensureSchoolB(
  request: APIRequestContext,
  api: string,
): Promise<SchoolBSeed> {
  const admin = await registerOrLogin(request, api, 'E2E学校B管理员', {
    account_type: 'admin',
  })
  let adminToken = admin.token
  let schoolId: string | null = null
  const createSchool = await request.post(`${api}/api/v1/admin/schools`, {
    headers: auth(adminToken),
    data: { name: 'E2E测试第二小学' },
  })
  if (createSchool.ok()) {
    const body = (await createSchool.json()) as {
      school: { school_id: string }
      token: string
    }
    adminToken = body.token
    schoolId = body.school.school_id
  } else {
    const current = await request.get(`${api}/api/v1/admin/school`, {
      headers: auth(adminToken),
    })
    expect(current.ok(), await current.text()).toBeTruthy()
    schoolId = ((await current.json()) as { school_id: string }).school_id
  }
  expect(schoolId).toBeTruthy()

  const majorsResponse = await request.get(`${api}/api/v1/admin/majors`, {
    headers: auth(adminToken),
  })
  const majors = (await majorsResponse.json()) as Array<{ id: string; name: string }>
  let major = majors.find((m) => m.name === 'E2E学校B专业')
  if (!major) {
    const created = await request.post(`${api}/api/v1/admin/majors`, {
      headers: auth(adminToken),
      data: { name: 'E2E学校B专业' },
    })
    expect(created.status(), await created.text()).toBe(201)
    major = (await created.json()) as { id: string; name: string }
  }

  const classesResponse = await request.get(`${api}/api/v1/admin/classes?grade=2024`, {
    headers: auth(adminToken),
  })
  const classes = (await classesResponse.json()) as Array<{ id: string; name: string }>
  let klass = classes.find((c) => c.name === 'E2E学校B一班')
  if (!klass) {
    const created = await request.post(`${api}/api/v1/admin/classes`, {
      headers: auth(adminToken),
      data: { major_id: major.id, grade: '2024', name: 'E2E学校B一班' },
    })
    expect(created.status(), await created.text()).toBe(201)
    klass = (await created.json()) as { id: string; name: string }
  }

  const teacher = await registerOrLogin(request, api, 'E2E学校B教师', {
    account_type: 'teacher',
    school_id: schoolId,
    major_ids: [major.id],
  })
  const student = await registerOrLogin(request, api, 'E2E学校B学生', {
    account_type: 'student',
    school_id: schoolId,
    class_id: klass.id,
  })
  return {
    admin: { ...admin, token: adminToken },
    teacher,
    student,
    schoolId: schoolId as string,
    majorId: major.id,
    classId: klass.id,
  }
}

function waitForWsAck(socket: any, commandId: string, timeoutMs = 5000) {
  return new Promise<void>((resolve, reject) => {
    const timer = setTimeout(
      () => reject(new Error(`WS ack timeout for ${commandId}`)),
      timeoutMs,
    )
    socket.onmessage = (event: { data: unknown }) => {
      const text = typeof event.data === 'string' ? event.data : String(event.data ?? '')
      let envelope: {
        type?: string
        payload?: { command_id?: string; ok?: boolean; code?: string; message?: string }
      }
      try {
        envelope = JSON.parse(text)
      } catch {
        return
      }
      const payload = envelope.payload ?? {}
      if (envelope.type === 'error' && payload.command_id === commandId) {
        clearTimeout(timer)
        reject(new Error(`WS error: ${payload.code ?? ''} ${payload.message ?? ''}`))
        return
      }
      if (
        envelope.type === 'server.ack' &&
        payload.command_id === commandId &&
        payload.ok === true
      ) {
        clearTimeout(timer)
        resolve()
      }
    }
  })
}

/**
 * 通过真实 WebSocket ticket 握手并发送 recording.ready，等待 server.ack。
 * 返回的 WebSocket 需在会话结束 / 断言完成后 close()。
 */
export async function markRecordingReady(
  request: APIRequestContext,
  api: string,
  sessionId: string,
  token: string,
  streams: string[] = ['camera', 'screen', 'audio'],
) {
  const ticketRes = await request.post(`${api}/api/v1/sessions/${sessionId}/ws-ticket`, {
    headers: auth(token),
  })
  expect(ticketRes.ok(), await ticketRes.text()).toBeTruthy()
  const { ticket } = (await ticketRes.json()) as { ticket: string }
  const wsUrl = `${api.replace(/^http/, 'ws')}/ws/v1/sessions/${sessionId}?ticket=${encodeURIComponent(ticket)}`
  const WebSocketCtor = (globalThis as unknown as { WebSocket: new (url: string) => any }).WebSocket
  const socket = new WebSocketCtor(wsUrl)
  await new Promise<void>((resolve, reject) => {
    socket.onopen = () => resolve()
    socket.onerror = () => reject(new Error('WebSocket handshake failed'))
  })
  const commandId = crypto.randomUUID()
  const ack = waitForWsAck(socket, commandId)
  socket.send(
    JSON.stringify({
      v: 1,
      type: 'recording.ready',
      command_id: commandId,
      payload: {
        streams: streams.map((stream) => ({ stream_type: stream, status: 'ready' })),
      },
    }),
  )
  await ack
  return socket
}

/** 在已连接的控制 WebSocket 上发送 session.start（M3 主路径），等待 server.ack。 */
export async function startSessionViaWs(socket: any) {
  const commandId = crypto.randomUUID()
  const ack = waitForWsAck(socket, commandId)
  socket.send(
    JSON.stringify({
      v: 1,
      type: 'session.start',
      command_id: commandId,
      payload: {},
    }),
  )
  await ack
}
