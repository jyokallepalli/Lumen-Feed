import { useRef, useState } from 'react'
import { recordView, type FeedItem } from './api'
import type { PublicUser } from './auth'
import Comments from './Comments'
import { Avatar, Icon, timeAgo } from './ui'

type Props = {
  item: FeedItem
  me: PublicUser | null
  onLike: (item: FeedItem) => void
  onFollow: (item: FeedItem) => void
  onLess: (item: FeedItem) => void
}

export default function VideoCard({ item, me, onLike, onFollow, onLess }: Props) {
  const [showWhy, setShowWhy] = useState(false)
  const [showComments, setShowComments] = useState(false)
  const counted = useRef(false) // one view per card, however often it is paused and resumed
  const mine = me?.id === item.ownerId
  return (
    <article className="post">
      <header className="post-head">
        <Avatar name={item.ownerUsername} />
        <div className="who">
          <strong>@{item.ownerUsername}</strong>
          <span>{timeAgo(item.uploadedAt)}</span>
        </div>
        {me && !mine && (
          <button
            type="button"
            className={item.followingOwner ? 'pill quiet' : 'pill'}
            onClick={() => onFollow(item)}
          >
            {item.followingOwner ? 'Following' : 'Follow'}
          </button>
        )}
        {me && !mine && (
          <details className="menu">
            <summary aria-label="More options">
              <Icon name="more" />
            </summary>
            <div className="menu-list">
              <button type="button" onClick={() => onLess(item)}>
                Less like this
              </button>
            </div>
          </details>
        )}
      </header>

      <div className="media">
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
      </div>

      <div className="actions">
        <button
          type="button"
          className="icon-btn like"
          aria-pressed={item.likedByMe}
          aria-label={item.likedByMe ? 'Unlike' : 'Like'}
          disabled={!me}
          title={me ? undefined : 'Log in to like'}
          onClick={() => onLike(item)}
        >
          <Icon name="heart" filled={item.likedByMe} />
        </button>
        <button
          type="button"
          className="icon-btn"
          aria-expanded={showWhy}
          aria-label="Why am I seeing this?"
          onClick={() => setShowWhy(!showWhy)}
        >
          <Icon name="info" />
        </button>
        <button
          type="button"
          className="icon-btn"
          aria-expanded={showComments}
          aria-label="Comments"
          onClick={() => setShowComments(!showComments)}
        >
          <Icon name="comment" />
        </button>
      </div>

      <p className="counts">
        {item.likeCount} {item.likeCount === 1 ? 'like' : 'likes'} · {item.views} {item.views === 1 ? 'view' : 'views'}
      </p>
      <p className="caption">
        <strong>@{item.ownerUsername}</strong> {item.title}
      </p>

      {showComments && <Comments videoId={item.id} me={me} />}

      {showWhy && (
        <div className="why-box">
          <h3>Why am I seeing this?</h3>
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
        </div>
      )}
    </article>
  )
}
