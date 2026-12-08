import { ref } from 'vue'
import { defineStore } from 'pinia'

/**
 * M10 search UI state (18 §7).
 *
 * Only recent query strings are persisted; search results are never cached,
 * because report hits can contain private body text.
 */

export const RECENT_SEARCH_KEY = 'm10.search.recent'
const MAX_RECENT = 8

const HOT_BY_ROLE: Record<'student' | 'teacher', string[]> = {
  student: ['数学教学论', '荷塘月色', '自由试讲', '结构化面试', '教学设计'],
  teacher: ['数学教学论', '结构化面试', '训练模板', '教学设计', '课堂管理'],
}

function readRecent(): string[] {
  if (typeof window === 'undefined') {
    return []
  }
  try {
    const raw = window.localStorage.getItem(RECENT_SEARCH_KEY)
    if (!raw) {
      return []
    }
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) {
      return []
    }
    return parsed
      .filter((value): value is string => typeof value === 'string' && value.trim().length > 0)
      .slice(0, MAX_RECENT)
  } catch {
    return []
  }
}

export const useSearchStore = defineStore('search', () => {
  const recent = ref<string[]>(readRecent())

  function remember(query: string): void {
    const value = query.trim()
    if (!value) {
      return
    }
    recent.value = [value, ...recent.value.filter((item) => item !== value)].slice(0, MAX_RECENT)
    if (typeof window === 'undefined') {
      return
    }
    try {
      window.localStorage.setItem(RECENT_SEARCH_KEY, JSON.stringify(recent.value))
    } catch {
      // A blocked localStorage must not break search.
    }
  }

  function clearRecent(): void {
    recent.value = []
    if (typeof window === 'undefined') {
      return
    }
    try {
      window.localStorage.removeItem(RECENT_SEARCH_KEY)
    } catch {
      // best-effort
    }
  }

  function hot(role: 'student' | 'teacher'): string[] {
    return HOT_BY_ROLE[role] ?? HOT_BY_ROLE.student
  }

  return { recent, remember, clearRecent, hot }
})
