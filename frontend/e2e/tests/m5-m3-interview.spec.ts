import { expect, test } from '@playwright/test'
import {
  addStudentByClass,
  auth,
  createCategory,
  createCourse,
  createInterviewTask,
  createQuestion,
  uniqueName,
} from '../helpers/api'
import { loadState, loginAs } from '../helpers/seed'

/**
 * M5 题库 + M3A 结构化面试任务快照（10 §6.3、§6.4、§7.2 非录制部分）。
 *
 * 覆盖：种子题库懒初始化、教师建类别 / 题目、学生 403、结构化面试建任务即发布、
 * 发布快照不受题库后续编辑 / 停用影响、学生详情不返回答案要点。
 */
test.describe('M5 题库与结构化面试任务快照', () => {
  test('题库管理、权限隔离与面试任务快照不可变', async ({ page, request }) => {
    const state = loadState()

    // 首次访问懒初始化种子题库（类别 > 0），再创建测试类别与两道题。
    const categoriesRes = await request.get(`${state.api}/api/v1/question-bank/categories`, {
      headers: auth(state.teacher.token),
    })
    expect(categoriesRes.ok(), await categoriesRes.text()).toBeTruthy()
    const seededCategories = (await categoriesRes.json()) as Array<{ category_id: string }>
    expect(seededCategories.length).toBeGreaterThanOrEqual(3)

    const categoryName = uniqueName('E2E面试类别')
    const category = await createCategory(request, state.api, state.teacher.token, categoryName)
    const stem1 = uniqueName('E2E结构化面试题一')
    const answer1 = `答案要点-${uniqueName('要点一')}`
    const stem2 = uniqueName('E2E结构化面试题二')
    const question1 = await createQuestion(
      request,
      state.api,
      state.teacher.token,
      category.category_id,
      stem1,
      answer1,
    )
    const question2 = await createQuestion(
      request,
      state.api,
      state.teacher.token,
      category.category_id,
      stem2,
      `答案要点-${uniqueName('要点二')}`,
    )

    const questions = (await (
      await request.get(`${state.api}/api/v1/question-bank/questions?keyword=${encodeURIComponent(stem1)}`, {
        headers: auth(state.teacher.token),
      })
    ).json()) as { items: Array<{ question_id: string; stem: string }> }
    expect(questions.items.some((item) => item.question_id === question1.question_id)).toBeTruthy()

    // 学生不能访问题库接口。
    const studentBank = await request.get(`${state.api}/api/v1/question-bank/questions`, {
      headers: auth(state.student.token),
    })
    expect(studentBank.status()).toBe(403)
    expect(((await studentBank.json()) as { code: string }).code).toBe('ROLE_NOT_ALLOWED')

    // 准备课程与学生，再创建结构化面试任务（1—10 题，总时长 = 建议 / 最大时长）。
    const course = await createCourse(
      request,
      state.api,
      state.teacher.token,
      uniqueName('E2E面试课程'),
      [state.major.id],
    )
    await addStudentByClass(
      request,
      state.api,
      state.teacher.token,
      course.id,
      state.klass.id,
    )
    const topic = uniqueName('E2E结构化面试')
    const task = await createInterviewTask(
      request,
      state.api,
      state.teacher.token,
      course.id,
      topic,
      [question1.question_id, question2.question_id],
      300,
    )
    expect(task.status).toBe('published')
    expect(task.published_questions).toHaveLength(2)
    expect(task.published_questions.map((item) => item.stem)).toContain(stem1)

    // 题库后续编辑 / 停用不影响已发布任务快照。
    const updatedStem = uniqueName('题目已更新')
    const updateQuestion = await request.patch(
      `${state.api}/api/v1/question-bank/questions/${question1.question_id}`,
      {
        headers: auth(state.teacher.token),
        data: { stem: updatedStem, answer_points: '更新后的答案要点', status: 'inactive' },
      },
    )
    expect(updateQuestion.ok(), await updateQuestion.text()).toBeTruthy()
    const updatedQuestion = (await updateQuestion.json()) as { status: string }
    expect(updatedQuestion.status).toBe('inactive')

    const taskSnapshot = (await (
      await request.get(`${state.api}/api/v1/tasks/${task.task_id}`, {
        headers: auth(state.teacher.token),
      })
    ).json()) as { published_questions: Array<{ question_id: string; stem: string }> }
    const snapshotQuestion = taskSnapshot.published_questions.find(
      (item) => item.question_id === question1.question_id,
    )
    expect(snapshotQuestion?.stem).toBe(stem1)

    // 学生任务详情可见题目数量，但不返回答案要点 / 权重 / 参考材料。
    const studentTaskRes = await request.get(
      `${state.api}/api/v1/student/tasks/${task.task_id}`,
      { headers: auth(state.student.token) },
    )
    expect(studentTaskRes.ok(), await studentTaskRes.text()).toBeTruthy()
    const studentTaskText = await studentTaskRes.text()
    expect(studentTaskText).not.toContain('answer_points')
    expect(studentTaskText).not.toContain(answer1)
    const studentTask = JSON.parse(studentTaskText) as {
      task_id: string
      topic: string
      question_count: number
    }
    expect(studentTask.task_id).toBe(task.task_id)
    expect(studentTask.topic).toBe(topic)
    expect(studentTask.question_count).toBe(2)

    // UI：教师题库页可访问，学生访问被重定向到 /403。
    await loginAs(page, state.teacher)
    await page.goto('/teacher/question-bank')
    await expect(page.getByRole('heading', { name: '结构化面试题库' })).toBeVisible()

    await loginAs(page, state.student)
    await page.goto('/teacher/question-bank')
    await expect(page).toHaveURL(/\/403$/)
  })
})
