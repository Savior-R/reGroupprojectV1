import { expect, test } from '@playwright/test'
import {
  addStudentByClass,
  auth,
  createCourse,
  registerOrLogin,
  uniqueName,
} from '../helpers/api'
import { loadState, loginAs } from '../helpers/seed'

/**
 * E2E-04 管理员组织 + M2 课程生命周期 / 归档（10 §6.2、§7.4、§7.5）。
 *
 * 覆盖：管理员建专业 / 班级、教师专业范围约束、管理员不能建课；
 * 教师建课、学生按班级加入、退出 / 重新加入、课程列表可见性；
 * 管理员归档 / 恢复课程、归档后停用新建任务与学生列表。
 */
test.describe('E2E-04 管理员组织与 M2 课程生命周期', () => {
  test('管理员创建专业 / 班级并约束教师专业范围', async ({ page, request }) => {
    const state = loadState()
    const majorName = uniqueName('E2E物理')
    const className = uniqueName('E2E物理一班')

    const majorRes = await request.post(`${state.api}/api/v1/admin/majors`, {
      headers: auth(state.adminWithSchool.token),
      data: { name: majorName },
    })
    expect(majorRes.status(), await majorRes.text()).toBe(201)
    const major = (await majorRes.json()) as { id: string; name: string }

    const classRes = await request.post(`${state.api}/api/v1/admin/classes`, {
      headers: auth(state.adminWithSchool.token),
      data: { major_id: major.id, grade: '2025', name: className },
    })
    expect(classRes.status(), await classRes.text()).toBe(201)

    const majors = (await (
      await request.get(`${state.api}/api/v1/admin/majors`, {
        headers: auth(state.adminWithSchool.token),
      })
    ).json()) as Array<{ id: string; name: string }>
    expect(majors.map((item) => item.name)).toContain(majorName)

    const classes = (await (
      await request.get(`${state.api}/api/v1/admin/classes?grade=2025`, {
        headers: auth(state.adminWithSchool.token),
      })
    ).json()) as Array<{ id: string; name: string }>
    expect(classes.map((item) => item.name)).toContain(className)

    // 管理员 / 学生不能建课；教师不能使用未配置给自己的专业建课。
    const adminCreate = await request.post(`${state.api}/api/v1/courses`, {
      headers: auth(state.adminWithSchool.token),
      data: { name: uniqueName('管理员课程'), major_ids: [state.major.id] },
    })
    expect(adminCreate.status()).toBe(403)
    expect(((await adminCreate.json()) as { code: string }).code).toBe('ROLE_NOT_ALLOWED')

    const outOfScope = await request.post(`${state.api}/api/v1/courses`, {
      headers: auth(state.teacher.token),
      data: { name: uniqueName('越权专业课程'), major_ids: [major.id] },
    })
    expect([400, 403, 422]).toContain(outOfScope.status())
    expect(((await outOfScope.json()) as { code: string }).code).toBe('COURSE_MAJOR_MISMATCH')

    const scopedTeacher = await registerOrLogin(
      request,
      state.api,
      uniqueName('E2E物理教师'),
      {
        account_type: 'teacher',
        school_id: state.school.id,
        major_ids: [major.id],
      },
    )
    const courseName = uniqueName('E2E物理课程')
    const courseRes = await request.post(`${state.api}/api/v1/courses`, {
      headers: auth(scopedTeacher.token),
      data: { name: courseName, major_ids: [major.id] },
    })
    expect(courseRes.status(), await courseRes.text()).toBe(201)

    // 管理端组织页展示新建专业 / 班级。
    await loginAs(page, state.adminWithSchool)
    await page.goto('/admin/org')
    await expect(page.getByRole('heading', { name: '学校与组织' })).toBeVisible()
    await expect(page.getByText(majorName).first()).toBeVisible()
    await expect(page.getByText(className).first()).toBeVisible()
  })

  test('课程创建、学生加入退出、教师列表与管理员归档恢复', async ({ page, request }) => {
    const state = loadState()
    const courseName = uniqueName('E2E课程生命周期')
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

    // 学生「我的课程」与教师授课课程包含新课程。
    const studentJoined = async () =>
      (await (
        await request.get(`${state.api}/api/v1/courses?scope=joined&size=100`, {
          headers: auth(state.student.token),
        })
      ).json()) as { items: Array<{ id: string; name: string; joined: boolean }> }
    const teacherCourses = async () =>
      (await (
        await request.get(`${state.api}/api/v1/courses?size=100`, {
          headers: auth(state.teacher.token),
        })
      ).json()) as { items: Array<{ id: string; name: string }> }

    expect((await studentJoined()).items.map((item) => item.id)).toContain(course.id)
    expect((await teacherCourses()).items.map((item) => item.id)).toContain(course.id)

    // 学生退出 / 重新加入。
    const leave = await request.post(`${state.api}/api/v1/courses/${course.id}/leave`, {
      headers: auth(state.student.token),
    })
    expect(leave.status(), await leave.text()).toBe(204)
    expect((await studentJoined()).items.map((item) => item.id)).not.toContain(course.id)

    const join = await request.post(`${state.api}/api/v1/courses/${course.id}/join`, {
      headers: auth(state.student.token),
    })
    expect(join.status(), await join.text()).toBe(204)
    expect((await studentJoined()).items.map((item) => item.id)).toContain(course.id)

    // 学生不能管理成员；教师不能归档；归档只能由本校管理员执行。
    const studentManage = await request.post(
      `${state.api}/api/v1/courses/${course.id}/teachers`,
      { headers: auth(state.student.token), data: { account_id: state.teacher.accountId } },
    )
    expect(studentManage.status()).toBe(403)

    const teacherArchive = await request.post(
      `${state.api}/api/v1/courses/${course.id}/archive`,
      { headers: auth(state.teacher.token) },
    )
    expect(teacherArchive.status()).toBe(403)

    const archive = await request.post(`${state.api}/api/v1/courses/${course.id}/archive`, {
      headers: auth(state.adminWithSchool.token),
    })
    expect(archive.status(), await archive.text()).toBe(204)

    // 归档后：学生列表与教师列表隐藏；管理员可按 archived 查询；归档课程禁止新建任务。
    expect((await studentJoined()).items.map((item) => item.id)).not.toContain(course.id)
    expect((await teacherCourses()).items.map((item) => item.id)).not.toContain(course.id)
    const archived = (await (
      await request.get(`${state.api}/api/v1/courses?status=archived&size=100`, {
        headers: auth(state.adminWithSchool.token),
      })
    ).json()) as { items: Array<{ id: string; status: string }> }
    expect(archived.items.find((item) => item.id === course.id)?.status).toBe('archived')

    const taskOnArchived = await request.post(
      `${state.api}/api/v1/courses/${course.id}/tasks`,
      {
        headers: auth(state.teacher.token),
        multipart: {
          config: {
            name: 'config.json',
            mimeType: 'application/json',
            buffer: Buffer.from(JSON.stringify({
            mode: 'free',
            topic: '归档课程任务',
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
            virtual_students: [],
          }), 'utf-8'),
          },
          material: {
            name: 'archived.txt',
            mimeType: 'text/plain',
            buffer: Buffer.from('归档课程禁止建任务。'.repeat(10), 'utf-8'),
          },
        },
      },
    )
    expect(taskOnArchived.ok()).toBeFalsy()
    expect(((await taskOnArchived.json()) as { code: string }).code).toBe('COURSE_ARCHIVED')

    // 恢复后重新可见。
    const restore = await request.post(`${state.api}/api/v1/courses/${course.id}/restore`, {
      headers: auth(state.adminWithSchool.token),
    })
    expect(restore.status(), await restore.text()).toBe(204)
    expect((await studentJoined()).items.map((item) => item.id)).toContain(course.id)
    expect((await teacherCourses()).items.map((item) => item.id)).toContain(course.id)

    // 页面层：教师课程页与学生「我的课程」都能看到该课程。
    await loginAs(page, state.teacher)
    await page.goto('/courses')
    await expect(page.getByRole('heading', { name: '课程', exact: true })).toBeVisible()
    await expect(page.getByText(courseName).first()).toBeVisible()

    await loginAs(page, state.student)
    await page.goto('/courses')
    await expect(page.getByRole('heading', { name: '我的课程' })).toBeVisible()
    await expect(page.getByText(courseName).first()).toBeVisible()
  })
})
