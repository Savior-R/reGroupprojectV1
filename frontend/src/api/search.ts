import { apiClient } from './client'

/**
 * M10 全局搜索 API（docs/design/02 §4.9、18 §6.1）。
 *
 * 后端 JSON 为 snake_case；`type` 传 `undefined` 表示 all。高亮片段使用
 * `<em>` 标记，页面必须转义后再渲染为 `<mark>`（见 utils/highlight.ts）。
 */

export type SearchType = 'course' | 'task' | 'report' | 'question' | 'template'
export type SearchTypeFilter = SearchType | 'all'

export interface SearchItem {
  id: string
  type: SearchType
  title: string
  description: string
  highlight: Record<string, string>
  url: string
  meta: Record<string, unknown>
}

export interface SearchGroup {
  type: SearchType
  label: string
  total: number
  items: SearchItem[]
}

export interface SearchResponse {
  query: string
  groups: SearchGroup[]
  total: number
  took_ms: number
  page: number
  has_more: boolean
  /** Opaque `search_after` cursor; present when a deeper page exists. */
  next_cursor: string | null
}

export interface SearchParams {
  q: string
  type?: SearchTypeFilter
  page?: number
  size?: number
  /** Returned by a previous response; required beyond the ES result window. */
  cursor?: string
}

export async function searchGlobal(params: SearchParams): Promise<SearchResponse> {
  const response = await apiClient.get<SearchResponse>('/search', {
    params: {
      q: params.q,
      type: params.type && params.type !== 'all' ? params.type : undefined,
      page: params.page ?? 1,
      size: params.size ?? 20,
      cursor: params.cursor || undefined,
    },
  })
  return response.data
}
