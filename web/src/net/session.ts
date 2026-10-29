import { parseHealth, type Health } from './health'

/** Sent on every state-changing request: a cross-site form cannot set it and no CORS preflight ever grants it. */
export const REQUEST_HEADER = 'X-OmniGUI-Request'

/** Key of the one-time link `<public-url>/#code=<code>`. */
const LINK_CODE_KEY = 'code'

/**
 * Reads the one-time code of the sign-in link out of the URL fragment and removes the fragment from the address bar
 * at once, so the code stays in neither the history, a screenshot nor a pasted address. Returns null when there is none.
 */
export function takeLinkCode(win: Pick<Window, 'location' | 'history'>): string | null {
  const params = new URLSearchParams(win.location.hash.replace(/^#/, ''))
  if (!params.has(LINK_CODE_KEY)) return null
  const code = params.get(LINK_CODE_KEY)?.trim() ?? ''
  win.history.replaceState(null, '', `${win.location.pathname}${win.location.search}`)
  return code || null
}

export type Credential = { code: string } | { token: string }

export type SessionOutcome =
  | { ok: true; health: Health | null }
  | { ok: false; reason: 'invalid' | 'rate-limited' | 'forbidden' | 'unreachable' | 'failed' }

/**
 * `POST /api/session` with the one-time code or the long token. The server answers by setting the HttpOnly cookie,
 * which this code never reads: the browser alone carries it from then on.
 */
export async function openSession(credential: Credential, fetchImpl: typeof fetch = fetch): Promise<SessionOutcome> {
  let response: Response
  try {
    response = await fetchImpl('/api/session', {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', [REQUEST_HEADER]: '1' },
      body: JSON.stringify(credential),
    })
  } catch {
    return { ok: false, reason: 'unreachable' }
  }
  if (response.ok) return { ok: true, health: await response.json().then(parseHealth, () => null) }
  switch (response.status) {
    case 401:
      return { ok: false, reason: 'invalid' }
    case 429:
      return { ok: false, reason: 'rate-limited' }
    case 403:
      return { ok: false, reason: 'forbidden' }
    default:
      return { ok: false, reason: 'failed' }
  }
}

/** `DELETE /api/session`: ends the session on the server and clears its cookie. Best effort, never throws. */
export async function closeSession(fetchImpl: typeof fetch = fetch): Promise<void> {
  try {
    await fetchImpl('/api/session', {
      method: 'DELETE',
      credentials: 'same-origin',
      headers: { [REQUEST_HEADER]: '1' },
    })
  } catch {
    // The page goes back to the sign-in screen either way.
  }
}
