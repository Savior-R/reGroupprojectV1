import { expect, it } from 'vitest'
import type { InternalAxiosRequestConfig } from 'axios'
import { authClient } from './auth'
import { queryLogs, toSearchParams } from './logs'

it('serializes repeated service and level params', () => {
  const search = toSearchParams({
    service: ['app', 'ai'],
    level: ['WARN', 'ERROR'],
    trace_id: 'abc-123',
    limit: 50,
  })

  expect(search.getAll('service')).toEqual(['app', 'ai'])
  expect(search.getAll('level')).toEqual(['WARN', 'ERROR'])
  expect(search.get('trace_id')).toBe('abc-123')
  expect(search.get('limit')).toBe('50')
})

it('queries /system/logs and returns the body', async () => {
  const seen: InternalAxiosRequestConfig[] = []
  const payload = { entries: [], has_more: false, next_to: null }
  authClient.defaults.adapter = async (config) => {
    seen.push(config)
    return { data: payload, status: 200, statusText: 'OK', headers: {}, config }
  }

  const result = await queryLogs({ service: ['app'], limit: 10 })

  expect(seen).toHaveLength(1)
  expect(seen[0]!.method).toBe('get')
  expect(seen[0]!.url).toBe('/system/logs')
  expect((seen[0]!.params as URLSearchParams).get('service')).toBe('app')
  expect(result).toEqual(payload)
})
