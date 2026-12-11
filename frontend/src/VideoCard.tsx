import { useRef, useState } from 'react'
import { recordView, type FeedItem } from './api'
import type { PublicUser } from './auth'

type Props = {
  item: FeedItem
  me: PublicUser | null
  onLike: (item: FeedItem) => void
  onFollow: (item: FeedItem) => void
  onLess: (item: FeedItem) => void
}

export default function VideoCard({ item, me, onLike, onFollow, onLess }: Props) {
  const [showWhy, setShowWhy] = useState(false)
  const counted = useRef(false) // one view per card, however often it is paused and resumed
  const mine = me?.id === item.ownerId
  return (
    <article>
      <video
        src={`/api/videos/${item.id}/stream`}
        poster={`/api/videos/${item.id}/thumbnail`}
        controls
        preload="metadata"
        playsInline
        onPlay={() => {
          if (counted.current) return
          counted.current = true
          recordView(item.id)
        }}
      />
      <h2>{item.title}</h2>
      <div className="meta">
        <span>
          @{item.ownerUsername} · {item.views} {item.views === 1 ? 'view' : 'views'}
        </span>
        {me && !mine && (
          <button type="button" onClick={() => onFollow(item)}>
            {item.followingOwner ? 'Following' : 'Follow'}
          </button>
        )}
        <button
          type="button"
          className="like"
          aria-pressed={item.likedByMe}
          disabled={!me}
          title={me ? undefined : 'Log in to like'}
          onClick={() => onLike(item)}
        >
          {item.likedByMe ? '♥' : '♡'} {item.likeCount}
        </button>
      </div>
      <div className="meta">
        <button type="button" className="link" aria-expanded={showWhy} onClick={() => setShowWhy(!showWhy)}>
          Why am I seeing this?
        </button>
        {me && !mine && (
          <button type="button" className="link" onClick={() => onLess(item)}>
            Less like this
          </button>
        )}
      </div>
      {showWhy && (
        <ul className="why" aria-label="Why you are seeing this video">
          {item.why.map((reason) => (
            <li key={reason.factor}>
              <span>{reason.text}</span>
              {reason.points !== 0 && (
                <b className={reason.points < 0 ? 'minus' : 'plus'}>
                  {reason.points > 0 ? '+' : ''}
                  {reason.points}
                </b>
              )}
            </li>
          ))}
        </ul>
      )}
    </article>
  )
}
