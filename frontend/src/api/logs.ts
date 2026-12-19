import { authClient } from './auth'

export type LogLevel = 'DEBUG' | 'INFO' | 'WARN' | 'ERROR'

export interface LogEntryView {
  timestamp: string
  service: string
  stream: string
  level: LogLevel | null
  trace_id: string | null
  message: string
}

export interface LogQueryParams {
  service?: string[]
  level?: LogLevel[]
  trace_id?: string
  keyword?: string
  from?: string
  to?: string
  limit?: number
  direction?: 'backward' | 'forward'
}

export interface LogQueryResult {
  entries: LogEntryView[]
  has_more: boolean
  next_to: string | null
}

export function toSearchParams(params: LogQueryParams): URLSearchParams {
  const search = new URLSearchParams()
  params.service?.forEach((value) => search.append('service', value))
  params.level?.forEach((value) => search.append('level', value))
  if (params.trace_id) {
    search.set('trace_id', params.trace_id)
  }
  if (params.keyword) {
    search.set('keyword', params.keyword)
  }
  if (params.from) {
    search.set('from', params.from)
  }
  if (params.to) {
    search.set('to', params.to)
  }
  if (params.limit != null) {
    search.set('limit', String(params.limit))
  }
  if (params.direction) {
    search.set('direction', params.direction)
  }
  return search
}

export async function queryLogs(params: LogQueryParams): Promise<LogQueryResult> {
  const { data } = await authClient.get<LogQueryResult>('/system/logs', {
    params: toSearchParams(params),
  })
  return data
}
