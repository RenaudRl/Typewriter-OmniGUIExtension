import {
  EventEnvelopeSchema,
  ResponseEnvelopeSchema,
  runtimeConfig,
  type RequestType,
} from '../protocol/messages'
import { fetchHealth, getProfile, usesSessionAuth } from './health'
import { ClientError, ServerError, ui } from './text'

export type ConnectionStatus = 'connecting' | 'connected' | 'disconnected' | 'unauthorized'

type EventHandler = (data: unknown) => void
type StatusHandler = (status: ConnectionStatus) => void

interface PendingRequest {
  resolve: (data: unknown) => void
  reject: (error: Error) => void
  timer: ReturnType<typeof setTimeout>
}

const REQUEST_TIMEOUT_MS = 15_000
const RECONNECT_BASE_DELAY_MS = 1_000
const RECONNECT_MAX_DELAY_MS = 15_000

/** Pause before reconnecting after a 1013 close (the host asked to try again later). */
const TRY_AGAIN_DELAY_MS = 5_000

/** The public host closes a socket (1009) whose message exceeds this many bytes. */
export const PUBLIC_MAX_MESSAGE_BYTES = 1024 * 1024

const encoder = new TextEncoder()

/**
 * WebSocket client for the unified editor server.
 *
 * - Correlates requests/responses through UUID envelopes.
 * - Reconnects automatically with exponential backoff.
 * - Dispatches server push events ({"event":...,"data":...}) to subscribers.
 */
class WsClient {
  private socket: WebSocket | null = null
  private pending = new Map<string, PendingRequest>()
  private eventHandlers = new Map<string, Set<EventHandler>>()
  private statusHandlers = new Set<StatusHandler>()
  private reconnectAttempt = 0
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null
  private manuallyClosed = false
  private awaitingReload = false
  private ownerOfflineFlag = false
  private restartedAfterPublishFlag = false
  private sessionClosedFlag = false

  /**
   * True when the server closed this page's session (1008): signed out in another tab, or ended by the host. The
   * sign-in screen says so, instead of a bare form under a page that seemed connected. Cleared when a socket opens.
   */
  get sessionClosed(): boolean {
    return this.sessionClosedFlag
  }

  /**
   * True when the sign-in state follows a publish started from this page: the host restarted its editor and lost the
   * sessions, so the sign-in screen can say why. Cleared when a socket opens again.
   */
  get restartedAfterPublish(): boolean {
    return this.restartedAfterPublishFlag
  }

  /** True while the last close was a 1013 `ownerOffline`: the status bar explains it, reconnection goes on. */
  get ownerOffline(): boolean {
    return this.ownerOfflineFlag
  }

  /** True from the moment the server announced a reload (`publish` answered `reloading`) until it is reachable again. */
  get reloading(): boolean {
    return this.awaitingReload
  }

  /** The server restarts its editor after a publish: the next closed socket is expected, not a failure. */
  expectReload(): void {
    this.awaitingReload = true
  }

  private _status: ConnectionStatus = 'disconnected'
  get status(): ConnectionStatus {
    return this._status
  }

  /** Auth token, taken from ?token= or localStorage; sent on the WS handshake. */
  private get token(): string {
    const params = new URLSearchParams(window.location.search)
    const fromUrl = params.get('token')
    if (fromUrl) {
      localStorage.setItem('gui-editor-token', fromUrl)
      // Drop it from the address bar once stored: the sign-in link is meant to
      // be used once, and a token sitting in the URL ends up in history, in
      // screenshots, and in anything the operator pastes.
      params.delete('token')
      const query = params.toString()
      window.history.replaceState(
        null,
        '',
        `${window.location.pathname}${query ? `?${query}` : ''}${window.location.hash}`,
      )
      return fromUrl
    }
    return localStorage.getItem('gui-editor-token') ?? ''
  }

  setToken(token: string): void {
    localStorage.setItem('gui-editor-token', token)
  }

  private buildUrl(): string {
    const cfg = runtimeConfig()
    const wsPath = cfg.wsPath ?? '/ws'
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const url = new URL(`${protocol}//${window.location.host}${wsPath}`)
    // A session (public profile) rides on the cookie alone: the token getter, which also reads the address bar and
    // localStorage, is not even touched.
    if (getProfile().kind === 'legacy' && this.token) url.searchParams.set('token', this.token)
    return url.toString()
  }

  connect(): void {
    if (this.socket && this.socket.readyState <= WebSocket.OPEN) return
    this.manuallyClosed = false
    this.setStatus('connecting')

    const socket = new WebSocket(this.buildUrl())
    this.socket = socket

    socket.onopen = () => {
      this.reconnectAttempt = 0
      this.awaitingReload = false
      this.restartedAfterPublishFlag = false
      this.sessionClosedFlag = false
      this.ownerOfflineFlag = false
      this.setStatus('connected')
    }

    socket.onmessage = (msg) => {
      this.handleFrame(String(msg.data))
    }

    socket.onclose = (event) => {
      this.socket = null
      // Public host, 1013 `ownerOffline`: the session is kept, only the player who opened the editor is away.
      this.ownerOfflineFlag = event.code === 1013 && event.reason === 'ownerOffline' && getProfile().kind === 'public'
      this.failAllPending(
        this.ownerOfflineFlag
          ? new ServerError('ownerOffline')
          : new ClientError(
              event.code === 1009
                ? ui('Message trop volumineux pour le serveur.', 'The server refused a message that was too large (over 1 MiB).')
                : 'Connection closed',
            ),
      )
      // 1008 = policy violation → invalid token or closed session, don't hammer the server.
      if (event.code === 1008) {
        this.sessionClosedFlag = !this.awaitingReload
        this.signOutAfterReload()
        return
      }
      this.setStatus('disconnected')
      // 1013 = try again later: the host could not check the permission in time (session kept) or is full. Come back
      // after a pause, not at once.
      if (!this.manuallyClosed) this.scheduleReconnect(event.code === 1013 && getProfile().kind === 'public' ? TRY_AGAIN_DELAY_MS : 0)
    }

    socket.onerror = () => {
      // onclose follows and drives the reconnect logic.
    }
  }

  disconnect(): void {
    this.manuallyClosed = true
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer)
    this.socket?.close()
    this.socket = null
    this.setStatus('disconnected')
  }

  /**
   * A session was ended by the server (a request answered 401): the sign-in screen, no reconnection until
   * `connect()` is called again after signing in.
   */
  sessionExpired(): void {
    const socket = this.socket
    this.socket = null
    if (socket) {
      socket.onclose = null
      socket.close()
    }
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer)
    this.failAllPending(new ClientError('Connection closed'))
    this.setStatus('unauthorized')
  }

  private scheduleReconnect(minDelayMs = 0): void {
    const delay = Math.max(
      minDelayMs,
      Math.min(RECONNECT_BASE_DELAY_MS * 2 ** this.reconnectAttempt, RECONNECT_MAX_DELAY_MS),
    )
    this.reconnectAttempt += 1
    this.reconnectTimer = setTimeout(() => void this.reconnect(), delay)
  }

  /**
   * With a session, a refused upgrade (no valid cookie, which is what a restarted host answers, its sessions being
   * lost) shows as a plain closed socket, indistinguishable from a host that is still starting. `/api/health` tells
   * them apart: unreachable means keep trying, reachable but not authenticated means the sign-in screen.
   */
  private async reconnect(): Promise<void> {
    if (usesSessionAuth()) {
      const health = await fetchHealth()
      if (this.manuallyClosed) return
      if (!health) {
        this.scheduleReconnect()
        return
      }
      if (!health.authenticated) {
        this.signOutAfterReload()
        return
      }
    }
    this.connect()
  }

  /** The sign-in state; when a publish reload was pending, it is what lost the session, and the screen says so. */
  private signOutAfterReload(): void {
    this.restartedAfterPublishFlag = this.awaitingReload
    this.awaitingReload = false
    this.setStatus('unauthorized')
  }

  private handleFrame(raw: string): void {
    let parsed: unknown
    try {
      parsed = JSON.parse(raw)
    } catch {
      console.warn('[ws] Non-JSON frame ignored:', raw.slice(0, 200))
      return
    }

    const response = ResponseEnvelopeSchema.safeParse(parsed)
    if (response.success && response.data.id) {
      const pending = this.pending.get(response.data.id)
      if (pending) {
        this.pending.delete(response.data.id)
        clearTimeout(pending.timer)
        if (response.data.ok) {
          pending.resolve(response.data.data)
        } else {
          pending.reject(new ServerError(response.data.error ?? 'Unknown server error'))
        }
      }
      return
    }

    const event = EventEnvelopeSchema.safeParse(parsed)
    if (event.success) {
      const handlers = this.eventHandlers.get(event.data.event)
      handlers?.forEach((handler) => handler(event.data.data))
    }
  }

  /**
   * Sends a request and resolves with the `data` part of the response envelope.
   * Rejects on timeout, disconnection, or server-side error.
   */
  request(type: RequestType, payload: Record<string, unknown> = {}): Promise<unknown> {
    return new Promise((resolve, reject) => {
      if (!this.socket || this.socket.readyState !== WebSocket.OPEN) {
        reject(new ClientError('Not connected to the editor server'))
        return
      }
      const id = crypto.randomUUID()
      const frame = JSON.stringify({ id, type, payload })
      // The public host cuts the socket (1009) at 1 MiB, which would also fail every other request in flight:
      // refuse here, before sending, with a text that says why.
      if (getProfile().kind === 'public' && encoder.encode(frame).length > PUBLIC_MAX_MESSAGE_BYTES) {
        reject(new ClientError('This change is too large to send to the server (over 1 MiB).'))
        return
      }
      const timer = setTimeout(() => {
        this.pending.delete(id)
        reject(new ClientError(`Request '${type}' timed out after ${REQUEST_TIMEOUT_MS}ms`))
      }, REQUEST_TIMEOUT_MS)

      this.pending.set(id, { resolve, reject, timer })
      this.socket.send(frame)
    })
  }

  on(event: string, handler: EventHandler): () => void {
    if (!this.eventHandlers.has(event)) this.eventHandlers.set(event, new Set())
    this.eventHandlers.get(event)!.add(handler)
    return () => this.eventHandlers.get(event)?.delete(handler)
  }

  onStatusChange(handler: StatusHandler): () => void {
    this.statusHandlers.add(handler)
    handler(this._status)
    return () => this.statusHandlers.delete(handler)
  }

  private setStatus(status: ConnectionStatus): void {
    this._status = status
    this.statusHandlers.forEach((handler) => handler(status))
  }

  private failAllPending(error: Error): void {
    for (const [, pending] of this.pending) {
      clearTimeout(pending.timer)
      pending.reject(error)
    }
    this.pending.clear()
  }
}

export const wsClient = new WsClient()
