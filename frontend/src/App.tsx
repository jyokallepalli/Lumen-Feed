import { useCallback, useEffect, useState, type FormEvent } from 'react'
import AuthPanel from './AuthPanel'
import PreferencePanel from './PreferencePanel'
import VideoCard from './VideoCard'
import {
  fetchFeed,
  fetchMine,
  setFollow,
  setLessLikeThis,
  setLike,
  uploadVideo,
  type FeedItem,
  type MyVideo,
} from './api'
import { fetchMe, loadToken, saveToken, type PublicUser } from './auth'

type Tab = 'all' | 'following' | 'mine'

export default function App() {
  const [user, setUser] = useState<PublicUser | null>(null)
  const [tab, setTab] = useState<Tab>('all')
  const [items, setItems] = useState<FeedItem[]>([])
  const [cursor, setCursor] = useState<string | null>(null)
  const [mine, setMine] = useState<MyVideo[]>([])
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  const [uploading, setUploading] = useState(false)
  const [reloadKey, setReloadKey] = useState(0)
  const [hidden, setHidden] = useState<FeedItem | null>(null)

  const fail = (e: unknown) => setError((e as Error).message)
  const failMessage = useCallback((message: string) => setError(message), [])
  const reload = useCallback(() => setReloadKey((k) => k + 1), [])

  // If a saved login exists, check it is still valid (tokens expire after 24 hours).
  useEffect(() => {
    const token = loadToken()
    if (!token) return
    fetchMe(token)
      .then((me) => {
        if (me) setUser(me)
        else saveToken(null)
      })
      .catch(() => {})
  }, [])

  // Tabs that need a login fall back to the main feed when you log out.
  useEffect(() => {
    if (!user && tab !== 'all') setTab('all')
  }, [user, tab])

  // Load the first page whenever the tab or the signed-in person changes.
  const userId = user?.id
  useEffect(() => {
    if (!userId && tab !== 'all') return
    let stale = false
    setError('')
    setLoading(true)
    const load =
      tab === 'mine'
        ? fetchMine().then((videos) => !stale && setMine(videos))
        : fetchFeed(tab === 'following', null).then((page) => {
            if (stale) return
            setItems(page.items)
            setCursor(page.nextCursor)
          })
    load.catch((e) => !stale && fail(e)).finally(() => !stale && setLoading(false))
    return () => {
      stale = true
    }
  }, [tab, userId, reloadKey])

  // While one of your videos is processing, check again every 2 seconds. The timer stops by itself.
  const anyProcessing = tab === 'mine' && mine.some((v) => v.status === 'PROCESSING')
  useEffect(() => {
    if (!anyProcessing) return
    const timer = setInterval(() => fetchMine().then(setMine).catch(fail), 2000)
    return () => clearInterval(timer)
  }, [anyProcessing])

  async function loadMore() {
    if (!cursor) return
    setLoading(true)
    try {
      const page = await fetchFeed(tab === 'following', cursor)
      setItems((current) => [...current, ...page.items])
      setCursor(page.nextCursor)
    } catch (e) {
      fail(e)
    } finally {
      setLoading(false)
    }
  }

  async function like(item: FeedItem) {
    try {
      const state = await setLike(item.id, !item.likedByMe)
      setItems((all) =>
        all.map((i) => (i.id === item.id ? { ...i, likedByMe: state.liked, likeCount: state.likeCount } : i)),
      )
    } catch (e) {
      fail(e)
    }
  }

  async function follow(item: FeedItem) {
    try {
      const profile = await setFollow(item.ownerUsername, !item.followingOwner)
      setItems((all) =>
        all.map((i) => (i.ownerId === item.ownerId ? { ...i, followingOwner: profile.followedByMe } : i)),
      )
    } catch (e) {
      fail(e)
    }
  }

  async function less(item: FeedItem) {
    try {
      await setLessLikeThis(item.id, true)
      setItems((all) => all.filter((i) => i.id !== item.id))
      setHidden(item)
    } catch (e) {
      fail(e)
    }
  }

  async function undoLess() {
    if (!hidden) return
    try {
      await setLessLikeThis(hidden.id, false)
      setHidden(null)
      reload()
    } catch (e) {
      fail(e)
    }
  }

  async function upload(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    setError('')
    setUploading(true)
    try {
      await uploadVideo(new FormData(form))
      form.reset()
      if (tab === 'mine') setMine(await fetchMine())
      else setTab('mine') // switching tabs loads your list, where "Processing…" appears
    } catch (e) {
      fail(e)
    } finally {
      setUploading(false)
    }
  }

  return (
    <main>
      <h1>Lumen Feed</h1>
      <AuthPanel user={user} onUser={setUser} />

      <nav className="tabs">
        <button type="button" aria-pressed={tab === 'all'} onClick={() => setTab('all')}>
          For you
        </button>
        <button type="button" aria-pressed={tab === 'following'} disabled={!user} onClick={() => setTab('following')}>
          Following
        </button>
        <button type="button" aria-pressed={tab === 'mine'} disabled={!user} onClick={() => setTab('mine')}>
          My videos
        </button>
      </nav>

      {user && (
        <form onSubmit={upload}>
          <input name="title" placeholder="Title" aria-label="Title" maxLength={100} required />
          <input name="file" type="file" aria-label="Video file" accept="video/mp4,video/webm" required />
          <button disabled={uploading}>{uploading ? 'Uploading…' : 'Upload'}</button>
        </form>
      )}

      {error && <p role="alert">{error}</p>}

      {user && tab === 'all' && <PreferencePanel onChanged={reload} onError={failMessage} />}

      {hidden && (
        <p className="toast" role="status">
          Hidden. You will see less from @{hidden.ownerUsername}.{' '}
          <button type="button" className="link" onClick={undoLess}>
            Undo
          </button>
        </p>
      )}

      {tab !== 'mine' && (
        <>
          {items.length === 0 && !loading && !error && (
            <p>{tab === 'following' ? 'Nobody you follow has posted yet.' : 'No videos yet. Sign up and upload one!'}</p>
          )}
          {items.map((item) => (
            <VideoCard key={item.id} item={item} me={user} onLike={like} onFollow={follow} onLess={less} />
          ))}
          {cursor && (
            <button type="button" className="more" disabled={loading} onClick={loadMore}>
              {loading ? 'Loading…' : 'Load more'}
            </button>
          )}
        </>
      )}

      {tab === 'mine' && (
        <>
          {mine.length === 0 && !loading && !error && <p>You have not uploaded anything yet.</p>}
          {mine.map((video) => (
            <article key={video.id}>
              {video.status === 'READY' && (
                <video
                  src={`/api/videos/${video.id}/stream`}
                  poster={`/api/videos/${video.id}/thumbnail`}
                  controls
                  preload="metadata"
                  playsInline
                />
              )}
              {video.status === 'PROCESSING' && <div className="placeholder">Processing…</div>}
              {video.status === 'FAILED' && (
                <div className="placeholder failed">Processing failed. Try a different file.</div>
              )}
              <h2>{video.title}</h2>
            </article>
          ))}
        </>
      )}
    </main>
  )
}
