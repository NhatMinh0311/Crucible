import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'

const api = vi.hoisted(() => ({ listQuotaAccounts: vi.fn(), putQuotaAccount: vi.fn(async () => ({})) }))
vi.mock('../api/runtimeApi', () => api)
const settings = vi.hoisted(() => ({ listSettings: vi.fn() }))
vi.mock('@/shell/settings/settingsApi', () => settings)
const { QuotasPage } = await import('./QuotasPage')
const i18n = initI18n('vi')

const gv = {
  quotaAccountRef: 'instructor:11111111-1111-1111-1111-111111111111', weeklyMinutes: 6000, maxConcurrentSessions: 60,
  usedMinutesThisWeek: 5500, activeSessions: 3, weekStartsAt: '2026-12-13T17:00:00Z', allocatedWeeklyMinutes: 4000,
  monthlyReservationSlotHours: 300, usedReservationSlotHoursThisMonth: 12,
}

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  api.listQuotaAccounts.mockImplementation(async (q: { rootOnly?: boolean; parentRef?: string }) =>
    q.rootOnly ? { items: [gv] } : { items: [{ ...gv, quotaAccountRef: 'class:it3070', parentRef: gv.quotaAccountRef, weeklyMinutes: 4000, usedMinutesThisWeek: 100 }] })
  settings.listSettings.mockResolvedValue([
    { key: 'quota.defaultWeeklyMinutes', value: 6000 }, { key: 'quota.defaultMaxConcurrentSessions', value: 60 },
    { key: 'quota.defaultReservationSlotHours', value: 300 },
  ])
})
afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

const renderPage = () => render(<QueryClientProvider client={new QueryClient()}><QuotasPage /></QueryClientProvider>)

describe('hạn mức giảng viên (spec 017 SC-001)', () => {
  it('FR-002 đã dùng / trần, đánh dấu từ 90%; FR-003 mở dòng xem lớp đã chia', async () => {
    renderPage()
    const row = await screen.findByTestId(`quota-${gv.quotaAccountRef}`)
    expect(row.textContent).toContain('5.500 / 6.000 phút')
    expect(within(row).getAllByText('Gần hết')).toHaveLength(1)
    expect(row.textContent).toContain('3 / 60')
    fireEvent.click(within(row).getByRole('button', { name: 'Xem các lớp đã chia' }))
    expect(await screen.findByText('class:it3070')).toBeTruthy()
    expect(api.listQuotaAccounts).toHaveBeenCalledWith({ parentRef: gv.quotaAccountRef })
  })

  it('FR-004 sửa trần gửi đúng thân; 422 báo tại hộp thoại', async () => {
    api.putQuotaAccount.mockRejectedValueOnce({ status: 422, code: 'QUOTA_CEILING_EXCEEDED' })
    renderPage()
    const row = await screen.findByTestId(`quota-${gv.quotaAccountRef}`)
    fireEvent.click(within(row).getByRole('button', { name: 'Sửa trần' }))
    const dialog = screen.getByRole('dialog')
    fireEvent.change(within(dialog).getByLabelText('Giờ máy mỗi tuần (phút)'), { target: { value: '3000' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Lưu' }))
    await waitFor(() => expect(api.putQuotaAccount).toHaveBeenCalledWith(gv.quotaAccountRef, { weeklyMinutes: 3000, maxConcurrentSessions: 60, monthlyReservationSlotHours: 300 }))
    expect(await within(screen.getByRole('dialog')).findByRole('alert')).toBeTruthy()
    fireEvent.change(within(screen.getByRole('dialog')).getByLabelText('Phiên đồng thời'), { target: { value: '501' } })
    expect((within(screen.getByRole('dialog')).getByRole('button', { name: 'Lưu' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('FR-005 thêm giảng viên: mã instructor:<uuid>, giá trị mặc định từ tham số, mã không phải UUID bị chặn', async () => {
    renderPage()
    fireEvent.click(await screen.findByRole('button', { name: 'Thêm giảng viên' }))
    const dialog = screen.getByRole('dialog')
    await waitFor(() => expect((within(dialog).getByLabelText('Giờ máy mỗi tuần (phút)') as HTMLInputElement).value).toBe('6000'))
    const save = within(dialog).getByRole('button', { name: 'Lưu' }) as HTMLButtonElement
    fireEvent.change(within(dialog).getByLabelText('Mã người dùng (Keycloak)'), { target: { value: 'gv1' } })
    expect(save.disabled).toBe(true)
    fireEvent.change(within(dialog).getByLabelText('Mã người dùng (Keycloak)'), { target: { value: '22222222-2222-2222-2222-22222222ABCD' } })
    fireEvent.click(save)
    await waitFor(() => expect(api.putQuotaAccount).toHaveBeenCalledWith('instructor:22222222-2222-2222-2222-22222222abcd',
      { weeklyMinutes: 6000, maxConcurrentSessions: 60, monthlyReservationSlotHours: 300 }))
  })
})
