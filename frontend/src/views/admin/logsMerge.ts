import type { LogEntryView } from '../../api/logs'

export function entryKey(entry: LogEntryView): string {
  return `${entry.timestamp}|${entry.service}|${entry.message}`
}

export function countNewEntries(existing: LogEntryView[], incoming: LogEntryView[]): number {
  const known = new Set(existing.map(entryKey))
  return incoming.filter((entry) => !known.has(entryKey(entry))).length
}

export function mergeEntries(
  existing: LogEntryView[],
  incoming: LogEntryView[],
  max = 1000,
): LogEntryView[] {
  const seen = new Set<string>()
  const merged: LogEntryView[] = []
  for (const entry of [...incoming, ...existing]) {
    const key = entryKey(entry)
    if (seen.has(key)) {
      continue
    }
    seen.add(key)
    merged.push(entry)
  }
  merged.sort((left, right) => Date.parse(right.timestamp) - Date.parse(left.timestamp))
  return merged.slice(0, max)
}
