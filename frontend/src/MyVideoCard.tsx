import { useEffect, useState } from 'react'
import { fetchDescription, fetchRun, type Description, type MyVideo, type RunView } from './api'
import { timeAgo } from './ui'

const LABELS: Record<string, string> = {
  validate: 'Check the upload',
  process: 'Make thumbnail and small copy',
  publish: 'Publish',
  describe: 'Suggest title and tags',
}

function seconds(from: string, to: string | null): string {
  if (!to) return ''
  const ms = new Date(to).getTime() - new Date(from).getTime()
  return ms < 1000 ? `${Math.max(ms, 0)} ms` : `${(ms / 1000).toFixed(1)} s`
}

/** One of your own uploads: the video (or its progress), plus what the upload pipeline did with it. */
export default function MyVideoCard({ video }: { video: MyVideo }) {
  const [run, setRun] = useState<RunView | null>(null)
  const [description, setDescription] = useState<Description | null>(null)
  const [open, setOpen] = useState(false)

  // The title and tags are written after the video is published, so look a few times.
  useEffect(() => {
    if (video.status !== 'READY') return
    let tries = 0
    let stopped = false
    const look = () => {
      fetchDescription(video.id)
        .then((d) => !stopped && setDescription(d))
        .catch(() => {
          if (!stopped && ++tries < 8) setTimeout(look, 2000)
        })
    }
    look()
    return () => {
      stopped = true
    }
  }, [video.id, video.status])

  // While the history is open, keep it fresh until the run is over.
  useEffect(() => {
    if (!open) return
    let stopped = false
    const load = () =>
      fetchRun(video.id)
        .then((r) => {
          if (stopped) return
          setRun(r)
          if (r.status === 'RUNNING') setTimeout(load, 1500)
        })
        .catch(() => {})
    load()
    return () => {
      stopped = true
    }
  }, [open, video.id])

  return (
    <article className="post">
      <div className="post-head">
        <div className="who">
          <strong>{video.title}</strong>
          <span>{timeAgo(video.uploadedAt)}</span>
        </div>
        <span className={`badge ${video.status.toLowerCase()}`}>
          {video.status === 'READY' ? 'Live' : video.status === 'PROCESSING' ? 'Processing' : 'Failed'}
        </span>
      </div>
      <div className="media">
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
        {video.status === 'FAILED' && <div className="placeholder failed">Processing failed. Try a different file.</div>}
      </div>
      <h2 className="sr-only">{video.title}</h2>

      {description && (
        <p className="ai">
          <span className="chips">
            {description.tags.map((tag) => (
              <span key={tag} className="chip">
                {tag}
              </span>
            ))}
          </span>
          {description.title !== video.title && (
            <small>
              Suggested title: “{description.title}”
              {description.provider === 'local' ? ' (made on this computer)' : ''}
            </small>
          )}
        </p>
      )}

      <details className="history" onToggle={(e) => setOpen(e.currentTarget.open)}>
        <summary>What happened to this upload</summary>
        {!run && <p className="hint">Loading…</p>}
        {run && (
          <ol className="steps">
            {run.steps.map((s, i) => (
              <li key={i} className={s.outcome.toLowerCase()}>
                <span>
                  {LABELS[s.step] ?? s.step}
                  {s.attempt > 1 ? ` (try ${s.attempt})` : ''}
                </span>
                <span>
                  {s.outcome === 'SUCCEEDED' && `done ${seconds(s.startedAt, s.finishedAt)}`}
                  {s.outcome === 'RUNNING' && 'running…'}
                  {s.outcome === 'FAILED' && 'failed'}
                  {s.outcome === 'ABANDONED' && 'worker stopped, repeated'}
                </span>
                {s.error && <small>{s.error}</small>}
              </li>
            ))}
            {run.status === 'RUNNING' && run.steps.length === 0 && <li>Waiting for a worker…</li>}
          </ol>
        )}
      </details>
    </article>
  )
}
