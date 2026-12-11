import { useState, type FormEvent } from 'react'
import { login, register, saveToken, type PublicUser, type Session } from './auth'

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
      <div className="auth signed-in">
        <span>
          Signed in as <strong>{user.username}</strong>
        </span>
        <button
          type="button"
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
    <form className="auth" onSubmit={logIn}>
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
      <div className="auth-buttons">
        <button disabled={busy}>Log in</button>
        <button type="button" disabled={busy} onClick={() => run(register)}>
          Sign up
        </button>
      </div>
      {error && <p role="alert">{error}</p>}
    </form>
  )
}
