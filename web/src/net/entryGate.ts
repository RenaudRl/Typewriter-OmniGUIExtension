import { fetchHealth, isPublicProfile, setProfile, usesSessionAuth } from './health'
import { openSession, takeLinkCode, type SessionOutcome } from './session'

/**
 * Why the sign-in screen shows: a refused sign-in, the editor having restarted after a publish, or the server having
 * closed the session of an open page (`closed`).
 */
export type SignInNotice = Exclude<SessionOutcome, { ok: true }>['reason'] | 'restarted' | 'closed'

/** Where the page goes after its first look at the server. */
export type Entry =
  | { phase: 'ready' }
  | { phase: 'login'; notice: SignInNotice | null }

export interface EntryDeps {
  win: Pick<Window, 'location' | 'history'>
  fetchImpl: typeof fetch
  /** Loads the runtime config the inherited editor's server serves; the public profile never asks for it (404). */
  loadRuntimeConfig?: () => Promise<void>
}

/**
 * The first thing the page does: read the link code (and wipe it from the address bar before anything else), ask
 * `/api/health` which profile this server is, and, on a public one, sign in with the code. A server that does not
 * answer a health document is taken for the inherited editor, whose own reconnect logic then takes over.
 */
export async function resolveEntry(deps: EntryDeps): Promise<Entry> {
  const linkCode = takeLinkCode(deps.win)
  const health = await fetchHealth(deps.fetchImpl)
  if (health) setProfile(health.profile)
  if (!isPublicProfile()) await deps.loadRuntimeConfig?.()
  if (!health || !usesSessionAuth()) return { phase: 'ready' }

  if (linkCode) {
    const outcome = await openSession({ code: linkCode }, deps.fetchImpl)
    // A used link on a page that already holds a live session is not a failure.
    if (outcome.ok || health.authenticated) return { phase: 'ready' }
    return { phase: 'login', notice: outcome.reason }
  }
  return health.authenticated ? { phase: 'ready' } : { phase: 'login', notice: null }
}

/**
 * A link opened in a page that is already open changes only the fragment (`hashchange`): the code is taken and
 * exchanged exactly as at load. Null when the page has no session mode or the fragment holds no code.
 */
export async function openLinkFromHash(
  deps: Pick<EntryDeps, 'win' | 'fetchImpl'>,
): Promise<SessionOutcome | null> {
  if (!usesSessionAuth()) return null
  const linkCode = takeLinkCode(deps.win)
  return linkCode ? openSession({ code: linkCode }, deps.fetchImpl) : null
}
