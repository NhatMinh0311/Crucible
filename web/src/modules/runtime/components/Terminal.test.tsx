import { act, cleanup, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'

// xterm cần canvas, kích thước thật: thay bằng bản giả ghi lại hàm nhận phím.
const xterm = vi.hoisted(() => ({ onData: undefined as undefined | ((d: string) => void), written: [] as Uint8Array[] }))
vi.mock('@xterm/xterm', () => ({
  Terminal: class {
    cols = 80
    rows = 24
    loadAddon() {}
    open() {}
    write(d: Uint8Array) { xterm.written.push(d) }
    onData(fn: (d: string) => void) { xterm.onData = fn; return { dispose() {} } }
    dispose() {}
  },
}))
vi.mock('@xterm/addon-fit', () => ({ FitAddon: class { fit() {} } }))
vi.mock('@xterm/xterm/css/xterm.css', () => ({}))
const api = vi.hoisted(() => ({
  createTerminalTicket: vi.fn(async () => ({ ticket: 't', mode: 'INTERACTIVE', url: 'ws://h/v1/terminal?ticket=t', expiresAt: '' })),
  createViewTicket: vi.fn(async () => ({ ticket: 'v', mode: 'VIEW', url: 'ws://h/v1/terminal?ticket=v', expiresAt: '' })),
}))
vi.mock('../api/runtimeApi', () => api)

class FakeSocket {
  static OPEN = 1
  static all: FakeSocket[] = []
  readyState = 0
  binaryType = ''
  sent: unknown[] = []
  onopen?: () => void
  onmessage?: (e: { data: unknown }) => void
  onclose?: (e: { code: number }) => void
  url: string
  protocol: string
  constructor(url: string, protocol: string) {
    this.url = url
    this.protocol = protocol
    FakeSocket.all.push(this)
  }
  send(d: unknown) { this.sent.push(d) }
  close() {}
  open() { this.readyState = 1; this.onopen?.() }
}

const { Terminal } = await import('./Terminal')
const i18n = initI18n('vi')

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  FakeSocket.all = []
  xterm.onData = undefined
  vi.stubGlobal('WebSocket', FakeSocket)
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} })
})
afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.clearAllMocks()
})

describe('Terminal (spec 015 FR-017, SC-002)', () => {
  it('chế độ VIEW xin vé xem cho người xem, không gửi phím', async () => {
    render(<Terminal sessionId="s1" mode="VIEW" viewerUserId="u1" />)
    await waitFor(() => expect(FakeSocket.all).toHaveLength(1))
    const sock = FakeSocket.all[0]!
    expect(api.createViewTicket).toHaveBeenCalledWith('s1', 'u1')
    expect(sock.protocol).toBe('crucible.terminal.v1')
    act(() => sock.open())
    act(() => xterm.onData?.('ls\r'))
    expect(sock.sent).toEqual([])
  })

  it('chế độ INTERACTIVE gửi kích thước và phím dạng nhị phân', async () => {
    render(<Terminal sessionId="s1" mode="INTERACTIVE" />)
    await waitFor(() => expect(FakeSocket.all).toHaveLength(1))
    const sock = FakeSocket.all[0]!
    act(() => sock.open())
    act(() => xterm.onData?.('ls'))
    expect(JSON.parse(sock.sent[0] as string)).toEqual({ type: 'resize', cols: 80, rows: 24 })
    expect(new TextDecoder().decode(sock.sent[1] as Uint8Array)).toBe('ls')
  })

  it('mã 4009: báo phiên mở ở nơi khác, không tự kết nối lại; 4001 xin vé mới một lần', async () => {
    render(<Terminal sessionId="s1" mode="INTERACTIVE" />)
    await waitFor(() => expect(FakeSocket.all).toHaveLength(1))
    act(() => FakeSocket.all[0]!.onclose?.({ code: 4001 }))
    await waitFor(() => expect(FakeSocket.all).toHaveLength(2))
    expect(api.createTerminalTicket).toHaveBeenCalledTimes(2)
    act(() => FakeSocket.all[1]!.onclose?.({ code: 4009 }))
    expect(await screen.findByText(/Phiên đang được mở ở nơi khác/)).toBeTruthy()
    expect(FakeSocket.all).toHaveLength(2)
  })
})
