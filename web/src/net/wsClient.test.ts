import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { textureUrl } from '../assets/assetRegistry'
import { LEGACY_PROFILE, setProfile, type EditorProfile } from './health'
import { PUBLIC_MAX_MESSAGE_BYTES, wsClient, type ConnectionStatus } from './wsClient'

class FakeSocket {
  static readonly CONNECTING = 0
  static readonly OPEN = 1
  static instances: FakeSocket[] = []
  readyState = FakeSocket.CONNECTING
  sent: string[] = []
  onopen: (() => void) | null = null
  onmessage: ((msg: { data: string }) => void) | null = null
  onclose: ((event: { code: number; reason: string }) => void) | null = null
  onerror: (() => void) | null = null

  constructor(readonly url: string) {
    FakeSocket.instances.push(this)
  }

  send(frame: string) {
    this.sent.push(frame)
  }

  close() {
    this.readyState = 3
  }

  open() {
    this.readyState = FakeSocket.OPEN
    this.onopen?.()
  }

  drop(code: number, reason = '') {
    this.readyState = 3
    this.onclose?.({ code, reason })
  }
}

const PUBLIC: EditorProfile = { kind: 'public', capabilities: new Set(['auth.session']) }
const lastSocket = () => FakeSocket.instances[FakeSocket.instances.length - 1]

let storage: Map<string, string>
let replaceState: ReturnType<typeof vi.fn>
let statuses: ConnectionStatus[]
let stopListening: () => void

beforeEach(() => {
  FakeSocket.instances = []
  storage = new Map([['gui-editor-token', 'stored-token']])
  replaceState = vi.fn()
  vi.stubGlobal('WebSocket', FakeSocket)
  vi.stubGlobal('localStorage', {
    getItem: vi.fn((key: string) => storage.get(key) ?? null),
    setItem: (key: string, value: string) => storage.set(key, value),
  })
  vi.stubGlobal('window', {
    location: { protocol: 'https:', host: 'editor.test', search: '?token=url-token', pathname: '/', hash: '', origin: 'https://editor.test' },
    history: { replaceState },
  })
  vi.useFakeTimers()
  statuses = []
  stopListening = wsClient.onStatusChange((status) => statuses.push(status))
})

afterEach(() => {
  stopListening()
  wsClient.disconnect()
  setProfile(LEGACY_PROFILE)
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('session mode (public profile)', () => {
  it('never puts a token in the WebSocket URL, nor reads the stored one or the address bar', () => {
    setProfile(PUBLIC)
    wsClient.connect()

    expect(lastSocket().url).toBe('wss://editor.test/ws')
    expect(localStorage.getItem).not.toHaveBeenCalled()
    expect(replaceState).not.toHaveBeenCalled()
  })

  it('never adds a token to a texture URL', () => {
    setProfile(PUBLIC)
    expect(textureUrl('/textures?id=default%3Agui%2Fwing')).toBe('/textures?id=default%3Agui%2Fwing')
    expect(textureUrl('/assets/custom/logo')).toBe('/assets/custom/logo')
    expect(localStorage.getItem).not.toHaveBeenCalled()
  })

  it('goes to the sign-in state on a 1008 close and does not reconnect', async () => {
    const fetchSpy = vi.fn()
    vi.stubGlobal('fetch', fetchSpy)
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()

    lastSocket().drop(1008)
    await vi.advanceTimersByTimeAsync(60_000)

    expect(statuses.at(-1)).toBe('unauthorized')
    expect(FakeSocket.instances).toHaveLength(1)
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('says the session was closed by the server on a 1008, until a socket opens again', () => {
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    expect(wsClient.sessionClosed).toBe(false)

    lastSocket().drop(1008)

    expect(statuses.at(-1)).toBe('unauthorized')
    expect(wsClient.sessionClosed).toBe(true)
    wsClient.connect()
    lastSocket().open()
    expect(wsClient.sessionClosed).toBe(false)
  })

  it('does not call a sign-out of this page a closed session', () => {
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    wsClient.sessionExpired()
    expect(statuses.at(-1)).toBe('unauthorized')
    expect(wsClient.sessionClosed).toBe(false)
  })

  it('keeps the session on a 1013 close and reconnects only after a pause of at least 5 s', async () => {
    vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ capabilities: ['auth.session'], authenticated: true })))
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()

    lastSocket().drop(1013)
    expect(statuses.at(-1)).toBe('disconnected')
    await vi.advanceTimersByTimeAsync(4_900)
    expect(FakeSocket.instances).toHaveLength(1)
    expect(statuses.at(-1)).toBe('disconnected')

    await vi.advanceTimersByTimeAsync(200)
    expect(FakeSocket.instances).toHaveLength(2)
  })

  it('keeps the session on a 1013 ownerOffline close, says so, fails the requests with the code and retries later', async () => {
    vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ capabilities: ['auth.session'], authenticated: true })))
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    const pending = wsClient.request('fetchMenuList')

    lastSocket().drop(1013, 'ownerOffline')

    await expect(pending).rejects.toMatchObject({ code: 'ownerOffline' })
    expect(statuses.at(-1)).toBe('disconnected')
    expect(wsClient.ownerOffline).toBe(true)
    await vi.advanceTimersByTimeAsync(5_100)
    expect(FakeSocket.instances).toHaveLength(2)
    lastSocket().open()
    expect(wsClient.ownerOffline).toBe(false)
  })

  it('does not flag ownerOffline for a plain 1013', () => {
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    lastSocket().drop(1013)
    expect(wsClient.ownerOffline).toBe(false)
  })

  it('shows the sign-in state when the host restarted and lost the session', async () => {
    vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ capabilities: ['auth.session'], authenticated: false })))
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()

    lastSocket().drop(1006)
    await vi.advanceTimersByTimeAsync(1_000)

    expect(statuses.at(-1)).toBe('unauthorized')
    expect(FakeSocket.instances).toHaveLength(1)
  })

  it('flags the sign-in state that follows a publish started from this page, until a socket opens again', async () => {
    vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ capabilities: ['auth.session'], authenticated: false })))
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    wsClient.expectReload()

    lastSocket().drop(1001)
    await vi.advanceTimersByTimeAsync(1_000)

    expect(statuses.at(-1)).toBe('unauthorized')
    expect(wsClient.restartedAfterPublish).toBe(true)
    wsClient.connect()
    lastSocket().open()
    expect(wsClient.restartedAfterPublish).toBe(false)
  })

  it('does not flag a sign-in state that no publish of this page caused', async () => {
    vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ capabilities: ['auth.session'], authenticated: false })))
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()

    lastSocket().drop(1006)
    await vi.advanceTimersByTimeAsync(1_000)

    expect(statuses.at(-1)).toBe('unauthorized')
    expect(wsClient.restartedAfterPublish).toBe(false)
  })

  it('keeps retrying while the host is still restarting, then reconnects once it answers', async () => {
    let up = false
    vi.stubGlobal('fetch', async () => {
      if (!up) throw new Error('connection refused')
      return new Response(JSON.stringify({ capabilities: ['auth.session'], authenticated: true }))
    })
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    wsClient.expectReload()
    expect(wsClient.reloading).toBe(true)

    lastSocket().drop(1001)
    await vi.advanceTimersByTimeAsync(5_000)
    expect(FakeSocket.instances).toHaveLength(1)
    expect(wsClient.reloading).toBe(true)

    up = true
    await vi.advanceTimersByTimeAsync(15_000)
    expect(FakeSocket.instances).toHaveLength(2)
    lastSocket().open()
    expect(wsClient.reloading).toBe(false)
    expect(statuses.at(-1)).toBe('connected')
  })

  it('refuses to send a message over 1 MiB, before the host cuts the socket', async () => {
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()

    await expect(wsClient.request('updateMenu', { blob: 'x'.repeat(PUBLIC_MAX_MESSAGE_BYTES) })).rejects.toThrow(/too large/)
    expect(lastSocket().sent).toHaveLength(0)
  })

  it('explains a 1009 close to the requests it interrupts', async () => {
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    const pending = wsClient.request('fetchMenuList')

    lastSocket().drop(1009)

    await expect(pending).rejects.toThrow(/too large/)
  })

  it('carries a server error code on the rejection', async () => {
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()
    const pending = wsClient.request('patchMenu', {})
    const { id } = JSON.parse(lastSocket().sent[0]) as { id: string }

    lastSocket().onmessage?.({ data: JSON.stringify({ id, ok: false, error: 'busy' }) })

    await expect(pending).rejects.toMatchObject({ code: 'busy' })
  })

  it('leaves session mode to the sign-in state when a request is answered 401', () => {
    setProfile(PUBLIC)
    wsClient.connect()
    lastSocket().open()

    wsClient.sessionExpired()
    vi.advanceTimersByTime(60_000)

    expect(statuses.at(-1)).toBe('unauthorized')
    expect(FakeSocket.instances).toHaveLength(1)
  })
})

describe('inherited profile (unchanged)', () => {
  it('still puts the token of the address bar in the WebSocket URL and stores it', () => {
    wsClient.connect()

    expect(lastSocket().url).toBe('wss://editor.test/ws?token=url-token')
    expect(storage.get('gui-editor-token')).toBe('url-token')
  })

  it('still adds the stored token to same-origin texture URLs', () => {
    expect(textureUrl('/textures?id=a')).toBe('/textures?id=a&token=stored-token')
  })

  it('reconnects by itself after a drop, without asking /api/health', async () => {
    const fetchSpy = vi.fn()
    vi.stubGlobal('fetch', fetchSpy)
    wsClient.connect()
    lastSocket().open()

    lastSocket().drop(1006)
    await vi.advanceTimersByTimeAsync(1_000)

    expect(FakeSocket.instances).toHaveLength(2)
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('still sends a message of any size', async () => {
    wsClient.connect()
    lastSocket().open()
    void wsClient.request('updateMenu', { blob: 'x'.repeat(PUBLIC_MAX_MESSAGE_BYTES) }).catch(() => undefined)
    expect(lastSocket().sent).toHaveLength(1)
  })
})
