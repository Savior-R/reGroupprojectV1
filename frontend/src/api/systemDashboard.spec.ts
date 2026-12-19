import { afterEach, expect, it } from 'vitest'
import type { InternalAxiosRequestConfig } from 'axios'
import { authClient } from './auth'
import { getDashboardOverview } from './systemDashboard'

const originalAdapter = authClient.defaults.adapter

afterEach(() => {
  authClient.defaults.adapter = originalAdapter
})

it('queries /system/dashboard/overview with days parameter', async () => {
  const seen: InternalAxiosRequestConfig[] = []
  const payload = {
    generated_at: '2026-12-15T08:00:00Z',
    days: 30,
    counts: {},
    trends: { labels: [], accounts: [], courses: [], submissions: [], evaluations: [] },
    accounts_by_role: [],
    tasks_by_mode: [],
    evaluations_by_status: [],
    top_schools: [],
  }
  authClient.defaults.adapter = async (config) => {
    seen.push(config)
    return { data: payload, status: 200, statusText: 'OK', headers: {}, config }
  }

  const result = await getDashboardOverview(30)

  expect(seen).toHaveLength(1)
  expect(seen[0]!.method).toBe('get')
  expect(seen[0]!.url).toBe('/system/dashboard/overview')
  expect((seen[0]!.params as { days?: number }).days).toBe(30)
  expect(result).toEqual(payload)
})
