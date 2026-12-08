import { beforeEach, describe, expect, it } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { RECENT_SEARCH_KEY, useSearchStore } from './search'

describe('search store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    window.localStorage.clear()
  })

  it('deduplicates recent searches and keeps the newest first', () => {
    const store = useSearchStore()
    store.remember('数学')
    store.remember('试讲')
    store.remember('数学')
    expect(store.recent).toEqual(['数学', '试讲'])
  })

  it('caps recent searches at eight entries', () => {
    const store = useSearchStore()
    for (let index = 0; index < 10; index += 1) {
      store.remember(`关键词-${index}`)
    }
    expect(store.recent).toHaveLength(8)
    expect(store.recent[0]).toBe('关键词-9')
  })

  it('persists and clears recent searches', () => {
    const store = useSearchStore()
    store.remember('荷塘月色')
    expect(window.localStorage.getItem(RECENT_SEARCH_KEY)).toContain('荷塘月色')
    store.clearRecent()
    expect(store.recent).toEqual([])
    expect(window.localStorage.getItem(RECENT_SEARCH_KEY)).toBeNull()
  })

  it('returns role-specific hot searches', () => {
    const store = useSearchStore()
    expect(store.hot('teacher')).toContain('训练模板')
    expect(store.hot('student')).toContain('自由试讲')
  })
})
