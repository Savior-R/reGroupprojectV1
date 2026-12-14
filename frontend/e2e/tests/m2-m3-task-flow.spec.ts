import { expect, test } from '@playwright/test'
import {
  addStudentByClass,
  auth,
  createCourse,
  createFreeTask,
  markRecordingReady,
  uniqueName,
} from '../helpers/api'
import { loadState, loginAs } from '../helpers/seed'

/**
 * E2E-01 课程任务闭环（非录制部分）：M2 建课加人 → M3A 创建即发布自由试讲
 * → 学生任务列表 / 详情（不泄露权重与材料）→ M3B 会话创建 / 开始 / 结束 / 取消
 * → 未上传录制禁止提交 → 关闭 / 软删除任务。
 */
test.describe('E2E-01 课程任务与会话生命周期', () => {
  test('教师发布自由试讲，学生查看并完成会话生命周期', async ({ page, request }) => {
    const state = loadState()
    const courseName = uniqueName('E2E任务课程')
    const topic = uniqueName('E2E自由试讲')
    const course = await createCourse(
      request,
      state.api,
      state.teacher.token,
      courseName,
      [state.major.id],
    )
    await addStudentByClass(
      request,
      state.api,
      state.teacher.token,
      course.id,
      state.klass.id,
    )

    const task = await createFreeTask(
      request,
      state.api,
      state.teacher.token,
      course.id,
      topic,
    )
    expect(task.topic).toBe(topic)
    expect(task.status).toBe('published')

    // 教师任务列表与学生任务列表均可见。
    const teacherTasks = (await (
      await request.get(`${state.api}/api/v1/courses/${course.id}/tasks?size=100`, {
        headers: auth(state.teacher.token),
      })
    ).json()) as { items: Array<{ task_id: string; topic: string; status: string }> }
    expect(teacherTasks.items.some((item) => item.task_id === task.task_id)).toBeTruthy()

    const studentTasks = (await (
      await request.get(`${state.api}/api/v1/student/tasks?size=100`, {
        headers: auth(state.student.token),
      })
    ).json()) as { items: Array<{ task_id: string; topic: string }> }
    expect(studentTasks.items.some((item) => item.task_id === task.task_id)).toBeTruthy()

    // 学生任务详情不返回权重、参考材料正文或答案要点。
    const detailRes = await request.get(`${state.api}/api/v1/student/tasks/${task.task_id}`, {
      headers: auth(state.student.token),
    })
    expect(detailRes.ok(), await detailRes.text()).toBeTruthy()
    const detailText = await detailRes.text()
    expect(detailText).not.toContain('rubric_weights')
    expect(detailText).not.toContain('reference_material')
    expect(detailText).not.toContain('answer_points')

    // 会话：创建 → 开始 → 结束；无录制提交被拒绝。
    const createSession = await request.post(
      `${state.api}/api/v1/tasks/${task.task_id}/sessions`,
      { headers: auth(state.student.token) },
    )
    expect(createSession.ok(), await createSession.text()).toBeTruthy()
    const session = (await createSession.json()) as {
      session_id: string
      status: string
    }
    expect(session.status).toBe('preparing')

    const getSession = await request.get(`${state.api}/api/v1/sessions/${session.session_id}`, {
      headers: auth(state.student.token),
    })
    expect(getSession.ok()).toBeTruthy()

    // 连接控制 WebSocket 并上报三路录制就绪（真实协议，不依赖 MinIO 媒体字节）。
    const socket = await markRecordingReady(
      request,
      state.api,
      session.session_id,
      state.student.token,
    )
    try {
      const start = await request.post(`${state.api}/api/v1/sessions/${session.session_id}/start`, {
        headers: auth(state.student.token),
      })
      expect(start.ok(), await start.text()).toBeTruthy()
      expect(((await start.json()) as { status: string }).status).toBe('in_progress')

      const end = await request.post(`${state.api}/api/v1/sessions/${session.session_id}/end`, {
        headers: auth(state.student.token),
      })
      expect(end.ok(), await end.text()).toBeTruthy()
      expect(((await end.json()) as { status: string }).status).toBe('ended')

      const submit = await request.post(`${state.api}/api/v1/sessions/${session.session_id}/submit`, {
        headers: auth(state.student.token),
      })
      expect(submit.ok()).toBeFalsy()
      expect(((await submit.json()) as { code: string }).code).toBe('RECORDING_INCOMPLETE')
    } finally {
      socket.close()
    }

    // 新会话可取消。
    const second = await request.post(
      `${state.api}/api/v1/tasks/${task.task_id}/sessions`,
      { headers: auth(state.student.token) },
    )
    expect(second.ok(), await second.text()).toBeTruthy()
    const secondSession = (await second.json()) as { session_id: string }
    const cancel = await request.post(
      `${state.api}/api/v1/sessions/${secondSession.session_id}/cancel`,
      { headers: auth(state.student.token) },
    )
    expect(cancel.status(), await cancel.text()).toBe(204)
    const cancelled = (await (
      await request.get(`${state.api}/api/v1/sessions/${secondSession.session_id}`, {
        headers: auth(state.student.token),
      })
    ).json()) as { status: string }
    expect(cancelled.status).toBe('cancelled')

    // 页面层：教师任务列表、学生任务列表 / 详情。
    await loginAs(page, state.teacher)
    await page.goto(`/teacher/courses/${course.id}/tasks`)
    await expect(page.getByRole('heading', { name: '课程任务' })).toBeVisible()
    await expect(page.getByText(topic).first()).toBeVisible()

    await loginAs(page, state.student)
    await page.goto('/student/tasks')
    await expect(page.getByRole('heading', { name: '我的任务' })).toBeVisible()
    await expect(page.getByText(topic).first()).toBeVisible()
    await page.goto(`/student/tasks/${task.task_id}`)
    await expect(page.getByRole('heading', { name: topic }).first()).toBeVisible()

    // 关闭任务后状态为 closed；无会话的新任务可软删除并从列表隐藏。
    const close = await request.post(`${state.api}/api/v1/tasks/${task.task_id}/close`, {
      headers: auth(state.teacher.token),
    })
    expect(close.ok(), await close.text()).toBeTruthy()
    expect(((await close.json()) as { status: string }).status).toBe('closed')

    const deletableTask = await createFreeTask(
      request,
      state.api,
      state.teacher.token,
      course.id,
      uniqueName('E2E待删除任务'),
    )
    const remove = await request.delete(
      `${state.api}/api/v1/tasks/${deletableTask.task_id}`,
      { headers: auth(state.teacher.token) },
    )
    expect(remove.status(), await remove.text()).toBe(204)
    const afterDelete = (await (
      await request.get(`${state.api}/api/v1/student/tasks?size=100`, {
        headers: auth(state.student.token),
      })
    ).json()) as { items: Array<{ task_id: string }> }
    expect(afterDelete.items.map((item) => item.task_id)).not.toContain(
      deletableTask.task_id,
    )
  })
})
