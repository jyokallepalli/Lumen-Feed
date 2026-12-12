import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import AuthPanel from './AuthPanel'
import PreferencePanel from './PreferencePanel'
import MyVideoCard from './MyVideoCard'
import ReelView from './ReelView'
import StatusPanel from './StatusPanel'
import TopicPanel from './TopicPanel'
import VideoCard from './VideoCard'
import { describeChanges, isEmpty, type Changes } from './changes'
import { Avatar, Dialog, Icon } from './ui'
import {
  fetchFeed,
  fetchMine,
  searchVideos,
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
  const [panel, setPanel] = useState<'upload' | 'tune' | 'account' | 'status' | null>(null)
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<{ text: string; items: FeedItem[] } | null>(null)
  const [reel, setReel] = useState(false)
  const [changes, setChanges] = useState<Changes | null>(null)
  const itemsRef = useRef<FeedItem[]>([]) // the feed as it was before a re-rank, to say what changed
  const tuningRef = useRef(false) // true while a slider or topic change is waiting for the new feed
  const watchingRef = useRef<string | null>(null) // the video on screen in the reel
  itemsRef.current = items

  const fail = (e: unknown) => setError((e as Error).message)
  const failMessage = useCallback((message: string) => setError(message), [])
  const reload = useCallback(() => setReloadKey((k) => k + 1), [])
  // A slider or topic changed: reload, and remember to explain what moved.
  const tuned = useCallback(() => {
    tuningRef.current = true
    setReloadKey((k) => k + 1)
  }, [])
  const onActive = useCallback((id: string) => {
    watchingRef.current = id
  }, [])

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

  // Close the account window once you are signed in.
  useEffect(() => {
    if (user) setPanel((p) => (p === 'account' ? null : p))
  }, [user])

  // Tabs that need a login fall back to the main feed when you log out.
  useEffect(() => {
    if (!user && tab !== 'all') setTab('all')
  }, [user, tab])


  // Load the first page whenever the tab or the signed-in person changes.
  const userId = user?.id
  // A new tab or a different person starts with a clean slate.
  useEffect(() => {
    setChanges(null)
    setResults(null)
  }, [tab, userId])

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
            let next = page.items
            const before = itemsRef.current
            if (tuningRef.current && tab === 'all') {
              // In the reel, the video you are watching stays first and the rest are re-ranked after it.
              const watching = reel ? before.find((i) => i.id === watchingRef.current) : undefined
              if (watching) {
                next = [next.find((i) => i.id === watching.id) ?? watching, ...next.filter((i) => i.id !== watching.id)]
              }
              const diff = describeChanges(before, next)
              setChanges(isEmpty(diff) ? null : diff)
            }
            tuningRef.current = false
            setItems(next)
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

  // Likes, follows and hides apply to the feed and to search results alike.
  function patch(change: (list: FeedItem[]) => FeedItem[]) {
    setItems(change)
    setResults((r) => (r ? { ...r, items: change(r.items) } : r))
  }

  async function search(event: FormEvent) {
    event.preventDefault()
    const text = query.trim()
    if (!text) {
      setResults(null)
      return
    }
    setError('')
    try {
      setResults({ text, items: await searchVideos(text) })
    } catch (e) {
      fail(e)
    }
  }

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
      patch((all) =>
        all.map((i) => (i.id === item.id ? { ...i, likedByMe: state.liked, likeCount: state.likeCount } : i)),
      )
    } catch (e) {
      fail(e)
    }
  }

  async function follow(item: FeedItem) {
    try {
      const profile = await setFollow(item.ownerUsername, !item.followingOwner)
      patch((all) =>
        all.map((i) => (i.ownerId === item.ownerId ? { ...i, followingOwner: profile.followedByMe } : i)),
      )
    } catch (e) {
      fail(e)
    }
  }

  async function less(item: FeedItem) {
    try {
      await setLessLikeThis(item.id, true)
      patch((all) => all.filter((i) => i.id !== item.id))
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
      setPanel(null)
      if (tab === 'mine') setMine(await fetchMine())
      else setTab('mine') // switching tabs loads your list, where "Processing…" appears
    } catch (e) {
      fail(e)
    } finally {
      setUploading(false)
    }
  }

  const tabButton = (id: Tab, label: string, icon: 'home' | 'users' | 'film', needsLogin: boolean) => (
    <button
      type="button"
      className="nav-item"
      aria-label={label}
      aria-current={tab === id ? 'page' : undefined}
      disabled={needsLogin && !user}
      title={needsLogin && !user ? 'Log in first' : undefined}
      onClick={() => setTab(id)}
    >
      <Icon name={icon} filled={false} />
      <span>{label}</span>
    </button>
  )

  const actionButtons = (
    <>
      <button
        type="button"
        className="nav-item"
        aria-label="Upload"
        disabled={!user}
        title={user ? undefined : 'Log in first'}
        onClick={() => setPanel('upload')}
      >
        <Icon name="plus" />
        <span>Upload</span>
      </button>
      {user && tab === 'all' && (
        <button type="button" className="nav-item narrow-only" aria-label="Tune your feed" onClick={() => setPanel('tune')}>
          <Icon name="sliders" />
          <span>Tune</span>
        </button>
      )}
    </>
  )

  const tuning =
    user && tab === 'all' ? (
      <>
        <PreferencePanel onChanged={tuned} onError={failMessage} />
        <TopicPanel onChanged={tuned} onError={failMessage} />
      </>
    ) : null

  const shown = results ? results.items : items
  const canReel = (tab === 'all' || tab === 'following') && !results

  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">Lumen</div>
        <nav aria-label="Main">
          {tabButton('all', 'For you', 'home', false)}
          {tabButton('following', 'Following', 'users', true)}
          {tabButton('mine', 'My videos', 'film', true)}
          {actionButtons}
          <button type="button" className="nav-item" aria-label="Server status" onClick={() => setPanel('status')}>
            <Icon name="chart" />
            <span>Status</span>
          </button>
        </nav>
        <button type="button" className="nav-item account-btn narrow-only" aria-label={user ? 'Account' : 'Log in'} onClick={() => setPanel('account')}>
          {user ? <Avatar name={user.username} size={28} /> : <Icon name="user" />}
          <span>{user ? user.username : 'Log in'}</span>
        </button>
      </aside>

      <main className="feed-col">
        <header className="topbar">
          <div className="brand">Lumen</div>
          <button type="button" className="icon-btn" aria-label={user ? 'Account' : 'Log in'} onClick={() => setPanel('account')}>
            {user ? <Avatar name={user.username} size={28} /> : <Icon name="user" />}
          </button>
        </header>
        <h1 className="sr-only">Lumen Feed</h1>

        {tab !== 'mine' && (
          <form className="search" role="search" onSubmit={search}>
            <input
              type="search"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value)
                if (e.target.value === '') setResults(null)
              }}
              placeholder="Search videos or topics"
              aria-label="Search videos or topics"
              maxLength={50}
            />
            <button className="secondary">Search</button>
          </form>
        )}

        {error && <p role="alert">{error}</p>}

        {hidden && (
          <p className="toast" role="status">
            Hidden. You will see less from @{hidden.ownerUsername}.{' '}
            <button type="button" className="link" onClick={undoLess}>
              Undo
            </button>
          </p>
        )}

        {changes && tab === 'all' && !results && (
          <div className="changes" role="status">
            <div className="changes-head">
              <strong>Your feed changed</strong>
              <button type="button" className="link" onClick={() => setChanges(null)}>
                Dismiss
              </button>
            </div>
            <ul>
              {changes.moved.map((m) => (
                <li key={m.id}>
                  <span className={m.to < m.from ? 'up' : 'down'}>{m.to < m.from ? '▲' : '▼'}</span> “{m.title}” from #{m.from} to #{m.to}
                </li>
              ))}
              {changes.added.map((t) => (
                <li key={'in' + t}>
                  <span className="up">＋</span> “{t}” entered your top 10
                </li>
              ))}
              {changes.removed.map((t) => (
                <li key={'out' + t}>
                  <span className="down">−</span> “{t}” left your top 10
                </li>
              ))}
            </ul>
          </div>
        )}

        {tab !== 'mine' && (
          <>
            {results && (
              <div className="feed-head">
                <h2>
                  {results.items.length} {results.items.length === 1 ? 'result' : 'results'} for “{results.text}”
                </h2>
                <button
                  type="button"
                  className="link"
                  onClick={() => {
                    setResults(null)
                    setQuery('')
                  }}
                >
                  Clear
                </button>
              </div>
            )}
            {canReel && shown.length > 0 && (
              <div className="feed-head">
                <h2>{tab === 'all' ? 'For you' : 'Following'}</h2>
                <button type="button" className="pill quiet" onClick={() => setReel(true)}>
                  Reel view
                </button>
              </div>
            )}
            {loading && shown.length === 0 && !results && (
              <>
                <div className="post skeleton" aria-hidden="true" />
                <div className="post skeleton" aria-hidden="true" />
              </>
            )}
            {shown.length === 0 && !loading && !error && (
              <div className="empty">
                <h2>{results ? 'No matches' : tab === 'following' ? 'Nothing here yet' : 'No videos yet'}</h2>
                <p>
                  {results
                    ? 'Try a different word, or a topic like “baking”.'
                    : tab === 'following'
                      ? 'Nobody you follow has posted yet.'
                      : 'Sign up and upload the first one.'}
                </p>
              </div>
            )}
            {shown.map((item) => (
              <VideoCard key={item.id} item={item} me={user} onLike={like} onFollow={follow} onLess={less} />
            ))}
            {cursor && !results && (
              <button type="button" className="secondary more" disabled={loading} onClick={loadMore}>
                {loading ? 'Loading…' : 'Load more'}
              </button>
            )}
          </>
        )}

        {tab === 'mine' && (
          <>
            {mine.length === 0 && !loading && !error && (
              <div className="empty">
                <h2>No uploads yet</h2>
                <p>Use Upload to add your first video.</p>
              </div>
            )}
            {mine.map((video) => (
              <MyVideoCard key={video.id} video={video} />
            ))}
          </>
        )}
      </main>

      <aside className="rail">
        <AuthPanel user={user} onUser={setUser} />
        {!reel && panel !== 'tune' && tuning}
        <p className="rail-note">Lumen Feed · a portfolio project</p>
      </aside>

      <Dialog open={panel === 'upload'} title="New video" onClose={() => setPanel(null)}>
        <form className="upload" onSubmit={upload}>
          <input name="title" placeholder="Title" aria-label="Title" maxLength={100} required />
          <input name="file" type="file" aria-label="Video file" accept="video/mp4,video/webm" required />
          <button className="primary" disabled={uploading}>
            {uploading ? 'Uploading…' : 'Upload'}
          </button>
        </form>
      </Dialog>
      <Dialog open={panel === 'tune'} title="Tune your feed" onClose={() => setPanel(null)}>
        {tuning}
      </Dialog>
      <Dialog open={panel === 'account'} title="Account" onClose={() => setPanel(null)}>
        <AuthPanel user={user} onUser={setUser} />
        <button type="button" className="secondary" onClick={() => setPanel('status')}>
          Server status
        </button>
      </Dialog>
      <Dialog open={panel === 'status'} title="Server status" onClose={() => setPanel(null)}>
        <StatusPanel />
      </Dialog>

      <nav className="tabbar" aria-label="Main">
        {tabButton('all', 'For you', 'home', false)}
        {tabButton('following', 'Following', 'users', true)}
        {actionButtons}
        {tabButton('mine', 'My videos', 'film', true)}
      </nav>

      {reel && (
        <ReelView
          items={items}
          me={user}
          hasMore={cursor !== null}
          loading={loading}
          onLoadMore={loadMore}
          onLike={like}
          onFollow={follow}
          onLess={less}
          onActive={onActive}
          onClose={() => setReel(false)}
          tuning={tuning}
        />
      )}
    </div>
  )
}
