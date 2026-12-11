import { loadToken } from './auth'

export type Status = 'PROCESSING' | 'READY' | 'FAILED'

export type FeedItem = {
  id: string
  title: string
  ownerId: string
  ownerUsername: string
  uploadedAt: string
  likeCount: number
  likedByMe: boolean
  followingOwner: boolean
}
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
  return response.json()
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
