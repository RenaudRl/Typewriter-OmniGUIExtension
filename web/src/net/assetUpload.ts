import { REQUEST_HEADER } from './session'

/** Longest id the public host accepts (`[a-z0-9_]{1,64}`). */
const MAX_ID_LENGTH = 64

/**
 * The id a custom image gets from its file name: lowercase letters, digits and underscores, at most 64 of them.
 * `null` when nothing usable is left (the host would answer `INVALID_NAME`).
 */
export function customAssetId(fileName: string): string | null {
  const id = fileName
    .replace(/\.png$/i, '')
    .toLowerCase()
    .replace(/[^a-z0-9_]+/g, '_')
    .replace(/^_+/, '')
    .slice(0, MAX_ID_LENGTH)
    .replace(/_+$/, '')
  return id || null
}

/** What `uploadFailure` reads: `{success:true}` or `{success:false, code}`. */
export type UploadResult = { success: true } | { success: false; code: string }

/**
 * Sends one PNG to `POST /api/assets/custom/{id}` (raw body, `Content-Type: image/png`). The host answers 200, or a
 * status with `{"success":false,"code":...}` in the body (400, 408, 409, 413, 415, 422), or 401 / 403 without a
 * session or from a foreign origin. Never throws: a network failure is a `NETWORK` code.
 */
export async function uploadCustomPng(file: Blob & { name: string }, fetchImpl: typeof fetch = fetch): Promise<UploadResult> {
  const id = customAssetId(file.name)
  if (!id) return { success: false, code: 'INVALID_NAME' }
  let response: Response
  try {
    response = await fetchImpl(`/api/assets/custom/${id}`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'image/png', [REQUEST_HEADER]: '1' },
      body: file,
    })
  } catch {
    return { success: false, code: 'NETWORK' }
  }
  if (response.ok) return { success: true }
  const code = await response.json().then((body: unknown) => bodyCode(body), () => undefined)
  return { success: false, code: code ?? codeOfStatus(response.status) }
}

function bodyCode(body: unknown): string | undefined {
  if (typeof body !== 'object' || body === null) return undefined
  const { code, error } = body as { code?: unknown; error?: unknown }
  // The host puts the stable code alone in `error` as well (never a sentence): same value, read either way.
  if (typeof code === 'string') return code
  return typeof error === 'string' && /^[A-Z_]+$/.test(error) ? error : undefined
}

function codeOfStatus(status: number): string {
  switch (status) {
    case 401:
      return 'UNAUTHORIZED'
    case 403:
      return 'FORBIDDEN'
    case 408:
      return 'TIMEOUT'
    case 503:
      return 'UNAVAILABLE'
    case 413:
      return 'TOO_LARGE'
    default:
      return 'FAILED'
  }
}
