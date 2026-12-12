import { useCallback, useEffect, useRef, useState } from 'react'
import { recordView, type FeedItem, type Reason } from './api'
import type { PublicUser } from './auth'
import Comments from './Comments'
import { Avatar, Icon } from './ui'

type Props = {
  items: FeedItem[]
  me: PublicUser | null
  hasMore: boolean
  loading: boolean
  onLoadMore: () => void
  onLike: (item: FeedItem) => void
  onFollow: (item: FeedItem) => void
  onLess: (item: FeedItem) => void
  onActive: (id: string) => void
  onClose: () => void
  /** The sliders and topics, shown in a floating panel. Only given when someone is logged in. */
  tuning: React.ReactNode | null
}

const COLORS: Record<string, string> = {
  recency: '#8ab4ff',
  popularity: '#ffb454',
  following: '#5bd6a0',
  discovery: '#c792ea',
  topic_more: '#7be0d4',
}

/** A stacked bar: each reason that added points is a coloured slice, so the score can be read at a glance. */
function ScoreBar({ why }: { why: Reason[] }) {
  const parts = why.filter((r) => r.points > 0)
  const total = parts.reduce((sum, r) => sum + r.points, 0)
  if (total === 0) return null
  return (
    <div className="score-bar" role="img" aria-label="How this video's score is made up">
      {parts.map((r) => (
        <span
          key={r.factor}
          title={`${r.text} (+${r.points})`}
          style={{ flexGrow: r.points, background: COLORS[r.factor] ?? '#8a93a6' }}
        />
      ))}
    </div>
  )
}

/** One video per screen, the sliders floating on top. Scroll to move on. */
export default function ReelView(props: Props) {
  const { items, me, hasMore, loading, onLoadMore, onLike, onFollow, onLess, onActive, onClose, tuning } = props
  const [muted, setMuted] = useState(true)
  const [panel, setPanel] = useState<'tune' | 'why' | 'comments' | null>(null)
  const [activeId, setActiveId] = useState<string | null>(items[0]?.id ?? null)
  const scroller = useRef<HTMLDivElement>(null)
  const counted = useRef(new Set<string>())

  // Escape leaves the reel.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  // Play the video that fills the screen and pause the others.
  useEffect(() => {
    const root = scroller.current
    if (!root) return
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          const video = entry.target.querySelector('video')
          const id = (entry.target as HTMLElement).dataset.id!
          if (entry.isIntersecting && entry.intersectionRatio >= 0.7) {
            setActiveId(id)
            onActive(id)
            video?.play().catch(() => {})
            if (!counted.current.has(id)) {
              counted.current.add(id)
              recordView(id)
            }
          } else {
            video?.pause()
          }
        }
      },
      { root, threshold: [0, 0.7] },
    )
    root.querySelectorAll('.reel-item').forEach((el) => observer.observe(el))
    return () => observer.disconnect()
  }, [items, onActive])

  // Near the end of the list, fetch the next page.
  const lastIndex = items.findIndex((i) => i.id === activeId)
  useEffect(() => {
    if (hasMore && !loading && lastIndex >= 0 && lastIndex >= items.length - 2) onLoadMore()
  }, [lastIndex, items.length, hasMore, loading, onLoadMore])

  // Re-ranking puts the video you are watching first again: stay on it.
  const firstId = items[0]?.id
  useEffect(() => {
    scroller.current?.scrollTo({ top: 0 })
  }, [firstId])

  const active = items.find((i) => i.id === activeId) ?? items[0]
  const togglePanel = useCallback((p: 'tune' | 'why' | 'comments') => setPanel((cur) => (cur === p ? null : p)), [])
  const mine = active && me?.id === active.ownerId

  return (
    <div className="reel" role="region" aria-label="Reel">
      <div className="reel-scroll" ref={scroller}>
        {items.map((item) => (
          <section key={item.id} className="reel-item" data-id={item.id} aria-label={item.title}>
            <video
              src={`/api/videos/${item.id}/stream`}
              poster={`/api/videos/${item.id}/thumbnail`}
              muted={muted}
              loop
              playsInline
              preload="metadata"
            />
            <div className="reel-info">
              <div className="reel-who">
                <Avatar name={item.ownerUsername} size={32} />
                <strong>@{item.ownerUsername}</strong>
              </div>
              <p>{item.title}</p>
              <ScoreBar why={item.why} />
            </div>
          </section>
        ))}
        {items.length === 0 && <p className="reel-empty">{loading ? 'Loading…' : 'No videos yet.'}</p>}
      </div>

      <div className="reel-top">
        <button type="button" className="glass" onClick={onClose}>
          <Icon name="close" /> <span>Exit reel</span>
        </button>
        <button type="button" className="glass" onClick={() => setMuted(!muted)} aria-pressed={!muted}>
          {muted ? 'Sound off' : 'Sound on'}
        </button>
      </div>

      {active && (
        <div className="reel-actions">
          <button
            type="button"
            className="glass round like"
            aria-pressed={active.likedByMe}
            aria-label={active.likedByMe ? 'Unlike' : 'Like'}
            disabled={!me}
            onClick={() => onLike(active)}
          >
            <Icon name="heart" filled={active.likedByMe} />
          </button>
          <span className="reel-count">{active.likeCount}</span>
          <button
            type="button"
            className="glass round"
            aria-label="Why am I seeing this?"
            aria-expanded={panel === 'why'}
            onClick={() => togglePanel('why')}
          >
            <Icon name="info" />
          </button>
          <button
            type="button"
            className="glass round"
            aria-label="Comments"
            aria-expanded={panel === 'comments'}
            onClick={() => togglePanel('comments')}
          >
            <Icon name="comment" />
          </button>
          {tuning && (
            <button
              type="button"
              className="glass round"
              aria-label="Tune your feed"
              aria-expanded={panel === 'tune'}
              onClick={() => togglePanel('tune')}
            >
              <Icon name="sliders" />
            </button>
          )}
          {me && !mine && (
            <button type="button" className="glass pill-btn" onClick={() => onFollow(active)}>
              {active.followingOwner ? 'Following' : 'Follow'}
            </button>
          )}
          {me && !mine && (
            <button type="button" className="glass pill-btn" onClick={() => onLess(active)}>
              Less like this
            </button>
          )}
        </div>
      )}

      {panel && active && (
        <aside className="reel-panel" aria-label={panel}>
          <button type="button" className="icon-btn panel-close" aria-label="Close panel" onClick={() => setPanel(null)}>
            <Icon name="close" />
          </button>
          {panel === 'tune' && tuning}
          {panel === 'why' && (
            <div className="card">
              <h2>Why am I seeing this?</h2>
              <ul className="why" aria-label="Why you are seeing this video">
                {active.why.map((r) => (
                  <li key={r.factor}>
                    <span>{r.text}</span>
                    {r.points !== 0 && (
                      <b className={r.points < 0 ? 'minus' : 'plus'}>
                        {r.points > 0 ? '+' : ''}
                        {r.points}
                      </b>
                    )}
                  </li>
                ))}
              </ul>
            </div>
          )}
          {panel === 'comments' && <Comments videoId={active.id} me={me} />}
        </aside>
      )}
    </div>
  )
}
