import { z } from 'zod'

/**
 * `GET /api/health` and the editor profile it selects.
 *
 * A server answering WITHOUT a `capabilities` field is the inherited BTC editor: every behaviour of the
 * front stays as it was (token in the URL, French texts, upload over the socket). A server answering WITH the
 * field is the public OmniGUI host: the list is exhaustive, so a capability that is absent or unknown is off
 * (fail-closed), and the session cookie replaces the token.
 */

export const CAPABILITY_AUTH_SESSION = 'auth.session'
export const CAPABILITY_ASSETS_UPLOAD = 'assets.upload'
export const CAPABILITY_TEST_IN_GAME = 'menus.test-in-game'
export const CAPABILITY_TYPEWRITER_ICONS = 'icons.typewriter'
/** The host decides state conditions in three values (true, false, undecidable), as `stateCases.json` says. */
export const CAPABILITY_THREE_VALUED_STATES = 'states.three-valued'

export type EditorProfile =
  | { kind: 'legacy' }
  | { kind: 'public'; capabilities: ReadonlySet<string> }

export interface Health {
  profile: EditorProfile
  authenticated: boolean
}

export const LEGACY_PROFILE: EditorProfile = { kind: 'legacy' }

/** `capabilities` stays `unknown` here: its absence (legacy) and its malformed form (fail-closed) are told apart by hand. */
const HealthSchema = z.object({
  authenticated: z.boolean().optional(),
  capabilities: z.unknown().optional(),
})

/** The profile a health answer designates, or `null` when the answer is not a health document at all. */
export function parseHealth(raw: unknown): Health | null {
  const parsed = HealthSchema.safeParse(raw)
  if (!parsed.success) return null
  const { capabilities, authenticated } = parsed.data
  if (capabilities === undefined) return { profile: LEGACY_PROFILE, authenticated: authenticated ?? false }
  const list = Array.isArray(capabilities) ? capabilities.filter((item): item is string => typeof item === 'string') : []
  return { profile: { kind: 'public', capabilities: new Set(list) }, authenticated: authenticated ?? false }
}

/** `null` when the server cannot be reached or does not answer a health document: the caller decides what that means. */
export async function fetchHealth(fetchImpl: typeof fetch = fetch): Promise<Health | null> {
  try {
    const response = await fetchImpl('/api/health', { credentials: 'same-origin', cache: 'no-store' })
    if (!response.ok) return null
    return parseHealth(await response.json())
  } catch {
    return null
  }
}

// ─── The profile of this page load ──────────────────────────────────────────────

let current: EditorProfile = LEGACY_PROFILE
const listeners = new Set<() => void>()

export function getProfile(): EditorProfile {
  return current
}

export function setProfile(profile: EditorProfile): void {
  if (profile === current) return
  current = profile
  listeners.forEach((listener) => listener())
}

export function onProfileChange(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export const isPublicProfile = (): boolean => current.kind === 'public'

/** Legacy editors have every feature; a public one only those the server listed. */
export function hasCapability(capability: string): boolean {
  return current.kind === 'legacy' || current.capabilities.has(capability)
}

/** The session cookie (not a token) authenticates this page: no token is ever read, stored or put in a URL. */
export const usesSessionAuth = (): boolean => hasCapability(CAPABILITY_AUTH_SESSION) && isPublicProfile()
