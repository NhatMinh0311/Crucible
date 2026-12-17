import { FitAddon } from '@xterm/addon-fit'
import { Terminal as XTerm } from '@xterm/xterm'
import '@xterm/xterm/css/xterm.css'
import { RefreshCw } from 'lucide-react'
import { useCallback, useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@/shell/ui/button'
import { createTerminalTicket, createViewTicket } from '../api/runtimeApi'
import { closeAction, parseServerFrame, resizeFrame, SUBPROTOCOL, type ServerFrame, type TerminalMode } from './terminalProtocol'

export type ConnectionState = 'connecting' | 'open' | 'ended' | 'replaced' | 'failed'

type Props = {
  sessionId: string
  mode: TerminalMode
  /** Người xem; bắt buộc với chế độ VIEW (createViewTicket). */
  viewerUserId?: string
  /** Khung trạng thái từ máy chủ (pha, sắp hết giờ, cảnh báo). */
  onFrame?: (frame: ServerFrame) => void
  className?: string
}

/**
 * Thành phần `<Terminal sessionId mode>` (CR-MOD-M1 mục 9): xin vé, kết nối WebSocket, tự kết nối lại theo mã đóng
 * (CR-DOC-03 mục 6). Chế độ VIEW chỉ hiển thị, không gửi phím. M2, M3 nhúng được thành phần này.
 */
export function Terminal({ sessionId, mode, viewerUserId, onFrame, className }: Props) {
  const { t } = useTranslation('runtime')
  const host = useRef<HTMLDivElement>(null)
  const term = useRef<XTerm | null>(null)
  const fit = useRef<FitAddon | null>(null)
  const ws = useRef<WebSocket | null>(null)
  const onFrameRef = useRef(onFrame)
  const [state, setState] = useState<ConnectionState>('connecting')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    onFrameRef.current = onFrame
  }, [onFrame])

  // Tạo xterm một lần cho mỗi phiên, chế độ.
  useEffect(() => {
    if (!host.current) return
    const x = new XTerm({
      convertEol: false,
      cursorBlink: mode === 'INTERACTIVE',
      disableStdin: mode === 'VIEW',
      fontFamily: '"IBM Plex Mono", monospace',
      fontSize: 13,
      theme: { background: '#06101a', foreground: '#d7e4f1' },
    })
    const f = new FitAddon()
    x.loadAddon(f)
    x.open(host.current)
    term.current = x
    fit.current = f
    const input = x.onData((data) => {
      // Chế độ VIEW không gửi phím (CR-DOC-03 mục 6: kết nối xem chỉ nhận dữ liệu).
      if (mode !== 'INTERACTIVE') return
      const sock = ws.current
      if (sock?.readyState === WebSocket.OPEN) sock.send(new TextEncoder().encode(data))
    })
    const observer = new ResizeObserver(() => {
      try {
        f.fit()
      } catch {
        return
      }
      // Kết nối xem chỉ nhận dữ liệu (CR-DOC-03 mục 6): không gửi resize.
      const sock = ws.current
      if (mode === 'INTERACTIVE' && sock?.readyState === WebSocket.OPEN) sock.send(resizeFrame(x.cols, x.rows))
    })
    observer.observe(host.current)
    return () => {
      observer.disconnect()
      input.dispose()
      x.dispose()
      term.current = null
      fit.current = null
    }
  }, [sessionId, mode])

  // Kết nối; chạy lại khi người dùng bấm kết nối lại (attempt).
  useEffect(() => {
    let cancelled = false
    let timer: ReturnType<typeof setTimeout> | undefined
    let ticketRetried = false
    let restarts = 0

    const connect = async () => {
      setState('connecting')
      let url: string
      try {
        const ticket = mode === 'INTERACTIVE' ? await createTerminalTicket(sessionId) : await createViewTicket(sessionId, viewerUserId ?? '')
        url = ticket.url
      } catch {
        if (!cancelled) setState('failed')
        return
      }
      if (cancelled) return
      const sock = new WebSocket(url, SUBPROTOCOL)
      sock.binaryType = 'arraybuffer'
      ws.current = sock
      sock.onopen = () => {
        restarts = 0
        setState('open')
        const x = term.current
        if (x && mode === 'INTERACTIVE') sock.send(resizeFrame(x.cols, x.rows))
      }
      sock.onmessage = (ev: MessageEvent) => {
        if (typeof ev.data === 'string') {
          const frame = parseServerFrame(ev.data)
          if (frame) onFrameRef.current?.(frame)
          return
        }
        term.current?.write(new Uint8Array(ev.data as ArrayBuffer))
      }
      sock.onclose = (ev: CloseEvent) => {
        if (cancelled || ws.current !== sock) return
        ws.current = null
        const action = closeAction(ev.code, ticketRetried, Math.random, restarts)
        if (action.kind === 'reconnect') {
          if (ev.code === 4001) ticketRetried = true
          if (ev.code === 4010) restarts++
          timer = setTimeout(() => void connect(), action.delayMs)
          return
        }
        setState(action.kind)
      }
    }
    void connect()
    return () => {
      cancelled = true
      if (timer) clearTimeout(timer)
      const sock = ws.current
      ws.current = null
      sock?.close(1000)
    }
  }, [sessionId, mode, viewerUserId, attempt])

  const reconnect = useCallback(() => setAttempt((n) => n + 1), [])

  return (
    <div className={className}>
      <div className="flex items-center justify-between border border-b-0 border-rule bg-surface px-3 py-1.5">
        <span className="label-mono text-muted-foreground">
          {mode === 'VIEW' ? t('terminal.viewOnly') : t('terminal.interactive')} · {t(`terminal.state.${state}`)}
        </span>
        {(state === 'failed' || state === 'replaced') && (
          <Button size="sm" variant="outline" onClick={reconnect}>
            <RefreshCw className="size-3.5" aria-hidden />
            {t('terminal.reconnect')}
          </Button>
        )}
      </div>
      <div ref={host} data-testid="terminal" className="h-[420px] border border-rule bg-terminal p-2" />
    </div>
  )
}
