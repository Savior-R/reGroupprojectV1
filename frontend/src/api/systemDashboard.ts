import { authClient } from './auth'

export interface DashboardCounts {
  schools: number
  accounts: number
  students: number
  teachers: number
  school_admins: number
  system_admins: number
  courses: number
  active_courses: number
  archived_courses: number
  tasks: number
  published_tasks: number
  closed_tasks: number
  sessions: number
  submissions: number
  evaluations: number
  evaluations_completed: number
  evaluations_partial: number
  evaluations_failed: number
  evaluations_pending: number
  training_records: number
  questions: number
}

export interface DashboardTrends {
  labels: string[]
  accounts: number[]
  courses: number[]
  submissions: number[]
  evaluations: number[]
}

export interface DashboardMetric {
  key: string
  value: number
}

export interface DashboardSchoolRanking {
  school_id: string
  school_name: string
  accounts: number
  courses: number
  submissions: number
}

export interface DashboardOverview {
  generated_at: string
  days: number
  counts: DashboardCounts
  trends: DashboardTrends
  accounts_by_role: DashboardMetric[]
  tasks_by_mode: DashboardMetric[]
  evaluations_by_status: DashboardMetric[]
  top_schools: DashboardSchoolRanking[]
}

export async function getDashboardOverview(days = 7): Promise<DashboardOverview> {
  const { data } = await authClient.get<DashboardOverview>('/system/dashboard/overview', {
    params: { days },
  })
  return data
}
