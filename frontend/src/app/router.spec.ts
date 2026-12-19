import { describe, expect, it } from 'vitest'
import { router } from './router'

describe('router', () => {
  it('registers the error routes and a role-aware root redirect', () => {
    const routes = router.getRoutes()
    const root = routes.find((route) => route.path === '/')

    // 根路径按角色落地（管理员 → 管理端、学生 → 任务中心、教师 → 账号安全），
    // 未登录时统一去登录页——不能再固定跳 /student/tasks，否则管理员会撞 403
    expect(typeof root?.redirect).toBe('function')
    expect((root?.redirect as () => string)()).toBe('/login')

    expect(routes.some((route) => route.path === '/403')).toBe(true)
    expect(routes.some((route) => route.path === '/404')).toBe(true)
    expect(routes.some((route) => route.path === '/:pathMatch(.*)*')).toBe(true)
  })

  it('resolves unknown paths to the not-found route', () => {
    expect(router.resolve('/missing').name).toBe('not-found')
  })

  it('registers the student task, classroom, interview and review routes', () => {
    const paths = router.getRoutes().map((route) => route.path)

    expect(paths).toContain('/student')
    expect(router.resolve('/student').name).toBe('student-home')
    expect(paths).toContain('/student/tasks')
    expect(paths).toContain('/student/tasks/:taskId')
    expect(paths).toContain('/student/sessions/:sessionId/classroom')
    expect(paths).toContain('/student/sessions/:sessionId/interview')
    expect(paths).toContain('/student/sessions/:sessionId/review')
  })

  it('resolves a student task detail path to the task detail route', () => {
    const resolved = router.resolve('/student/tasks/task-1')

    expect(resolved.name).toBe('student-task-detail')
    expect(resolved.params.taskId).toBe('task-1')
  })

  it('resolves a classroom path to the classroom route', () => {
    const resolved = router.resolve('/student/sessions/session-1/classroom')

    expect(resolved.name).toBe('student-classroom')
    expect(resolved.params.sessionId).toBe('session-1')
  })

  it('resolves an interview path to the interview route', () => {
    const resolved = router.resolve('/student/sessions/session-1/interview')

    expect(resolved.name).toBe('student-interview')
    expect(resolved.params.sessionId).toBe('session-1')
  })

  it('registers the M2 course creation and admin course detail routes', () => {
    const routes = router.getRoutes()
    const create = routes.find((route) => route.path === '/courses/new')
    const adminDetail = routes.find((route) => route.path === '/admin/courses/:courseId')

    expect(create?.name).toBe('course-create')
    expect(adminDetail?.name).toBe('admin-course-detail')

    // `/courses/new` 不能被 `/courses/:courseId` 抢先匹配
    expect(router.resolve('/courses/new').name).toBe('course-create')

    const resolved = router.resolve('/admin/courses/course-1')
    expect(resolved.name).toBe('admin-course-detail')
    expect(resolved.params.courseId).toBe('course-1')
  })

  it('resolves a review path to the review route', () => {
    const resolved = router.resolve('/student/sessions/session-1/review?t=5000')

    expect(resolved.name).toBe('student-review')
    expect(resolved.params.sessionId).toBe('session-1')
    expect(resolved.query.t).toBe('5000')
  })

  it('registers the 2026-11-29 contract routes', () => {
    const paths = router.getRoutes().map((route) => route.path)

    expect(paths).toContain('/courses/new')
    expect(paths).toContain('/admin/courses/:courseId')
    expect(paths).toContain('/student/results/courses/:courseId')
    expect(paths).toContain('/courses/:courseId/students')
  })

  it('resolves /courses/new as the create page, not the detail page', () => {
    const resolved = router.resolve('/courses/new')

    expect(resolved.name).toBe('course-create')
    expect(resolved.params.courseId).toBeUndefined()
  })

  it('resolves the course-students path', () => {
    const resolved = router.resolve('/courses/course-1/students')

    expect(resolved.name).toBe('course-students')
    expect(resolved.params.courseId).toBe('course-1')
  })

  it('redirects the legacy /teacher/courses/:courseId/students path', () => {
    const routes = router.getRoutes()
    expect(routes.some((route) => route.path === '/teacher/courses/:courseId/students')).toBe(true)
  })

  it('resolves the course-join path', () => {
    const resolved = router.resolve('/courses/course-1/join')

    expect(resolved.name).toBe('course-join')
    expect(resolved.params.courseId).toBe('course-1')
  })

  it('resolves the student course-result path', () => {
    const resolved = router.resolve('/student/results/courses/course-1')

    expect(resolved.name).toBe('student-course-results')
    expect(resolved.params.courseId).toBe('course-1')
  })
})
describe('system admin routes', () => {
  it('registers system dashboard and log routes with systemAdminOnly meta', () => {
    const routes = router.getRoutes()
    const dashboard = routes.find((route) => route.path === '/system/dashboard')
    const logs = routes.find((route) => route.path === '/system/logs')

    expect(dashboard?.name).toBe('system-dashboard')
    expect(dashboard?.meta.systemAdminOnly).toBe(true)
    expect(dashboard?.meta.layout).toBe('blank')
    expect(logs?.name).toBe('system-logs')
    const audit = routes.find((route) => route.path === '/system/audit')

    expect(logs?.meta.systemAdminOnly).toBe(true)
    expect(audit?.name).toBe('system-audit')
    expect(audit?.meta.systemAdminOnly).toBe(true)
    expect(audit?.meta.title).toBe('审计日志')
    expect(routes.some((route) => route.path === '/system/logs')).toBe(true)
    expect(routes.some((route) => route.path === '/admin/logs')).toBe(true)
  })
})
