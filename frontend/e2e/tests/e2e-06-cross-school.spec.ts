import { expect, test, type APIResponse } from '@playwright/test'
import {
  addStudentByClass,
  auth,
  createCategory,
  createCourse,
  createFreeTask,
  createQuestion,
  createTrainingTemplate,
  ensureSchoolB,
  publishTemplate,
  uniqueName,
} from '../helpers/api'
import { loadState, loginAs } from '../helpers/seed'

/** 断言跨校访问被拒绝且不泄露资源内容。 */
async function expectCrossSchool(response: APIResponse, codes: string[] = ['CROSS_SCHOOL_ACCESS']) {
  expect(response.status()).toBe(403)
  const body = (await response.json()) as { code?: string }
  expect(codes).toContain(body.code ?? '')
}

/**
 * E2E-06 跨校隔离（10 §7.6）：学校 B 用户访问学校 A 的课程、任务、题库、
 * 训练模板 / 发布、评分配置与消息会话全部拒绝；列表不泄露学校 A 资源。
 */
test.describe('E2E-06 跨校隔离', () => {
  test('学校 B 用户无法访问学校 A 各模块资源', async ({ page, request }) => {
    const state = loadState()
    const courseAName = uniqueName('E2E学校A课程')
    const taskATopic = uniqueName('E2E学校A任务')
    const questionStem = uniqueName('E2E学校A题目')
    const templateAName = uniqueName('E2E学校A模板')

    const courseA = await createCourse(
      request,
      state.api,
      state.teacher.token,
      courseAName,
      [state.major.id],
    )
    await addStudentByClass(
      request,
      state.api,
      state.teacher.token,
      courseA.id,
      state.klass.id,
    )
    const taskA = await createFreeTask(
      request,
      state.api,
      state.teacher.token,
      courseA.id,
      taskATopic,
    )
    const categoryA = await createCategory(
      request,
      state.api,
      state.teacher.token,
      uniqueName('E2E学校A类别'),
    )
    const questionA = await createQuestion(
      request,
      state.api,
      state.teacher.token,
      categoryA.category_id,
      questionStem,
      '学校 A 的答案要点',
    )
    const templateA = await createTrainingTemplate(
      request,
      state.api,
      state.teacher.token,
      templateAName,
      uniqueName('E2E学校A课题'),
    )
    const publicationA = await publishTemplate(
      request,
      state.api,
      state.teacher.token,
      templateA.template_id,
      courseA.id,
    )

    const schoolB = await ensureSchoolB(request, state.api)
    const courseB = await createCourse(
      request,
      state.api,
      schoolB.teacher.token,
      uniqueName('E2E学校B课程'),
      [schoolB.majorId],
    )
    // 正向对照：学校 B 教师可以访问自己的课程。
    const ownCourse = await request.get(`${state.api}/api/v1/courses/${courseB.id}`, {
      headers: auth(schoolB.teacher.token),
    })
    expect(ownCourse.ok(), await ownCourse.text()).toBeTruthy()

    // M2 课程：详情 / 任务列表跨校拒绝；列表不泄露。
    await expectCrossSchool(
      await request.get(`${state.api}/api/v1/courses/${courseA.id}`, {
        headers: auth(schoolB.teacher.token),
      }),
    )
    await expectCrossSchool(
      await request.get(`${state.api}/api/v1/courses/${courseA.id}`, {
        headers: auth(schoolB.student.token),
      }),
    )
    await expectCrossSchool(
      await request.get(`${state.api}/api/v1/courses/${courseA.id}/tasks`, {
        headers: auth(schoolB.teacher.token),
      }),
    )
    const bTeacherCourses = (await (
      await request.get(`${state.api}/api/v1/courses?size=100`, {
        headers: auth(schoolB.teacher.token),
      })
    ).json()) as { items: Array<{ id: string; name: string }> }
    expect(bTeacherCourses.items.map((item) => item.id)).not.toContain(courseA.id)
    const bStudentCourses = (await (
      await request.get(`${state.api}/api/v1/courses?scope=joined&size=100`, {
        headers: auth(schoolB.student.token),
      })
    ).json()) as { items: Array<{ id: string; name: string }> }
    expect(bStudentCourses.items.map((item) => item.id)).not.toContain(courseA.id)

    // M3 任务：学生 B 访问任务详情被拒，任务列表不泄露。
    const studentTaskA = await request.get(
      `${state.api}/api/v1/student/tasks/${taskA.task_id}`,
      { headers: auth(schoolB.student.token) },
    )
    expect(studentTaskA.status()).toBe(403)
    expect(['FORBIDDEN', 'CROSS_SCHOOL_ACCESS']).toContain(
      ((await studentTaskA.json()) as { code: string }).code,
    )
    const bStudentTasks = (await (
      await request.get(`${state.api}/api/v1/student/tasks?size=100`, {
        headers: auth(schoolB.student.token),
      })
    ).json()) as { items: Array<{ task_id: string }> }
    expect(bStudentTasks.items.map((item) => item.task_id)).not.toContain(taskA.task_id)

    // M5 题库：跨校编辑拒绝，列表不返回学校 A 题目。
    await expectCrossSchool(
      await request.patch(`${state.api}/api/v1/question-bank/questions/${questionA.question_id}`, {
        headers: auth(schoolB.teacher.token),
        data: { stem: '跨校修改尝试' },
      }),
    )
    const bQuestions = (await (
      await request.get(
        `${state.api}/api/v1/question-bank/questions?keyword=${encodeURIComponent(questionStem)}`,
        { headers: auth(schoolB.teacher.token) },
      )
    ).json()) as { items: Array<{ question_id: string; stem: string }> }
    expect(bQuestions.items.some((item) => item.question_id === questionA.question_id)).toBe(false)

    // M6 训练：B 教师发布模板到 A 课程被拒；B 学生访问 A 发布详情被拒。
    const templateB = await createTrainingTemplate(
      request,
      state.api,
      schoolB.teacher.token,
      uniqueName('E2E学校B模板'),
      uniqueName('E2E学校B课题'),
    )
    await expectCrossSchool(
      await request.post(
        `${state.api}/api/v1/training/my-templates/${templateB.template_id}/publications`,
        { headers: auth(schoolB.teacher.token), data: { course_id: courseA.id } },
      ),
    )
    await expectCrossSchool(
      await request.get(
        `${state.api}/api/v1/student/training/templates/${publicationA.publication_id}`,
        { headers: auth(schoolB.student.token) },
      ),
    )
    const bStudentTemplates = (await (
      await request.get(`${state.api}/api/v1/student/training/templates?size=100`, {
        headers: auth(schoolB.student.token),
      })
    ).json()) as { items: Array<{ publication_id: string }> }
    expect(bStudentTemplates.items.map((item) => item.publication_id)).not.toContain(
      publicationA.publication_id,
    )

    // M7 评分配置：跨校任务拒绝。
    await expectCrossSchool(
      await request.get(`${state.api}/api/v1/tasks/${taskA.task_id}/grading-config`, {
        headers: auth(schoolB.teacher.token),
      }),
    )

    // M9 消息：跨校无共享课程，不能发起会话。
    const crossChat = await request.post(`${state.api}/api/v1/chat/conversations`, {
      headers: auth(schoolB.student.token),
      data: { peer_account_id: state.teacher.accountId },
    })
    expect(crossChat.status()).toBe(403)
    expect(((await crossChat.json()) as { code: string }).code).toBe('CHAT_NOT_ELIGIBLE')

    // UI：学校 B 学生课程列表不出现学校 A 课程。
    await loginAs(page, schoolB.student)
    await page.goto('/courses')
    await expect(page.getByRole('heading', { name: '我的课程' })).toBeVisible()
    await expect(page.getByText(courseAName)).toHaveCount(0)
  })
})
