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
const { ReservationsTab, demoReservationRef } = await import('./ReservationsTab')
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
})
