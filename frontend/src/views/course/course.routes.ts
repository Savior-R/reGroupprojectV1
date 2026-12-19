import type { RouteRecordRaw } from 'vue-router'

/**
 * M2 课程路由（设计 03 §4.7）。
 *
 * 由 `app/router.ts` 挂载；页面与路由都在 M2 owner 的路径范围内，
 * 共享路由文件只做一次展开，避免其他模块改动课程路由。
 *
 * 登录后统一走 AppShell；课程对所有角色可见，写操作由页面按钮和后端权限裁剪。
 */
export const courseRoutes: RouteRecordRaw[] = [
  {
    path: '/courses',
    name: 'courses',
    component: () => import('./CourseListPage.vue'),
    meta: { requiresAuth: true, layout: 'app', title: '课程' },
  },
  {
    // 静态段必须排在 `/courses/:courseId` 之前，避免 `new` 被当成 courseId。
    path: '/courses/new',
    name: 'course-create',
    component: () => import('./CourseCreatePage.vue'),
    meta: { requiresAuth: true, layout: 'app', title: '创建课程' },
  },
  {
    // 学生通过搜索 / 直链访问未加入课程时先进入独立的加入页。
    path: '/courses/:courseId/join',
    name: 'course-join',
    component: () => import('./CourseJoinPage.vue'),
    meta: {
      requiresAuth: true,
      roles: ['student'],
      layout: 'app',
      title: '加入课程',
    },
  },
  {
    path: '/courses/:courseId',
    name: 'course-detail',
    component: () => import('./CourseDetailPage.vue'),
    meta: { requiresAuth: true, layout: 'app', title: '课程详情' },
  },
  {
    path: '/courses/:courseId/teachers',
    name: 'course-teachers',
    component: () => import('./CourseTeachersPage.vue'),
    meta: { requiresAuth: true, layout: 'app', title: '课程老师组' },
  },
  {
    path: '/courses/:courseId/students',
    name: 'course-students',
    component: () => import('./CourseStudentsPage.vue'),
    meta: { requiresAuth: true, layout: 'app', title: '课程学生' },
  },
  {
    // 兼容旧链接 / 原型路径：课程学生管理统一落到 /courses/:courseId/students。
    path: '/teacher/courses/:courseId/students',
    redirect: (to) => ({
      name: 'course-students',
      params: { courseId: to.params.courseId },
    }),
  },
  {
    // 管理员课程详情（03 §4.7）。页面与路由都在 M2 范围内，
    // 不放 `views/admin/**`、不改 `app/router.ts`，避免跨模块。
    path: '/admin/courses/:courseId',
    name: 'admin-course-detail',
    component: () => import('./AdminCourseDetailPage.vue'),
    meta: {
      requiresAuth: true,
      adminOnly: true,
      requiresSchool: true,
      layout: 'app',
      title: '课程详情',
    },
  },
]
