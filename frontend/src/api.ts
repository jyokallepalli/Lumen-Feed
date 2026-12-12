import { loadToken } from './auth'

export type Status = 'PROCESSING' | 'READY' | 'FAILED'

export type Reason = { factor: string; text: string; points: number }

export type FeedItem = {
  id: string
  title: string
  ownerId: string
  ownerUsername: string
  uploadedAt: string
  likeCount: number
  likedByMe: boolean
  followingOwner: boolean
  why: Reason[]
  views: number
}
export type Prefs = { recency: number; popularity: number; following: number; discovery: number }
export type FeedPage = { items: FeedItem[]; nextCursor: string | null }
export type MyVideo = { id: string; title: string; uploadedAt: string; status: Status }
export type LikeState = { liked: boolean; likeCount: number }
export type Profile = { id: string; username: string; followers: number; following: number; followedByMe: boolean }

/** Calls the backend, adding the login token when there is one. Errors carry the server's message. */
async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers)
  const token = loadToken()
  if (token) headers.set('Authorization', `Bearer ${token}`)
  const response = await fetch(path, { ...init, headers })
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new Error(problem?.detail ?? `Request failed (${response.status})`)
  }
  const text = await response.text() // some answers (a delete) have no body
  return (text ? JSON.parse(text) : undefined) as T
}

export function fetchFeed(followingOnly: boolean, after: string | null): Promise<FeedPage> {
  const params = new URLSearchParams()
  if (followingOnly) params.set('following', 'true')
  if (after) params.set('after', after)
  return request(`/api/feed?${params}`)
}

export const fetchMine = () => request<MyVideo[]>('/api/videos/mine')
export const setLike = (id: string, liked: boolean) =>
  request<LikeState>(`/api/videos/${id}/like`, { method: liked ? 'PUT' : 'DELETE' })
export const setFollow = (username: string, follow: boolean) =>
  request<Profile>(`/api/users/${encodeURIComponent(username)}/follow`, { method: follow ? 'PUT' : 'DELETE' })
export const uploadVideo = (form: FormData) => request<MyVideo>('/api/videos', { method: 'POST', body: form })
export const fetchPrefs = () => request<Prefs>('/api/me/preferences')
export const savePrefs = (prefs: Prefs) =>
  request<Prefs>('/api/me/preferences', {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(prefs),
  })
export const setLessLikeThis = (id: string, less: boolean) =>
  request<{ hidden: boolean }>(`/api/videos/${id}/less`, { method: less ? 'PUT' : 'DELETE' })

/** "I started playing this." Fire and forget: a failed view count must never get in the way of playing. */
export const recordView = (id: string) => request<unknown>(`/api/videos/${id}/view`, { method: 'POST' }).catch(() => {})

export type RunStep = {
  step: string
  attempt: number
  outcome: 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'ABANDONED'
  startedAt: string
  finishedAt: string | null
  error: string | null
}
export type RunView = { status: 'RUNNING' | 'SUCCEEDED' | 'FAILED'; error: string | null; steps: RunStep[] }
export type Description = { title: string; tags: string[]; provider: string }

/** What happened to one of your uploads, step by step. */
export const fetchRun = (id: string) => request<RunView>(`/api/videos/${id}/run`)
/** The suggested title and tags (a 404 means "not written yet"). */
export const fetchDescription = (id: string) => request<Description>(`/api/videos/${id}/ai`)

export type TopicCount = { topic: string; videos: number }
export type TopicChoice = { topic: string; weight: 1 | -1 }
export type Comment = { id: string; username: string; body: string; createdAt: string; mine: boolean }
export type Metrics = {
  users: number
  videos: number
  views: number
  comments: number
  workflowRuns: Record<string, number>
  llm: Record<string, number>
}

/** Topics used by the most videos, to offer as choices. */
export const fetchPopularTopics = () => request<TopicCount[]>('/api/topics')
export const fetchMyTopics = () => request<TopicChoice[]>('/api/me/topics')
export const setTopic = (topic: string, weight: 1 | -1) =>
  request<TopicChoice>(`/api/me/topics/${encodeURIComponent(topic)}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ weight }),
  })
export const clearTopic = (topic: string) =>
  request<unknown>(`/api/me/topics/${encodeURIComponent(topic)}`, { method: 'DELETE' })

export const fetchComments = (id: string) => request<Comment[]>(`/api/videos/${id}/comments`)
export const addComment = (id: string, body: string) =>
  request<Comment>(`/api/videos/${id}/comments`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ body }),
  })
export const deleteComment = (id: string) => request<unknown>(`/api/comments/${id}`, { method: 'DELETE' })

export const searchVideos = (q: string) => request<FeedItem[]>(`/api/search?q=${encodeURIComponent(q)}`)
export const fetchMetrics = () => request<Metrics>('/api/metrics')
