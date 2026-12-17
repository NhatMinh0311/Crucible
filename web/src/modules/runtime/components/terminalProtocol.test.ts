import { describe, expect, it } from 'vitest'
import { closeAction, parseServerFrame, resizeFrame } from './terminalProtocol'

describe('giao thức terminal (CR-DOC-03 mục 6, spec 015 FR-017)', () => {
  it('mã đóng quyết định việc kết nối lại', () => {
    expect(closeAction(1000, false)).toEqual({ kind: 'ended' })
    expect(closeAction(4004, false)).toEqual({ kind: 'ended' })
    expect(closeAction(4001, false)).toEqual({ kind: 'reconnect', delayMs: 0 })
    expect(closeAction(4001, true)).toEqual({ kind: 'failed' })
    expect(closeAction(4009, false)).toEqual({ kind: 'replaced' })
    expect(closeAction(4010, false, () => 0)).toEqual({ kind: 'reconnect', delayMs: 1000 })
    expect(closeAction(4010, false, () => 0.999)).toEqual({ kind: 'reconnect', delayMs: 2998 })
    expect(closeAction(1006, false)).toEqual({ kind: 'failed' })
    // 4010 nối lại có trần.
    expect(closeAction(4010, false, () => 0, 4)).toEqual({ kind: 'reconnect', delayMs: 1000 })
    expect(closeAction(4010, false, () => 0, 5)).toEqual({ kind: 'failed' })
  })

  it('đọc khung văn bản của máy chủ, bỏ qua khung lạ', () => {
    expect(parseServerFrame('{"type":"warning","code":"IDLE","terminateAt":"2026-12-17T10:00:00Z"}')).toEqual({
      type: 'warning', code: 'IDLE', terminateAt: '2026-12-17T10:00:00Z',
    })
    expect(parseServerFrame('{"type":"warning-cleared","code":"CPU_ABUSE"}')).toEqual({ type: 'warning-cleared', code: 'CPU_ABUSE' })
    expect(parseServerFrame('{"type":"khac"}')).toBeNull()
    expect(parseServerFrame('không phải JSON')).toBeNull()
  })

  it('khung resize', () => {
    expect(JSON.parse(resizeFrame(120, 32))).toEqual({ type: 'resize', cols: 120, rows: 32 })
  })
})
