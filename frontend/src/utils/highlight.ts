import type { SearchItem } from '../api/search'

/**
 * Renders an Elasticsearch highlight fragment safely.
 *
 * ES is configured with `<em>` / `</em>` pre/post tags. We escape the whole
 * fragment first, then turn the escaped tags into `<mark>`. Any HTML that came
 * from the source content stays inert.
 */
export function escapeHtml(value: string): string {
  return String(value).replace(/[&<>"']/g, (character) => {
    switch (character) {
      case '&':
        return '&amp;'
      case '<':
        return '&lt;'
      case '>':
        return '&gt;'
      case '"':
        return '&quot;'
      default:
        return '&#39;'
    }
  })
}

export function renderHighlight(value: string | null | undefined): string {
  return escapeHtml(value ?? '')
    .replace(/&lt;em&gt;/g, '<mark>')
    .replace(/&lt;\/em&gt;/g, '</mark>')
}

/** Title / description / body fragment with a plain-text fallback. */
export function highlighted(
  item: SearchItem,
  field: 'title' | 'description' | 'body',
  fallback = '',
): string {
  const fragment = item.highlight?.[field]
  return renderHighlight(fragment || fallback)
}
