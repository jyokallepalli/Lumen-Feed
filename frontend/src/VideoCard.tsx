import type { FeedItem } from './api'
import type { PublicUser } from './auth'

type Props = {
  item: FeedItem
  me: PublicUser | null
  onLike: (item: FeedItem) => void
  onFollow: (item: FeedItem) => void
}

export default function VideoCard({ item, me, onLike, onFollow }: Props) {
  const mine = me?.id === item.ownerId
  return (
    <article>
      <video
        src={`/api/videos/${item.id}/stream`}
        poster={`/api/videos/${item.id}/thumbnail`}
        controls
        preload="metadata"
        playsInline
      />
      <h2>{item.title}</h2>
      <div className="meta">
        <span>@{item.ownerUsername}</span>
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
    </article>
  )
}
