import { useState, type FormEvent } from 'react'
import type { SignInNotice } from '../net/entryGate'
import { openSession } from '../net/session'

/** Texts are English only: this screen exists in the public profile alone. */
const NOTICES: Record<SignInNotice, string> = {
  invalid: 'This sign-in link or token is not valid, has expired, or was already used.',
  'rate-limited': 'Too many attempts. Wait a minute and try again.',
  forbidden: 'The server refused this page. Open the editor from the address shown in game.',
  unreachable: 'The editor server cannot be reached.',
  failed: 'Sign-in failed.',
  restarted: 'The editor restarted after publishing: run /tw omnigui editor in game for a new link.',
  closed:
    'This editor session was closed: signed out in another tab, or ended by the server. Run /tw omnigui editor in game for a new link.',
}

const NO_NOTICE = 'Run /tw omnigui editor in game and open the link it prints, or enter the access token below.'

/**
 * Sign-in for the public profile: the one-time link (`#code=`) is consumed before this screen shows, so what is left is
 * the long access token. It goes to `POST /api/session` only; it is never stored, never put in a URL.
 */
export function LoginScreen({ notice, onSignedIn }: { notice: SignInNotice | null; onSignedIn: () => void }) {
  const [token, setToken] = useState('')
  const [failure, setFailure] = useState<SignInNotice | null>(notice)
  const [busy, setBusy] = useState(false)

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (!token.trim() || busy) return
    setBusy(true)
    const outcome = await openSession({ token: token.trim() })
    setBusy(false)
    setToken('')
    if (outcome.ok) {
      setFailure(null)
      onSignedIn()
    } else {
      setFailure(outcome.reason)
    }
  }

  return (
    <div className="login-screen">
      <form className="login-card" onSubmit={(event) => void submit(event)}>
        <h1>OmniGUI Editor</h1>
        <p className="panel-info">{failure ? NOTICES[failure] : NO_NOTICE}</p>
        <label className="prop-field">
          <span className="prop-label">Access token</span>
          <input
            type="password"
            autoComplete="off"
            spellCheck={false}
            value={token}
            onChange={(event) => setToken(event.target.value)}
          />
        </label>
        <button type="submit" className="save-button" disabled={busy || !token.trim()}>
          {busy ? 'Signing in…' : 'Sign in'}
        </button>
      </form>
    </div>
  )
}
