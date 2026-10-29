import { afterEach, describe, expect, it, vi } from 'vitest'
import { resolveEntry } from './entryGate'
import { LEGACY_PROFILE, setProfile } from './health'
import { closeSession, openSession, takeLinkCode } from './session'

afterEach(() => setProfile(LEGACY_PROFILE))

function page(hash: string, search = '') {
  return {
    location: { hash, search, pathname: '/' } as Location,
    history: { replaceState: vi.fn() } as unknown as History,
  }
}

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

const PUBLIC_ANONYMOUS = { status: 'ok', api: 1, authenticated: false, capabilities: ['auth.session'] }
const PUBLIC_SIGNED_IN = { ...PUBLIC_ANONYMOUS, authenticated: true }

describe('takeLinkCode', () => {
  it('returns the code and wipes the fragment from the address bar at once', () => {
    const win = page('#code=abc123', '?x=1')
    expect(takeLinkCode(win)).toBe('abc123')
    expect(win.history.replaceState).toHaveBeenCalledWith(null, '', '/?x=1')
  })

  it('leaves the address bar alone when there is no code', () => {
    const win = page('#other=1')
    expect(takeLinkCode(win)).toBeNull()
    expect(win.history.replaceState).not.toHaveBeenCalled()
  })

  it('wipes an empty code too, without returning it', () => {
    const win = page('#code=')
    expect(takeLinkCode(win)).toBeNull()
    expect(win.history.replaceState).toHaveBeenCalled()
  })
})

describe('openSession', () => {
  it('posts the credential with the request header, the cookie mode and nothing in the URL', async () => {
    const fetchImpl = vi.fn(async () => json(PUBLIC_SIGNED_IN))
    const outcome = await openSession({ token: 'long-secret' }, fetchImpl as unknown as typeof fetch)

    expect(outcome.ok).toBe(true)
    const [url, init] = fetchImpl.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/session')
    expect(url).not.toContain('long-secret')
    expect(init.method).toBe('POST')
    expect(init.credentials).toBe('same-origin')
    expect((init.headers as Record<string, string>)['X-OmniGUI-Request']).toBe('1')
    expect(JSON.parse(init.body as string)).toEqual({ token: 'long-secret' })
  })

  it.each([
    [401, 'invalid'],
    [429, 'rate-limited'],
    [403, 'forbidden'],
    [500, 'failed'],
  ] as const)('maps HTTP %i to %s', async (status, reason) => {
    const outcome = await openSession({ code: 'x' }, (async () => json({ error: status }, status)) as unknown as typeof fetch)
    expect(outcome).toEqual({ ok: false, reason })
  })

  it('reports an unreachable server', async () => {
    const outcome = await openSession({ code: 'x' }, (() => Promise.reject(new Error('down'))) as unknown as typeof fetch)
    expect(outcome).toEqual({ ok: false, reason: 'unreachable' })
  })
})

describe('closeSession', () => {
  it('sends DELETE with the request header and never throws', async () => {
    const fetchImpl = vi.fn(async () => new Response(null, { status: 204 }))
    await closeSession(fetchImpl as unknown as typeof fetch)
    const [, init] = fetchImpl.mock.calls[0] as unknown as [string, RequestInit]
    expect(init.method).toBe('DELETE')
    await expect(closeSession((() => Promise.reject(new Error('down'))) as unknown as typeof fetch)).resolves.toBeUndefined()
  })
})

describe('resolveEntry', () => {
  it('exchanges the link code for a session, after wiping it from the URL', async () => {
    const win = page('#code=onetime')
    const fetchImpl = vi.fn(async (url: string) => (url === '/api/health' ? json(PUBLIC_ANONYMOUS) : json(PUBLIC_SIGNED_IN)))

    const entry = await resolveEntry({ win, fetchImpl: fetchImpl as unknown as typeof fetch })

    expect(entry).toEqual({ phase: 'ready' })
    expect(win.history.replaceState).toHaveBeenCalledTimes(1)
    const post = fetchImpl.mock.calls.find(([url]) => url === '/api/session') as unknown as [string, RequestInit]
    expect(JSON.parse(post[1].body as string)).toEqual({ code: 'onetime' })
    // The code never travels in a URL.
    expect(fetchImpl.mock.calls.every(([url]) => !String(url).includes('onetime'))).toBe(true)
  })

  it('goes to the sign-in screen, with the reason, when the code is refused', async () => {
    const fetchImpl = async (url: string) => (url === '/api/health' ? json(PUBLIC_ANONYMOUS) : json({ error: 401 }, 401))
    const entry = await resolveEntry({ win: page('#code=used'), fetchImpl: fetchImpl as unknown as typeof fetch })
    expect(entry).toEqual({ phase: 'login', notice: 'invalid' })
  })

  it('goes to the sign-in screen without a link and without a session', async () => {
    const entry = await resolveEntry({ win: page(''), fetchImpl: (async () => json(PUBLIC_ANONYMOUS)) as unknown as typeof fetch })
    expect(entry).toEqual({ phase: 'login', notice: null })
  })

  it('opens the editor when the browser already holds a live session', async () => {
    const entry = await resolveEntry({ win: page(''), fetchImpl: (async () => json(PUBLIC_SIGNED_IN)) as unknown as typeof fetch })
    expect(entry).toEqual({ phase: 'ready' })
  })

  it('leaves the inherited editor untouched: no session call, no sign-in screen', async () => {
    const fetchImpl = vi.fn(async () => json({ status: 'ok', port: 8082 }))
    const entry = await resolveEntry({ win: page(''), fetchImpl: fetchImpl as unknown as typeof fetch })
    expect(entry).toEqual({ phase: 'ready' })
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('takes a server without a health answer for the inherited editor', async () => {
    const entry = await resolveEntry({ win: page(''), fetchImpl: (() => Promise.reject(new Error('down'))) as unknown as typeof fetch })
    expect(entry).toEqual({ phase: 'ready' })
  })
})
