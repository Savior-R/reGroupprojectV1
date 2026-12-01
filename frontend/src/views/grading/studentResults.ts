import { listStudentTasks } from '../../api/tasks'
import type { StudentTaskView } from '../../api/tasks'
import { getStudentResult, listStudentResults } from './api'
import type { StudentResultDetail, StudentResultRow } from './api'

/**
 * Student result aggregation helpers (07 §13.8).
 *
 * `GET /student/results` returns the student's submissions in one flat list;
 * the route does not carry a `course_id`. To build the documented per-course
 * overview without changing the backend contract, the page joins the result
 * rows with the assigned task list (`GET /student/tasks`), whose public
 * projection includes `course_id` / `course_name`.
 *
 * The course detail page then filters the same rows by task id and loads the
 * per-submission detail only for completed rows, so AI / teacher totals,
 * dimensions and comments stay correct without inventing a course API.
 */

const PAGE_SIZE = 100
const MAX_PAGES = 20

export interface CourseResultGroup {
  /** Empty only for legacy submissions whose task disappeared from the task list. */
  courseId: string
  courseName: string
  rows: StudentResultRow[]
  taskIds: Set<string>
}

export interface StudentResultSummary {
  total: number
  completed: number
  pending: number
  failed: number
  averageFinal: number | null
  bestFinal: number | null
  averageAi: number | null
  averageTeacher: number | null
}

export async function fetchAllStudentTasks(): Promise<StudentTaskView[]> {
  const items: StudentTaskView[] = []
  for (let page = 1; page <= MAX_PAGES; page += 1) {
    const result = await listStudentTasks(page, PAGE_SIZE)
    items.push(...result.items)
    if (result.items.length === 0 || page * result.size >= result.total) {
      break
    }
  }
  return items
}

export async function fetchAllStudentResults(): Promise<StudentResultRow[]> {
  const items: StudentResultRow[] = []
  for (let page = 1; page <= MAX_PAGES; page += 1) {
    const result = await listStudentResults(page, PAGE_SIZE)
    items.push(...result.items)
    if (result.items.length === 0 || page * result.size >= result.total) {
      break
    }
  }
  return items
}

/** Group flat result rows by the course of their task. */
export function buildCourseGroups(
  rows: StudentResultRow[],
  tasks: StudentTaskView[],
): CourseResultGroup[] {
  const taskCourse = new Map<string, { courseId: string; courseName: string }>()
  for (const task of tasks) {
    taskCourse.set(task.task_id, {
      courseId: task.course_id,
      courseName: task.course_name,
    })
  }

  const groups = new Map<string, CourseResultGroup>()
  for (const row of rows) {
    const course = taskCourse.get(row.task_id)
    const courseId = course?.courseId ?? ''
    const courseName = course?.courseName || row.course_name || '未知课程'
    const key = courseId || `name:${courseName}`
    const group = groups.get(key) ?? {
      courseId,
      courseName,
      rows: [],
      taskIds: new Set<string>(),
    }
    group.rows.push(row)
    group.taskIds.add(row.task_id)
    groups.set(key, group)
  }

  return [...groups.values()]
    .map((group) => ({
      ...group,
      rows: [...group.rows].sort((a, b) =>
        (b.submitted_at ?? '').localeCompare(a.submitted_at ?? ''),
      ),
    }))
    .sort((a, b) => a.courseName.localeCompare(b.courseName, 'zh-CN'))
}

/** Rows of one course, newest submission first. */
export function rowsForCourse(
  rows: StudentResultRow[],
  tasks: StudentTaskView[],
  courseId: string,
): StudentResultRow[] {
  const group = buildCourseGroups(rows, tasks).find((item) => item.courseId === courseId)
  return group?.rows ?? []
}

export function summarizeRows(
  rows: StudentResultRow[],
  details: Map<string, StudentResultDetail> = new Map(),
): StudentResultSummary {
  const completedRows = rows.filter((row) => row.status === 'completed')
  const finalScores = completedRows
    .map((row) => row.final_total)
    .filter((value): value is number => typeof value === 'number' && !Number.isNaN(value))
  const aiScores: number[] = []
  const teacherScores: number[] = []
  for (const row of completedRows) {
    const detail = details.get(row.submission_id)
    if (!detail) {
      continue
    }
    if (typeof detail.ai_total === 'number') {
      aiScores.push(detail.ai_total)
    }
    if (typeof detail.teacher_total === 'number') {
      teacherScores.push(detail.teacher_total)
    }
  }

  return {
    total: rows.length,
    completed: completedRows.length,
    pending: rows.filter(
      (row) => row.status === 'pending_ai' || row.status === 'pending_teacher',
    ).length,
    failed: rows.filter(
      (row) => row.status === 'ai_partial' || row.status === 'ai_failed',
    ).length,
    averageFinal: average(finalScores),
    bestFinal: finalScores.length > 0 ? Math.max(...finalScores) : null,
    averageAi: average(aiScores),
    averageTeacher: average(teacherScores),
  }
}

export function aggregateDimensions(
  details: Map<string, StudentResultDetail>,
): Record<string, number> {
  const sums = new Map<string, { total: number; count: number }>()
  for (const detail of details.values()) {
    if (detail.status !== 'completed') {
      continue
    }
    for (const [dimension, score] of Object.entries(detail.final_dimensions ?? {})) {
      if (typeof score !== 'number' || Number.isNaN(score)) {
        continue
      }
      const current = sums.get(dimension) ?? { total: 0, count: 0 }
      current.total += score
      current.count += 1
      sums.set(dimension, current)
    }
  }
  return Object.fromEntries(
    [...sums.entries()].map(([dimension, value]) => [
      dimension,
      round1(value.total / value.count),
    ]),
  )
}

/**
 * Load completed-row details with bounded concurrency.
 *
 * The detail endpoint is the only source for AI / teacher totals, dimensions,
 * comments and session ids. Failed rows are simply omitted from the map so a
 * single broken evaluation never blanks the whole course page.
 */
export async function loadResultDetails(
  rows: StudentResultRow[],
  options: { concurrency?: number; cap?: number } = {},
): Promise<Map<string, StudentResultDetail>> {
  const cap = options.cap ?? 200
  const concurrency = Math.max(1, options.concurrency ?? 5)
  const targets = rows
    .filter((row) => row.status === 'completed')
    .slice(0, cap)
  const details = new Map<string, StudentResultDetail>()
  let cursor = 0

  async function worker(): Promise<void> {
    while (cursor < targets.length) {
      const row = targets[cursor]
      cursor += 1
      try {
        details.set(row.submission_id, await getStudentResult(row.submission_id))
      } catch {
        // A missing report must not break the aggregated course view.
      }
    }
  }

  await Promise.all(
    Array.from({ length: Math.min(concurrency, targets.length) }, () => worker()),
  )
  return details
}

function average(values: number[]): number | null {
  if (values.length === 0) {
    return null
  }
  return round1(values.reduce((sum, value) => sum + value, 0) / values.length)
}

function round1(value: number): number {
  return Math.round(value * 10) / 10
}
