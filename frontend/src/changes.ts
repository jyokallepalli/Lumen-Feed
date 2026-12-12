import type { FeedItem } from './api'

export type Move = { id: string; title: string; from: number; to: number }
export type Changes = { moved: Move[]; added: string[]; removed: string[] }

/**
 * What changed between two orders of the feed: the videos that moved the most, the ones that
 * entered the list and the ones that left it. Positions are 1-based, as a person would say them.
 */
export function describeChanges(before: FeedItem[], after: FeedItem[], limit = 3): Changes {
  const was = new Map(before.map((item, i) => [item.id, i + 1]))
  const now = new Map(after.map((item, i) => [item.id, i + 1]))
  const moved: Move[] = []
  for (const item of after) {
    const from = was.get(item.id)
    const to = now.get(item.id)!
    if (from !== undefined && from !== to) moved.push({ id: item.id, title: item.title, from, to })
  }
  moved.sort((a, b) => Math.abs(b.from - b.to) - Math.abs(a.from - a.to) || a.to - b.to)
  return {
    moved: moved.slice(0, limit),
    added: after.filter((i) => !was.has(i.id)).map((i) => i.title).slice(0, limit),
    removed: before.filter((i) => !now.has(i.id)).map((i) => i.title).slice(0, limit),
  }
}

export function isEmpty(c: Changes): boolean {
  return c.moved.length === 0 && c.added.length === 0 && c.removed.length === 0
}
