import { useEffect, useState, type FormEvent } from 'react'

type Status = 'PROCESSING' | 'READY' | 'FAILED'
type Video = { id: string; title: string; uploadedAt: string; status: Status }

async function fetchVideos(): Promise<Video[]> {
  const response = await fetch('/api/videos')
  if (!response.ok) throw new Error('Could not load videos. Is the backend running?')
  return response.json()
}

export default function App() {
  const [videos, setVideos] = useState<Video[]>([])
  const [error, setError] = useState('')
  const [uploading, setUploading] = useState(false)

  const refresh = () => fetchVideos().then(setVideos).catch((e: Error) => setError(e.message))

  useEffect(() => {
    refresh()
  }, [])

  // While anything is still processing, check again every 2 seconds. The timer stops by itself.
  const anyProcessing = videos.some((v) => v.status === 'PROCESSING')
  useEffect(() => {
    if (!anyProcessing) return
    const timer = setInterval(refresh, 2000)
    return () => clearInterval(timer)
  }, [anyProcessing])

  async function upload(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    setError('')
    setUploading(true)
    try {
      const response = await fetch('/api/videos', { method: 'POST', body: new FormData(form) })
      if (!response.ok) {
        const problem = await response.json().catch(() => null)
        throw new Error(problem?.detail ?? `Upload failed (${response.status})`)
      }
      form.reset()
      await refresh()
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setUploading(false)
    }
  }

  return (
    <main>
      <h1>Lumen Feed</h1>
      <form onSubmit={upload}>
        <input name="title" placeholder="Title" aria-label="Title" maxLength={100} required />
        <input name="file" type="file" aria-label="Video file" accept="video/mp4,video/webm" required />
        <button disabled={uploading}>{uploading ? 'Uploading…' : 'Upload'}</button>
      </form>
      {error && <p role="alert">{error}</p>}
      {videos.length === 0 && !error && <p>No videos yet.</p>}
      {videos.map((video) => (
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
    </main>
  )
}
