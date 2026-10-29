import { fetchHealth, setProfile, usesSessionAuth } from './health'
import { openSession, takeLinkCode, type SessionOutcome } from './session'

export type SignInNotice = Exclude<SessionOutcome, { ok: true }>['reason']

/** Where the page goes after its first look at the server. */
export type Entry =
  | { phase: 'ready' }
  | { phase: 'login'; notice: SignInNotice | null }

export interface EntryDeps {
  win: Pick<Window, 'location' | 'history'>
  fetchImpl: typeof fetch
}

/**
 * The first thing the page does: read the link code (and wipe it from the address bar before anything else), ask
 * `/api/health` which profile this server is, and, on a public one, sign in with the code. A server that does not
 * answer a health document is taken for the inherited editor, whose own reconnect logic then takes over.
 */
export async function resolveEntry(deps: EntryDeps): Promise<Entry> {
  const linkCode = takeLinkCode(deps.win)
  const health = await fetchHealth(deps.fetchImpl)
  if (!health) return { phase: 'ready' }
  setProfile(health.profile)
  if (!usesSessionAuth()) return { phase: 'ready' }

  if (linkCode) {
    const outcome = await openSession({ code: linkCode }, deps.fetchImpl)
    // A used link on a page that already holds a live session is not a failure.
    if (outcome.ok || health.authenticated) return { phase: 'ready' }
    return { phase: 'login', notice: outcome.reason }
  }
  return health.authenticated ? { phase: 'ready' } : { phase: 'login', notice: null }
}
