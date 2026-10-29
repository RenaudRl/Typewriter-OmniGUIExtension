import { isPublicProfile } from './health'

/**
 * The text of the current profile: the inherited BTC editor keeps its French, the public OmniGUI editor reads English.
 * Both spellings sit at the call site so a text and its translation are edited together.
 */
export function ui(french: string, english: string): string {
  return isPublicProfile() ? english : french
}

/** An error envelope `{"ok":false,"error":<code>}` from the server. `message` stays the raw `error` for the inherited profile. */
export class ServerError extends Error {
  readonly code: string

  constructor(code: string) {
    super(code)
    this.name = 'ServerError'
    this.code = code
  }
}

/** A failure the front itself explains (too large to send, connection lost): its message is already a final text. */
export class ClientError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'ClientError'
  }
}

/** Texts of the server's stable error codes (public profile). */
const ERROR_TEXTS: Record<string, string> = {
  validation: 'The menu has validation errors. Fix them and try again.',
  conflict: 'Another editor changed this menu. Reload it and try again.',
  busy: 'The server is busy. Try again in a moment.',
  forbidden: 'You are not allowed to do this.',
  unauthorized: 'Your session has expired. Sign in again.',
  not_session_owner: 'This action is only available to the player who opened the editor.',
  not_found: 'The server could not find what was requested.',
  too_large: 'The request is too large.',
}

export const GENERIC_ERROR = 'The server could not complete the request.'

/** Text for a stable server error code; the technical detail of an unknown code is never shown. */
export function errorTextForCode(code: string): string {
  return ERROR_TEXTS[code.toLowerCase()] ?? GENERIC_ERROR
}

/**
 * What to show for a failed request. The inherited profile keeps showing the server's own sentence; the public one
 * shows a text chosen by the error code, with a generic fallback.
 */
export function describeError(error: unknown): string {
  const raw = error instanceof Error ? error.message : String(error)
  if (!isPublicProfile() || error instanceof ClientError) return raw
  return errorTextForCode(error instanceof ServerError ? error.code : raw)
}
