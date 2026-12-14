import { expect, test } from '@playwright/test'
import {
  addStudentByClass,
  auth,
  createCourse,
  createFreeTask,
  uniqueName,
} from '../helpers/api'
import { loadState, loginAs } from '../helpers/seed'

/**
 * M7 教师评测读路径 E2E（10 §6.9、§7.1 非提交部分）：
 * 评分配置懒创建 / 更新版本、评分名册、统计、排行榜、CSV 导出、
 * 学生成绩查询与角色 / 归档 / 跨校访问边界。
 */
test.describe('M7 评分配置、名册、统计与导出', () => {
  test('配置、名册、统计、排行榜与 CSV 导出', async ({ page, request }) => {
    const state = loadState()
    const course = await createCourse(
      request,
      state.api,
      state.teacher.token,
      uniqueName('E2E评分课程'),
      [state.major.id],
    )
    await addStudentByClass(
      request,
      state.api,
      state.teacher.token,
      course.id,
      state.klass.id,
    )
    const topic = uniqueName('E2E评分任务')
    const task = await createFreeTask(
      request,
      state.api,
      state.teacher.token,
      course.id,
      topic,
    )

    // 评分配置懒创建：默认 70/30、维度模式、版本 1、可编辑。
    const configRes = await request.get(`${state.api}/api/v1/tasks/${task.task_id}/grading-config`, {
      headers: auth(state.teacher.token),
    })
    expect(configRes.ok(), await configRes.text()).toBeTruthy()
    const config = (await configRes.json()) as {
      task_id: string
      ai_weight: number
      teacher_weight: number
      scoring_mode: string
      config_version: number
      can_edit: boolean
      has_scores: boolean
    }
    expect(config.task_id).toBe(task.task_id)
    expect(config.ai_weight).toBe(70)
    expect(config.teacher_weight).toBe(30)
    expect(config.scoring_mode).toBe('dimension')
    expect(config.config_version).toBe(1)
    expect(config.can_edit).toBe(true)
    expect(config.has_scores).toBe(false)

    // 更新为 60/40 总分模式（版本 1 → 仍为版本 1，因为首次更新前无持久化配置）。
    const updated = await request.put(`${state.api}/api/v1/tasks/${task.task_id}/grading-config`, {
      headers: auth(state.teacher.token),
      data: { ai_weight: 60, teacher_weight: 40, scoring_mode: 'total', config_version: 1 },
    })
    expect(updated.ok(), await updated.text()).toBeTruthy()
    const updatedConfig = (await updated.json()) as {
      ai_weight: number
      teacher_weight: number
      scoring_mode: string
      config_version: number
    }
    expect(updatedConfig.ai_weight).toBe(60)
    expect(updatedConfig.teacher_weight).toBe(40)
    expect(updatedConfig.scoring_mode).toBe('total')
    expect(updatedConfig.config_version).toBe(2)

    // 评分名册：已分配 1 人、未提交 1 人、无会话。
    const rosterRes = await request.get(
      `${state.api}/api/v1/tasks/${task.task_id}/grading-submissions?size=20`,
      { headers: auth(state.teacher.token) },
    )
    expect(rosterRes.ok(), await rosterRes.text()).toBeTruthy()
    const roster = (await rosterRes.json()) as {
      total: number
      summary: {
        assigned: number
        submitted: number
        not_submitted: number
        completed: number
      }
      items: Array<{
        student_id?: string
        student_account_id: string
        student_name: string
        submission_id: string | null
        session_status: string
      }>
    }
    expect(roster.total).toBe(1)
    expect(roster.summary.assigned).toBe(1)
    expect(roster.summary.submitted).toBe(0)
    expect(roster.summary.not_submitted).toBe(1)
    expect(roster.summary.completed).toBe(0)
    expect(roster.items[0]?.student_name).toBe(state.student.username)
    expect(roster.items[0]?.submission_id).toBeNull()

    // 统计 / 排行榜为空态数据。
    const statsRes = await request.get(`${state.api}/api/v1/tasks/${task.task_id}/stats`, {
      headers: auth(state.teacher.token),
    })
    expect(statsRes.ok(), await statsRes.text()).toBeTruthy()
    const stats = (await statsRes.json()) as {
      summary: {
        assigned: number
        submitted: number
        completed: number
        average_final: number | null
      }
      sample_sufficient: boolean
    }
    expect(stats.summary.assigned).toBe(1)
    expect(stats.summary.completed).toBe(0)
    expect(stats.summary.average_final).toBeNull()
    expect(stats.sample_sufficient).toBe(false)

    const leaderboardRes = await request.get(
      `${state.api}/api/v1/tasks/${task.task_id}/leaderboard`,
      { headers: auth(state.teacher.token) },
    )
    expect(leaderboardRes.ok(), await leaderboardRes.text()).toBeTruthy()
    const leaderboard = (await leaderboardRes.json()) as { items: unknown[]; total: number }
    expect(leaderboard.items).toHaveLength(0)
    expect(leaderboard.total).toBe(0)

    // CSV 导出：UTF-8 BOM、表头、未提交状态行。
    const exportRes = await request.get(`${state.api}/api/v1/tasks/${task.task_id}/export`, {
      headers: auth(state.teacher.token),
    })
    expect(exportRes.ok(), await exportRes.text()).toBeTruthy()
    const bytes = await exportRes.body()
    expect(bytes[0]).toBe(0xef)
    expect(bytes[1]).toBe(0xbb)
    expect(bytes[2]).toBe(0xbf)
    const csv = bytes.toString('utf-8')
    expect(csv).toContain('任务,课程,班级,学生姓名')
    expect(csv).toContain(topic)
    expect(csv).toContain(state.student.username)
    expect(csv).toContain('未提交')

    // 角色边界：教师不能查看学生成绩列表；管理员不能访问 M7 配置。
    const teacherStudentResults = await request.get(`${state.api}/api/v1/student/results`, {
      headers: auth(state.teacher.token),
    })
    expect(teacherStudentResults.status()).toBe(403)
    const adminConfig = await request.get(
      `${state.api}/api/v1/tasks/${task.task_id}/grading-config`,
      { headers: auth(state.adminWithSchool.token) },
    )
    expect(adminConfig.status()).toBe(403)

    // 学生成绩列表可访问；不存在的提交详情返回 404。
    const studentResults = await request.get(`${state.api}/api/v1/student/results`, {
      headers: auth(state.student.token),
    })
    expect(studentResults.ok(), await studentResults.text()).toBeTruthy()
    const missingDetail = await request.get(
      `${state.api}/api/v1/submissions/${crypto.randomUUID()}/result`,
      { headers: auth(state.student.token) },
    )
    expect(missingDetail.status()).toBe(404)

    // UI：任务评分页 / 任务统计页 / 课程统计页。
    await loginAs(page, state.teacher)
    await page.goto(`/teacher/courses/${course.id}/tasks/${task.task_id}/grading`)
    await expect(page.getByRole('heading', { name: /任务评分/ })).toBeVisible()
    await expect(page.getByText(state.student.username).first()).toBeVisible()
    await page.goto(`/teacher/courses/${course.id}/tasks/${task.task_id}/stats`)
    await expect(page.getByRole('heading', { name: /统计/ })).toBeVisible()
    await expect(page.getByText('暂无可统计成绩').first()).toBeVisible()
    await page.goto(`/teacher/courses/${course.id}/stats`)
    await expect(page.getByRole('heading', { name: '课程统计' })).toBeVisible()
  })
})
