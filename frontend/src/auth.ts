export type PublicUser = { id: string; username: string }
export type Session = { token: string; user: PublicUser }

const KEY = 'lumen.token'

// Kept in localStorage so a refresh keeps you signed in. Trade-off: any script on the page
// could read it. A production app would use an httpOnly cookie instead.
export function loadToken(): string | null {
  try {
    return localStorage.getItem(KEY)
  } catch {
    return null
  }
}

export function saveToken(token: string | null) {
  try {
    if (token) localStorage.setItem(KEY, token)
    else localStorage.removeItem(KEY)
  } catch {
    // storage unavailable: you will simply have to sign in again after a refresh
  }
}

async function send(path: 'register' | 'login', username: string, password: string): Promise<Session> {
  const response = await fetch(`/api/auth/${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password }),
  })
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new Error(problem?.detail ?? `Request failed (${response.status})`)
  }
  return response.json()
}

export const register = (username: string, password: string) => send('register', username, password)
export const login = (username: string, password: string) => send('login', username, password)

/** The signed-in user, or null when the token is missing, expired or rejected. */
export async function fetchMe(token: string): Promise<PublicUser | null> {
  const response = await fetch('/api/auth/me', { headers: { Authorization: `Bearer ${token}` } })
  if (response.status === 401) return null
  if (!response.ok) throw new Error(`Could not check your login (${response.status})`)
  return response.json()
}
