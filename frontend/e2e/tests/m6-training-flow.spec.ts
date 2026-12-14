import { expect, test } from '@playwright/test'
import {
  addStudentByClass,
  auth,
  createCourse,
  createTrainingTemplate,
  markRecordingReady,
  publishTemplate,
  startSessionViaWs,
  uniqueName,
} from '../helpers/api'
import { loadState, loginAs } from '../helpers/seed'

/**
 * E2E-03 训练闭环（非录制 / 非评测部分）：
 * 教师个人模板 → 发布到课程 → 学生可见 / 详情 / 复制 → 下架后副本保留
 * → 学生基于模板与自由训练创建会话并结束 → 教师不能访问学生训练会话（隐私）。
 */
test.describe('E2E-03 训练模板与会话闭环', () => {
  test('模板发布、学生复制、会话生命周期与隐私边界', async ({ page, request }) => {
    const state = loadState()
    const course = await createCourse(
      request,
      state.api,
      state.teacher.token,
      uniqueName('E2E训练课程'),
      [state.major.id],
    )
    await addStudentByClass(
      request,
      state.api,
      state.teacher.token,
      course.id,
      state.klass.id,
    )

    const templateName = uniqueName('E2E训练模板')
    const topic = uniqueName('E2E训练课题')
    const template = await createTrainingTemplate(
      request,
      state.api,
      state.teacher.token,
      templateName,
      topic,
    )
    expect(template.owner_role).toBe('teacher')
    expect(template.status).toBe('active')

    const publication = await publishTemplate(
      request,
      state.api,
      state.teacher.token,
      template.template_id,
      course.id,
    )
    expect(publication.status).toBe('published')

    const duplicate = await request.post(
      `${state.api}/api/v1/training/my-templates/${template.template_id}/publications`,
      { headers: auth(state.teacher.token), data: { course_id: course.id } },
    )
    expect(duplicate.ok()).toBeFalsy()
    expect(((await duplicate.json()) as { code: string }).code).toBe(
      'TRAINING_PUBLICATION_EXISTS',
    )

    // 学生可见发布卡片与详情（不返回权重 / 参考材料正文）。
    const cards = (await (
      await request.get(
        `${state.api}/api/v1/student/training/templates?course_id=${course.id}&size=100`,
        { headers: auth(state.student.token) },
      )
    ).json()) as { items: Array<{ publication_id: string; name: string }> }
    expect(cards.items.some((item) => item.publication_id === publication.publication_id)).toBeTruthy()

    const detailRes = await request.get(
      `${state.api}/api/v1/student/training/templates/${publication.publication_id}`,
      { headers: auth(state.student.token) },
    )
    expect(detailRes.ok(), await detailRes.text()).toBeTruthy()
    const detailText = await detailRes.text()
    expect(detailText).not.toContain('weights')
    expect(detailText).not.toContain('reference_material')
    const detail = JSON.parse(detailText) as {
      publication_id: string
      name: string
      topic: string
      dimensions: string[]
    }
    expect(detail.name).toBe(templateName)
    expect(detail.topic).toBe(topic)
    expect(detail.dimensions).toEqual(
      expect.arrayContaining(['content', 'expression', 'interaction', 'board', 'time']),
    )

    // 学生复制教师模板到个人模板库。
    const copyRes = await request.post(`${state.api}/api/v1/training/my-templates/from-publication`, {
      headers: auth(state.student.token),
      data: { publication_id: publication.publication_id, name: uniqueName('E2E学生副本') },
    })
    expect(copyRes.ok(), await copyRes.text()).toBeTruthy()
    const copy = (await copyRes.json()) as {
      template_id: string
      owner_role: string
      source_type: string
      source_publication_id: string
    }
    expect(copy.owner_role).toBe('student')
    expect(copy.source_type).toBe('template')
    expect(copy.source_publication_id).toBe(publication.publication_id)

    // 基于个人模板创建训练会话 → 查询 → 结束。
    const sessionRes = await request.post(`${state.api}/api/v1/training/sessions`, {
      headers: auth(state.student.token),
      data: { template_id: copy.template_id, training_level: 'progressive' },
    })
    expect(sessionRes.ok(), await sessionRes.text()).toBeTruthy()
    const session = (await sessionRes.json()) as {
      session_id: string
      status: string
      template_id: string
    }
    expect(session.status).toBe('preparing')
    expect(session.template_id).toBe(copy.template_id)

    const readSession = await request.get(
      `${state.api}/api/v1/training/sessions/${session.session_id}`,
      { headers: auth(state.student.token) },
    )
    expect(readSession.ok(), await readSession.text()).toBeTruthy()

    // 训练课堂走 M3 控制 WebSocket 上报录制就绪，再通过 M3 REST start 进入 in_progress。
    const socket = await markRecordingReady(
      request,
      state.api,
      session.session_id,
      state.student.token,
    )
    try {
      await startSessionViaWs(socket)
      const end = await request.post(
        `${state.api}/api/v1/training/sessions/${session.session_id}/end`,
        { headers: auth(state.student.token) },
      )
      expect(end.ok(), await end.text()).toBeTruthy()
      expect(((await end.json()) as { status: string }).status).toBe('ended')
    } finally {
      socket.close()
    }

    // 自由训练会话同样可开始 / 结束。
    const freeRes = await request.post(`${state.api}/api/v1/training/sessions`, {
      headers: auth(state.student.token),
      data: { training_level: 'progressive', topic: '自由训练' },
    })
    expect(freeRes.ok(), await freeRes.text()).toBeTruthy()
    const freeSession = (await freeRes.json()) as { session_id: string; status: string }
    const freeSocket = await markRecordingReady(
      request,
      state.api,
      freeSession.session_id,
      state.student.token,
    )
    try {
      await startSessionViaWs(freeSocket)
      const freeEnd = await request.post(
        `${state.api}/api/v1/training/sessions/${freeSession.session_id}/end`,
        { headers: auth(state.student.token) },
      )
      expect(freeEnd.ok(), await freeEnd.text()).toBeTruthy()
      expect(((await freeEnd.json()) as { status: string }).status).toBe('ended')
    } finally {
      freeSocket.close()
    }

    // 隐私：教师不能访问学生训练会话 / 记录，也不能复制教师模板。
    const teacherReadStudent = await request.get(
      `${state.api}/api/v1/training/sessions/${session.session_id}`,
      { headers: auth(state.teacher.token) },
    )
    expect(teacherReadStudent.status()).toBe(403)
    expect(((await teacherReadStudent.json()) as { code: string }).code).toBe(
      'ROLE_NOT_ALLOWED',
    )
    const teacherRecords = await request.get(`${state.api}/api/v1/training/records`, {
      headers: auth(state.teacher.token),
    })
    expect(teacherRecords.status()).toBe(403)
    const teacherCopy = await request.post(
      `${state.api}/api/v1/training/my-templates/from-publication`,
      {
        headers: auth(state.teacher.token),
        data: { publication_id: publication.publication_id, name: '教师越权复制' },
      },
    )
    expect(teacherCopy.status()).toBe(403)

    // UI：教师模板页与学生训练首页可见。
    await loginAs(page, state.teacher)
    await page.goto('/teacher/training/templates')
    await expect(page.getByRole('heading', { name: '训练模板' })).toBeVisible()
    await expect(page.getByText(templateName).first()).toBeVisible()

    await loginAs(page, state.student)
    await page.goto('/student/training')
    await expect(page.getByRole('heading', { name: '训练', exact: true })).toBeVisible()
    await expect(page.getByText(templateName).first()).toBeVisible()

    // 教师下架后学生不可见；学生副本与详情保留。
    const unpublish = await request.post(
      `${state.api}/api/v1/training/publications/${publication.publication_id}/unpublish`,
      { headers: auth(state.teacher.token) },
    )
    expect(unpublish.status(), await unpublish.text()).toBe(204)
    const cardsAfter = (await (
      await request.get(
        `${state.api}/api/v1/student/training/templates?course_id=${course.id}&size=100`,
        { headers: auth(state.student.token) },
      )
    ).json()) as { items: Array<{ publication_id: string }> }
    expect(cardsAfter.items.map((item) => item.publication_id)).not.toContain(
      publication.publication_id,
    )
    const myTemplates = (await (
      await request.get(`${state.api}/api/v1/training/my-templates?size=100`, {
        headers: auth(state.student.token),
      })
    ).json()) as { items: Array<{ template_id: string; name: string }> }
    expect(myTemplates.items.map((item) => item.template_id)).toContain(copy.template_id)
    const copyDetail = await request.get(
      `${state.api}/api/v1/training/my-templates/${copy.template_id}`,
      { headers: auth(state.student.token) },
    )
    expect(copyDetail.ok(), await copyDetail.text()).toBeTruthy()
  })
})
