import { authClient } from './auth'

export type AuditCategory = 'login' | 'course' | 'classroom'

export interface SystemAuditEntry {
  id: string
  category: AuditCategory
  occurred_at: string
  actor: string
  action: string
  summary: string
  detail: Record<string, unknown>
}

export interface SystemAuditResult {
  generated_at: string
  category: AuditCategory
  limit: number
  entries: SystemAuditEntry[]
}

export interface SystemAuditParams {
  category: AuditCategory
  from?: string
  to?: string
  keyword?: string
  limit?: number
}

export function toAuditSearchParams(params: SystemAuditParams): URLSearchParams {
  const search = new URLSearchParams()
  search.set('category', params.category)
  if (params.from) {
    search.set('from', params.from)
  }
  if (params.to) {
    search.set('to', params.to)
  }
  if (params.keyword) {
    search.set('keyword', params.keyword)
  }
  if (params.limit != null) {
    search.set('limit', String(params.limit))
  }
  return search
}

export async function querySystemAudit(params: SystemAuditParams): Promise<SystemAuditResult> {
  const { data } = await authClient.get<SystemAuditResult>('/system/audit', {
    params: toAuditSearchParams(params),
  })
  return data
}
