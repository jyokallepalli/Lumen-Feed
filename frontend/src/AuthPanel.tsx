import { useState, type FormEvent } from 'react'
import { login, register, saveToken, type PublicUser, type Session } from './auth'
import { Avatar } from './ui'

type Props = { user: PublicUser | null; onUser: (user: PublicUser | null) => void }

export default function AuthPanel({ user, onUser }: Props) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function run(action: (u: string, p: string) => Promise<Session>) {
    setError('')
    setBusy(true)
    try {
      const session = await action(username, password)
      saveToken(session.token)
      setPassword('')
      onUser(session.user)
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  function logIn(event: FormEvent) {
    event.preventDefault()
    run(login)
  }

  if (user) {
    return (
      <div className="card account">
        <Avatar name={user.username} size={44} />
        <div className="who">
          <strong>{user.username}</strong>
          <span>Signed in</span>
        </div>
        <button
          type="button"
          className="pill quiet"
          onClick={() => {
            saveToken(null)
            onUser(null)
          }}
        >
          Log out
        </button>
      </div>
    )
  }

  return (
    <form className="card auth" onSubmit={logIn}>
      <h2>Welcome to Lumen</h2>
      <p>Log in to like, follow and shape your feed.</p>
      <input
        value={username}
        onChange={(e) => setUsername(e.target.value)}
        placeholder="Username"
        aria-label="Username"
        autoComplete="username"
        required
      />
      <input
        value={password}
        onChange={(e) => setPassword(e.target.value)}
        type="password"
        placeholder="Password (8+ characters)"
        aria-label="Password"
        autoComplete="current-password"
        required
      />
      <button className="primary" disabled={busy}>
        Log in
      </button>
      <button type="button" className="secondary" disabled={busy} onClick={() => run(register)}>
        Create account
      </button>
      {error && <p role="alert">{error}</p>}
    </form>
  )
}
