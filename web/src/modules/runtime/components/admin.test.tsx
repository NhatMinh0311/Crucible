import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import type { AdminSession, LabStatus } from '../api/runtimeApi'

const api = vi.hoisted(() => ({ terminateSession: vi.fn(async () => ({})) }))
vi.mock('../api/runtimeApi', () => api)

const { LabSummary } = await import('./LabSummary')
const { TerminateDialog } = await import('./TerminateDialog')
const { applyFrame } = await import('./SessionStatusBar')
const { fromVnInput, toVnInput, vnWeekStart } = await import('./vnTime')
const i18n = initI18n('vi')

const wrap = (ui: ReactNode) => render(<QueryClientProvider client={new QueryClient()}>{ui}</QueryClientProvider>)

beforeEach(async () => {
  await i18n.changeLanguage('vi')
})
afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

const lab: LabStatus = {
  connected: false, lostSince: '2026-12-17T03:00:00Z', lastSeenAt: '2026-12-17T02:59:15Z', runtime: 'runsc',
  memoryTotalBytes: 16 * 2 ** 30, reservedMemoryBytes: 2 * 2 ** 30, availableMemoryBytes: 0, pendingSessions: 3, runningSessions: 0,
  profiles: [{ profile: 'small', slotMemoryBytes: 320 * 2 ** 20, totalSlots: 0, usedSlots: 0, reservedSlots: 0, freeSlots: 0 }],
}

describe('SCR-40 (spec 015 SC-002)', () => {
  it('FR-011 thẻ máy phiên báo mất kết nối kèm thời điểm (giờ Việt Nam)', () => {
    wrap(<LabSummary lab={lab} />)
    const card = screen.getByTestId('lab-connection')
    expect(card.textContent).toContain('Mất kết nối')
    expect(card.textContent).toContain('10:00')
    expect(card.className).toContain('border-danger')
  })

  it('FR-011 chưa kết nối mà chưa coi là mất thì báo đang kiểm tra', () => {
    wrap(<LabSummary lab={{ ...lab, lostSince: undefined }} />)
    expect(screen.getByTestId('lab-connection').textContent).toContain('Đang kiểm tra kết nối')
  })

  it('FR-012 hộp xác nhận nêu người dùng, image và kết thúc với lý do ADMIN', async () => {
    const s = { id: 'sess-1', ownerUserId: 'me-uuid', image: 'img/lab:1', expiresAt: new Date(Date.now() + 90_000).toISOString() } as AdminSession
    const onClose = vi.fn()
    const onTerminated = vi.fn()
    wrap(<TerminateDialog session={s} me="me-uuid" onClose={onClose} onTerminated={onTerminated} />)
    expect(screen.getByRole('dialog').textContent).toContain('Bạn')
    expect(screen.getByRole('dialog').textContent).toContain('img/lab:1')
    fireEvent.click(screen.getByRole('button', { name: 'Kết thúc phiên' }))
    await waitFor(() => expect(onClose).toHaveBeenCalled())
    expect(api.terminateSession).toHaveBeenCalledWith('sess-1')
    expect(onTerminated).toHaveBeenCalled()
  })

  it('thông báo kết thúc phiên thành công', async () => {
    const { EndedNotice } = await import('./EndedNotice')
    wrap(<EndedNotice id="78b6cde5-f3ed-4f7b-ab18-858b6bc2858b" onDismiss={() => {}} />)
    expect(screen.getByRole('status').textContent).toContain('Đã kết thúc phiên 78b6cde5')
  })

  it('FR-016 cảnh báo bật theo khung warning, gỡ theo warning-cleared', () => {
    let w = applyFrame({}, { type: 'warning', code: 'IDLE', terminateAt: 't1' })
    w = applyFrame(w, { type: 'warning', code: 'CPU_ABUSE', terminateAt: 't2' })
    w = applyFrame(w, { type: 'warning-cleared', code: 'IDLE' })
    expect(w).toEqual({ CPU_ABUSE: 't2' })
  })

  it('FR-019 ô ngày giờ hiểu theo giờ Việt Nam; tuần bắt đầu thứ Hai', () => {
    expect(fromVnInput('2026-12-17T10:30').toISOString()).toBe('2026-12-17T03:30:00.000Z')
    expect(toVnInput(new Date('2026-12-17T03:30:00Z'))).toBe('2026-12-17T10:30')
    // Thứ Hai 14/12/2026 00:00 giờ Việt Nam = 13/12 17:00 UTC.
    expect(vnWeekStart(new Date('2026-12-17T03:30:00Z')).toISOString()).toBe('2026-12-13T17:00:00.000Z')
    expect(vnWeekStart(new Date('2026-12-13T17:30:00Z')).toISOString()).toBe('2026-12-13T17:00:00.000Z')
  })
})
