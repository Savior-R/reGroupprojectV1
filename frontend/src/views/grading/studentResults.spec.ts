import { describe, expect, it } from 'vitest'
import {
  aggregateDimensions,
  buildCourseGroups,
  rowsForCourse,
  summarizeRows,
} from './studentResults'
import type { StudentResultDetail, StudentResultRow } from './api'
import type { StudentTaskView } from '../../api/tasks'

function task(taskId: string, courseId: string, courseName: string): StudentTaskView {
  return {
    task_id: taskId,
    course_id: courseId,
    course_name: courseName,
    mode: 'free',
    topic: `task ${taskId}`,
    duration_seconds: 600,
    question_count: 0,
    virtual_students: [],
    teacher_account_ids: [],
    status: 'published',
    assignment_status: 'submitted',
  }
}

function row(
  submissionId: string,
  taskId: string,
  courseName: string,
  status: StudentResultRow['status'],
  finalTotal: number | null,
  submittedAt = '2026-11-01T10:00:00Z',
): StudentResultRow {
  return {
    submission_id: submissionId,
    task_id: taskId,
    task_title: `task ${taskId}`,
    course_name: courseName,
    submitted_at: submittedAt,
    status,
    final_total: finalTotal,
  }
}

function detail(
  submissionId: string,
  status: StudentResultDetail['status'],
  aiTotal: number | null,
  teacherTotal: number | null,
  dimensions: Record<string, number>,
): StudentResultDetail {
  return {
    submission_id: submissionId,
    task_id: `task-${submissionId}`,
    session_id: `session-${submissionId}`,
    task_title: `task ${submissionId}`,
    course_name: '课程',
    submitted_at: '2026-11-01T10:00:00Z',
    status,
    ai_total: aiTotal,
    teacher_total: teacherTotal,
    final_total: null,
    final_dimensions: dimensions,
    teacher_comment: null,
    ai_report_url: null,
    replay_url: null,
    error_code: null,
    error_message: null,
  }
}

describe('studentResults aggregation', () => {
  it('groups result rows by the course of their task', () => {
    const tasks = [task('t1', 'c1', '语文教学论'), task('t2', 'c2', '微格教学')]
    const rows = [
      row('s1', 't1', '语文教学论', 'completed', 80),
      row('s2', 't2', '微格教学', 'completed', 90),
      row('s3', 't1', '语文教学论', 'pending_ai', null),
    ]

    const groups = buildCourseGroups(rows, tasks)

    expect(groups.map((group) => group.courseName)).toEqual(['微格教学', '语文教学论'])
    expect(groups[1].rows.map((item) => item.submission_id)).toEqual(['s1', 's3'])
    expect(groups[1].taskIds.has('t1')).toBe(true)
  })

  it('falls back to the row course name when the task is missing', () => {
    const groups = buildCourseGroups(
      [row('s1', 'gone', '历史课程', 'completed', 70)],
      [],
    )

    expect(groups).toHaveLength(1)
    expect(groups[0].courseId).toBe('')
    expect(groups[0].courseName).toBe('历史课程')
  })

  it('filters rows for one course id', () => {
    const tasks = [task('t1', 'c1', 'A'), task('t2', 'c2', 'B')]
    const rows = [
      row('s1', 't1', 'A', 'completed', 80),
      row('s2', 't2', 'B', 'completed', 90),
    ]

    expect(rowsForCourse(rows, tasks, 'c1').map((item) => item.submission_id)).toEqual(['s1'])
  })

  it('summarizes completed, pending and failed rows', () => {
    const rows = [
      row('s1', 't1', 'A', 'completed', 80),
      row('s2', 't1', 'A', 'completed', 90),
      row('s3', 't1', 'A', 'pending_teacher', null),
      row('s4', 't1', 'A', 'ai_partial', null),
    ]
    const details = new Map([
      ['s1', detail('s1', 'completed', 70, 85, { content: 80 })],
      ['s2', detail('s2', 'completed', 95, 88, { content: 90 })],
    ])

    const summary = summarizeRows(rows, details)

    expect(summary.total).toBe(4)
    expect(summary.completed).toBe(2)
    expect(summary.pending).toBe(1)
    expect(summary.failed).toBe(1)
    expect(summary.averageFinal).toBe(85)
    expect(summary.bestFinal).toBe(90)
    expect(summary.averageAi).toBe(82.5)
    expect(summary.averageTeacher).toBe(86.5)
  })

  it('averages dimensions from completed details only', () => {
    const details = new Map([
      ['s1', detail('s1', 'completed', 80, 80, { content: 70, expression: 80 })],
      ['s2', detail('s2', 'completed', 90, 90, { content: 90, expression: 100 })],
      ['s3', detail('s3', 'ai_partial', null, null, { content: 0 })],
    ])

    expect(aggregateDimensions(details)).toEqual({ content: 80, expression: 90 })
  })
})
