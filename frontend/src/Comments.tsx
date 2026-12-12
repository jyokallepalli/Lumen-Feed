import { useEffect, useState, type FormEvent } from 'react'
import { addComment, deleteComment, fetchComments, type Comment } from './api'
import type { PublicUser } from './auth'
import { Avatar, timeAgo } from './ui'

/** The comments under one video. Anyone can read; writing needs a login. */
export default function Comments({ videoId, me }: { videoId: string; me: PublicUser | null }) {
  const [comments, setComments] = useState<Comment[] | null>(null)
  const [text, setText] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    let stale = false
    fetchComments(videoId)
      .then((list) => !stale && setComments(list))
      .catch((e) => !stale && setError((e as Error).message))
    return () => {
      stale = true
    }
  }, [videoId, me?.id])

  async function submit(event: FormEvent) {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      const created = await addComment(videoId, text)
      setComments((list) => [created, ...(list ?? [])])
      setText('')
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  async function remove(id: string) {
    try {
      await deleteComment(id)
      setComments((list) => (list ?? []).filter((c) => c.id !== id))
    } catch (e) {
      setError((e as Error).message)
    }
  }

  return (
    <section className="comments" aria-label="Comments">
      {me && (
        <form onSubmit={submit} className="comment-form">
          <input
            value={text}
            onChange={(e) => setText(e.target.value)}
            placeholder="Add a comment…"
            aria-label="Add a comment"
            maxLength={300}
            required
          />
          <button className="pill" disabled={busy || text.trim() === ''}>
            Post
          </button>
        </form>
      )}
      {!me && <p className="hint">Log in to comment.</p>}
      {error && <p role="alert">{error}</p>}
      {comments === null && !error && <p className="hint">Loading…</p>}
      {comments?.length === 0 && <p className="hint">No comments yet.</p>}
      <ul>
        {comments?.map((c) => (
          <li key={c.id}>
            <Avatar name={c.username} size={28} />
            <div className="comment-body">
              <p>
                <strong>@{c.username}</strong> <span className="hint">{timeAgo(c.createdAt)}</span>
              </p>
              <p>{c.body}</p>
            </div>
            {c.mine && (
              <button type="button" className="link" onClick={() => remove(c.id)}>
                Delete
              </button>
            )}
          </li>
        ))}
      </ul>
    </section>
  )
}
