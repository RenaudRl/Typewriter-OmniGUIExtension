import {
  EventEnvelopeSchema,
  ResponseEnvelopeSchema,
  runtimeConfig,
  type RequestType,
} from '../protocol/messages'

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
    if (this.token) url.searchParams.set('token', this.token)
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
      this.setStatus('connected')
    }

    socket.onmessage = (msg) => {
      this.handleFrame(String(msg.data))
    }

    socket.onclose = (event) => {
      this.socket = null
      this.failAllPending(new Error('Connection closed'))
      // 1008 = policy violation → invalid token, don't hammer the server.
      if (event.code === 1008) {
        this.setStatus('unauthorized')
        return
      }
      this.setStatus('disconnected')
      if (!this.manuallyClosed) this.scheduleReconnect()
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

  private scheduleReconnect(): void {
    const delay = Math.min(
      RECONNECT_BASE_DELAY_MS * 2 ** this.reconnectAttempt,
      RECONNECT_MAX_DELAY_MS,
    )
    this.reconnectAttempt += 1
    this.reconnectTimer = setTimeout(() => this.connect(), delay)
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
          pending.reject(new Error(response.data.error ?? 'Unknown server error'))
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
        reject(new Error('Not connected to the editor server'))
        return
      }
      const id = crypto.randomUUID()
      const timer = setTimeout(() => {
        this.pending.delete(id)
        reject(new Error(`Request '${type}' timed out after ${REQUEST_TIMEOUT_MS}ms`))
      }, REQUEST_TIMEOUT_MS)

      this.pending.set(id, { resolve, reject, timer })
      this.socket.send(JSON.stringify({ id, type, payload }))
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
