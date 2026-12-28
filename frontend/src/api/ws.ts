export function buildWsUrl(path: string): string {
  const customBase = import.meta.env.VITE_WS_BASE
  if (customBase) {
    return `${customBase.replace(/\/$/, '')}${path}`
  }
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  return `${proto}//${window.location.host}${path}`
}

export interface ManagedSocketOptions {
  path: string
  onMessage: (data: Record<string, unknown>) => void
  onStateChange?: (state: 'connecting' | 'open' | 'closed') => void
  autoReconnect?: boolean
  reconnectDelayMs?: number
}

export class ManagedWebSocket {
  private ws: WebSocket | null = null
  private stopped = false
  private timer: number | null = null
  private readonly opts: ManagedSocketOptions

  constructor(opts: ManagedSocketOptions) {
    this.opts = opts
  }

  connect(): void {
    this.stopped = false
    this.clearTimer()
    this.opts.onStateChange?.('connecting')

    const socket = new WebSocket(buildWsUrl(this.opts.path))
    this.ws = socket

    socket.onopen = () => {
      this.opts.onStateChange?.('open')
    }

    socket.onmessage = (evt) => {
      try {
        const parsed = JSON.parse(String(evt.data)) as Record<string, unknown>
        this.opts.onMessage(parsed)
      } catch {
        // Ignore malformed text frames
      }
    }

    socket.onerror = () => {
      // onclose handles reconnect / state change
    }

    socket.onclose = () => {
      this.opts.onStateChange?.('closed')
      if (!this.stopped && this.opts.autoReconnect !== false) {
        this.timer = window.setTimeout(
          () => this.connect(),
          this.opts.reconnectDelayMs ?? 3000
        )
      }
    }
  }

  send(payload: Record<string, unknown>): boolean {
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(payload))
      return true
    }
    return false
  }

  close(): void {
    this.stopped = true
    this.clearTimer()
    if (this.ws) {
      this.ws.onclose = null
      this.ws.close()
      this.ws = null
    }
    this.opts.onStateChange?.('closed')
  }

  private clearTimer(): void {
    if (this.timer !== null) {
      window.clearTimeout(this.timer)
      this.timer = null
    }
  }
}
