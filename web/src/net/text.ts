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

/**
 * Texts of the server's stable error codes (public profile): the envelope errors, the `error` of a failed bridge
 * result (writes, in-game test) and the validation codes worth explaining.
 */
/** The editor session belongs to one player; the host keeps it but refuses everything while that player is offline. */
export const OWNER_OFFLINE_TEXT = 'The player who opened this editor is offline: reconnect in game to continue.'

const ERROR_TEXTS: Record<string, string> = {
  // Envelope and shared
  validation: 'The menu has validation errors. Fix them and try again.',
  conflict: 'Another editor changed this menu. Reload it and try again.',
  busy: 'The server is busy. Try again in a moment.',
  forbidden: 'You are not allowed to do this.',
  unauthorized: 'Your session has expired. Sign in again.',
  not_found: 'The server could not find what was requested.',
  too_large: 'The request is too large.',
  badRequest: 'The server could not understand the request.',
  internal: 'The server could not complete the request.',
  // Writes
  notFound: 'This menu no longer exists. Reload the menu list.',
  notMenu: 'This entry is not a menu, so the editor cannot change it.',
  typeChanged: 'The type of a menu cannot be changed.',
  idChanged: 'The id of a menu cannot be changed.',
  invalidId: 'A menu id may only contain lowercase letters, digits and underscores.',
  idTaken: 'Another entry already uses this id.',
  tooDeep: 'The menu nests too deeply (over 64 levels).',
  tooLarge: 'The menu would be larger than 1 MiB.',
  idNotUnique: 'Two entries share this id, so the editor cannot tell which one to change. Rename one of them in Typewriter.',
  ownerOffline: OWNER_OFFLINE_TEXT,
  stagingFailed: 'The server could not write to the Typewriter staging.',
  // Test in game
  missingEntry: 'Select a menu to test first.',
  invalidPlayer: 'The player to open the menu on is not valid.',
  playerOffline: 'Your player is not online on the server.',
  notLoaded: 'This menu is not loaded on the server yet: publish it first.',
  openFailed: 'The server could not open the menu on your player.',
  not_session_owner: 'Only the player who opened the editor from the in-game link can test menus in game.',
  // Validation issues
  'slot.repetition.tooMany': 'A slot repetition can cover at most 1024 positions.',
}
export const GENERIC_ERROR = 'The server could not complete the request.'

/** Text for a stable server error code; the technical detail of an unknown code is never shown. */
export function errorTextForCode(code: string): string {
  return ERROR_TEXTS[code] ?? GENERIC_ERROR
}

/** The error for a failed bridge result {success:false,error,message}: public keeps the stable code, the inherited editor its sentence. */
export function failureOf(result: { message?: string; error?: string }, fallback: string): Error {
  if (isPublicProfile() && result.error) return new ServerError(result.error)
  return new Error(result.message ?? result.error ?? fallback)
}

/** Text of a validation issue: the public profile explains the codes it knows, else shows the server message. */
export function validationText(code: string, message: string): string {
  return isPublicProfile() ? (ERROR_TEXTS[code] ?? message) : message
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
