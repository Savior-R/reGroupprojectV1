import { afterEach, expect, it } from 'vitest'
import type { InternalAxiosRequestConfig } from 'axios'
import { authClient } from './auth'
import { querySystemAudit } from './systemAudit'

const originalAdapter = authClient.defaults.adapter

afterEach(() => {
  authClient.defaults.adapter = originalAdapter
})

it('queries /system/audit with category, keyword, time range and limit', async () => {
  const seen: InternalAxiosRequestConfig[] = []
  const payload = {
    generated_at: '2026-12-19T08:00:00Z',
    category: 'classroom',
    limit: 100,
    entries: [],
  }
  authClient.defaults.adapter = async (config) => {
    seen.push(config)
    return { data: payload, status: 200, statusText: 'OK', headers: {}, config }
  }

  const result = await querySystemAudit({
    category: 'classroom',
    keyword: '课堂',
    from: '2026-12-18T08:00:00Z',
    to: '2026-12-19T08:00:00Z',
    limit: 100,
  })

  expect(seen).toHaveLength(1)
  expect(seen[0]!.method).toBe('get')
  expect(seen[0]!.url).toBe('/system/audit')
  const params = seen[0]!.params as URLSearchParams
  expect(params.get('category')).toBe('classroom')
  expect(params.get('keyword')).toBe('课堂')
  expect(params.get('from')).toBe('2026-12-18T08:00:00Z')
  expect(params.get('to')).toBe('2026-12-19T08:00:00Z')
  expect(params.get('limit')).toBe('100')
  expect(result).toEqual(payload)
})
