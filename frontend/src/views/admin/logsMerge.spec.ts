import { expect, it } from 'vitest'
import { countNewEntries, entryKey, mergeEntries } from './logsMerge'
import type { LogEntryView } from '../../api/logs'

function entry(overrides: Partial<LogEntryView> = {}): LogEntryView {
  return {
    timestamp: '2026-12-14T10:00:00Z',
    service: 'app',
    stream: 'stdout',
    level: 'INFO',
    trace_id: 'abc',
    message: 'hello',
    ...overrides,
  }
}

it('deduplicates by timestamp, service and message', () => {
  const merged = mergeEntries([entry()], [entry(), entry({ message: 'world' })])

  expect(merged).toHaveLength(2)
  expect(entryKey(merged[0]!)).toContain('2026-12-14T10:00:00Z')
})

it('sorts newest first and caps the list', () => {
  const merged = mergeEntries(
    [entry({ timestamp: '2026-12-14T09:00:00Z' })],
    [entry({ timestamp: '2026-12-14T11:00:00Z' })],
    1,
  )

  expect(merged).toHaveLength(1)
  expect(merged[0]!.timestamp).toBe('2026-12-14T11:00:00Z')
})

it('counts only entries not already present', () => {
  const existing = [entry()]
  const incoming = [entry(), entry({ timestamp: '2026-12-14T10:00:05Z' })]

  expect(countNewEntries(existing, incoming)).toBe(1)
})
