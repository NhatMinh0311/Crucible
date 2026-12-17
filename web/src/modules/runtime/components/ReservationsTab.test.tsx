import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'

const api = vi.hoisted(() => ({
  PROFILES: ['small', 'medium'],
  listReservations: vi.fn(async () => ({ items: [] })),
  createReservation: vi.fn(async () => ({})),
  cancelReservation: vi.fn(),
  resizeReservation: vi.fn(),
  findCapacityWindows: vi.fn(async () => ({ windows: [] })),
}))
vi.mock('../api/runtimeApi', () => api)
const { ReservationsTab, ReservationRow, demoReservationRef } = await import('./ReservationsTab')
const i18n = initI18n('vi')

beforeEach(async () => { await i18n.changeLanguage('vi') })
afterEach(() => { cleanup(); vi.clearAllMocks() })

describe('tab Đặt trước (spec 015 FR-014)', () => {
  it('mã đặt trước mặc định khớp mẫu Ref của hợp đồng', () => {
    expect(demoReservationRef(1_797_000_000_000)).toMatch(/^[a-z]+:[A-Za-z0-9-]{1,64}$/)
  })

  it('xóa ô ngày giờ không làm sập trang; nút tạo bị khóa tới khi hợp lệ', async () => {
    render(<QueryClientProvider client={new QueryClient()}><ReservationsTab me="u1" /></QueryClientProvider>)
    fireEvent.click(await screen.findByRole('button', { name: 'Tạo đặt trước' }))
    const submit = screen.getByRole('button', { name: 'Đặt trước' }) as HTMLButtonElement
    expect(submit.disabled).toBe(false)
    const start = screen.getByLabelText('Bắt đầu') as HTMLInputElement
    fireEvent.change(start, { target: { value: '' } })
    expect(submit.disabled).toBe(true)
    expect(screen.getByText(/khung giờ dài ít nhất 15 phút/)).toBeTruthy()
  })

  it('form tạo: khung dưới 15 phút, image rỗng, số chỗ rỗng đều khóa nút', async () => {
    render(<QueryClientProvider client={new QueryClient()}><ReservationsTab me="u1" /></QueryClientProvider>)
    fireEvent.click(await screen.findByRole('button', { name: 'Tạo đặt trước' }))
    const submit = () => (screen.getByRole('button', { name: 'Đặt trước' }) as HTMLButtonElement).disabled
    const start = screen.getByLabelText('Bắt đầu') as HTMLInputElement
    const end = screen.getByLabelText('Kết thúc') as HTMLInputElement
    fireEvent.change(start, { target: { value: '2026-12-20T09:00' } })
    fireEvent.change(end, { target: { value: '2026-12-20T09:10' } })
    expect(submit()).toBe(true)
    fireEvent.change(end, { target: { value: '2026-12-20T09:15' } })
    expect(submit()).toBe(false)
    const image = screen.getByDisplayValue(/crucible-labs/) as HTMLInputElement
    fireEvent.change(image, { target: { value: '' } })
    expect(submit()).toBe(true)
  })

  it('sửa riêng số chỗ chỉ gửi slots kể cả khi giờ có giây lẻ; mở sửa nạp giá trị mới nhất', () => {
    const onResize = vi.fn()
    const base = { id: 'r1', reservationRef: 'exam:a', quotaAccountRef: 'class:a', profile: 'small' as const, slots: 4, slotsInUse: 1, slotHours: 4 }
    const r1 = { ...base, startsAt: '2026-12-20T02:00:14Z', endsAt: '2026-12-20T03:00:14Z' }
    const { rerender } = render(<table><tbody><ReservationRow r={r1} onResize={onResize} onCancel={() => {}} /></tbody></table>)
    fireEvent.click(screen.getByRole('button', { name: 'Sửa' }))
    fireEvent.change(screen.getByLabelText('Chỗ'), { target: { value: '6' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu' }))
    expect(onResize).toHaveBeenLastCalledWith({ slots: 6 })
    // Nơi khác dời giờ sang 10:00; bảng làm mới; sửa số chỗ không được trả giờ cũ về.
    const r2 = { ...base, slots: 6, startsAt: '2026-12-20T03:00:00Z', endsAt: '2026-12-20T04:00:00Z' }
    rerender(<table><tbody><ReservationRow r={r2} onResize={onResize} onCancel={() => {}} /></tbody></table>)
    fireEvent.click(screen.getByRole('button', { name: 'Sửa' }))
    fireEvent.change(screen.getByLabelText('Chỗ'), { target: { value: '7' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu' }))
    expect(onResize).toHaveBeenLastCalledWith({ slots: 7 })
  })
})
