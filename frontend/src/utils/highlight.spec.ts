import { describe, expect, it } from 'vitest'
import { escapeHtml, highlighted, renderHighlight } from './highlight'
import type { SearchItem } from '../api/search'

function item(highlight: Record<string, string> = {}): SearchItem {
  return {
    id: '1',
    type: 'course',
    title: '数学教学论',
    description: '数学课程',
    highlight,
    url: '/courses/1',
    meta: {},
  }
}

describe('highlight', () => {
  it('escapes source HTML before converting em markers to mark', () => {
    expect(renderHighlight('<em>数学</em><script>alert(1)</script>')).toBe(
      '<mark>数学</mark>&lt;script&gt;alert(1)&lt;/script&gt;',
    )
  })

  it('escapes quotes and apostrophes', () => {
    expect(escapeHtml(`a"b'c&d`)).toBe('a&quot;b&#39;c&amp;d')
  })

  it('falls back to the plain field when ES returned no fragment', () => {
    expect(highlighted(item(), 'title', '数学教学论')).toBe('数学教学论')
    expect(highlighted(item({ title: '<em>数学</em>教学论' }), 'title', 'ignored')).toBe(
      '<mark>数学</mark>教学论',
    )
  })
})
