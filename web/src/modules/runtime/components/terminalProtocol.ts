// Giao thức terminal phía trình duyệt (CR-DOC-03 mục 6).

export const SUBPROTOCOL = 'crucible.terminal.v1'

export type TerminalMode = 'INTERACTIVE' | 'VIEW'

/** Khung văn bản từ máy chủ. */
export type ServerFrame =
  | { type: 'status'; phase: string; expiresAt?: string }
  | { type: 'expiring'; expiresAt: string }
  | { type: 'warning'; code: 'IDLE' | 'CPU_ABUSE'; terminateAt: string }
  | { type: 'warning-cleared'; code: 'IDLE' | 'CPU_ABUSE' }
  | { type: 'closing'; reason: string }

export function parseServerFrame(text: string): ServerFrame | null {
  try {
    const v = JSON.parse(text) as { type?: unknown }
    switch (v.type) {
      case 'status':
      case 'expiring':
      case 'warning':
      case 'warning-cleared':
      case 'closing':
        return v as ServerFrame
      default:
        return null
    }
  } catch {
    return null
  }
}

/**
 * Việc giao diện làm khi kết nối đóng, theo mã đóng.
 * - `reconnect`: lấy vé mới, kết nối lại sau `delayMs`;
 * - `ended`: phiên kết thúc, hiển thị trạng thái phiên;
 * - `replaced`: phiên đang mở ở nơi khác, không tự kết nối lại;
 * - `failed`: mất kết nối, người dùng tự bấm kết nối lại.
 */
export type CloseAction = { kind: 'reconnect'; delayMs: number } | { kind: 'ended' } | { kind: 'replaced' } | { kind: 'failed' }

/** Số lần nối lại liên tiếp tối đa khi máy chủ dừng để cập nhật (4010) trước khi để người dùng tự bấm. */
export const MAX_RESTART_RETRIES = 5

export function closeAction(code: number, ticketRetried: boolean, random: () => number = Math.random, restarts = 0): CloseAction {
  switch (code) {
    case 1000:
    case 4004:
      return { kind: 'ended' }
    case 4001:
      // Vé không hợp lệ hoặc đã dùng: lấy vé mới, kết nối lại một lần.
      return ticketRetried ? { kind: 'failed' } : { kind: 'reconnect', delayMs: 0 }
    case 4009:
      return { kind: 'replaced' }
    case 4010:
      // Máy chủ dừng để cập nhật: kết nối lại sau 1–3 giây ngẫu nhiên, tối đa MAX_RESTART_RETRIES lần liên tiếp.
      return restarts >= MAX_RESTART_RETRIES ? { kind: 'failed' } : { kind: 'reconnect', delayMs: 1000 + Math.floor(random() * 2000) }
    default:
      return { kind: 'failed' }
  }
}

/** Khung resize gửi khi đổi kích thước terminal. */
export const resizeFrame = (cols: number, rows: number) => JSON.stringify({ type: 'resize', cols, rows })
