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

const classAuto = { ...gv, quotaAccountRef: 'class:tu-tao', allocatedWeeklyMinutes: undefined, usedMinutesThisWeek: 0, activeSessions: 0 }
const demo = { ...gv, quotaAccountRef: 'demo:33333333-3333-3333-3333-333333333333', allocatedWeeklyMinutes: undefined, usedMinutesThisWeek: 0, activeSessions: 0 }
const labCi = { ...gv, quotaAccountRef: 'system:lab-ci', allocatedWeeklyMinutes: undefined, usedMinutesThisWeek: 0, activeSessions: 0 }

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  api.listQuotaAccounts.mockImplementation(async (q: { rootOnly?: boolean; parentRef?: string }) =>
    q.rootOnly ? { items: [gv, classAuto, labCi, demo] } : { items: [{ ...gv, quotaAccountRef: 'class:it3070', parentRef: gv.quotaAccountRef, weeklyMinutes: 4000, usedMinutesThisWeek: 100 }] })
  settings.listSettings.mockResolvedValue([
    { key: 'quota.defaultWeeklyMinutes', value: 6000 }, { key: 'quota.defaultMaxConcurrentSessions', value: 60 },
    { key: 'quota.defaultReservationSlotHours', value: 300 },
  ])
})
afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

/** Nút "Thêm giảng viên" chỉ bật khi danh sách đã tải xong. */
async function openAdd() {
  const b = (await screen.findByRole('button', { name: 'Thêm giảng viên' })) as HTMLButtonElement
  await waitFor(() => expect(b.disabled).toBe(false))
  fireEvent.click(b)
}

const renderPage = () => render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><QuotasPage /></QueryClientProvider>)

describe('hạn mức giảng viên (spec 017 SC-001)', () => {
  it('FR-002 đã dùng / trần, đánh dấu từ 90%; FR-003 mở dòng xem lớp đã chia', async () => {
    renderPage()
    const row = await screen.findByTestId(`quota-${gv.quotaAccountRef}`)
    expect(row.textContent).toContain('5.500 / 6.000 phút')
    expect(within(row).getAllByText('Gần hết')).toHaveLength(1)
    expect(row.textContent).toContain('3 / 60')
    fireEvent.click(within(row).getByRole('button', { name: `Xem các lớp đã chia của ${gv.quotaAccountRef}` }))
    expect(await screen.findByText('class:it3070')).toBeTruthy()
    expect(api.listQuotaAccounts).toHaveBeenCalledWith({ parentRef: gv.quotaAccountRef })
  })

  it('FR-004 sửa trần gửi đúng thân; 422 báo tại hộp thoại', async () => {
    api.putQuotaAccount.mockRejectedValueOnce({ status: 422, code: 'QUOTA_CEILING_EXCEEDED' })
    renderPage()
    const row = await screen.findByTestId(`quota-${gv.quotaAccountRef}`)
    fireEvent.click(within(row).getByRole('button', { name: `Sửa trần của ${gv.quotaAccountRef}` }))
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
    await openAdd()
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

  it('tài khoản class: tự tạo và system: chỉ xem (không có nút sửa), có nhãn giải thích; giảng viên đứng trước', async () => {
    renderPage()
    const classRow = await screen.findByTestId('quota-class:tu-tao')
    expect(within(classRow).queryByRole('button', { name: /Sửa trần/ })).toBeNull()
    expect(classRow.textContent).toContain('chờ M3')
    const sysRow = screen.getByTestId('quota-system:lab-ci')
    expect(within(sysRow).queryByRole('button', { name: /Sửa trần/ })).toBeNull()
    const rows = screen.getAllByTestId(/^quota-/).map((r) => r.getAttribute('data-testid'))
    expect(rows[0]).toBe(`quota-${gv.quotaAccountRef}`)
  })

  it('thêm giảng viên đã có trần: không cho lưu đè, chuyển sang sửa trần hiện có', async () => {
    renderPage()
    await openAdd()
    // Chờ giá trị mặc định để nút Lưu chỉ bị khóa vì trùng, không vì ô trống.
    await waitFor(() => expect((within(screen.getByRole('dialog')).getByLabelText('Giờ máy mỗi tuần (phút)') as HTMLInputElement).value).toBe('6000'))
    fireEvent.change(within(screen.getByRole('dialog')).getByLabelText('Mã người dùng (Keycloak)'), { target: { value: '11111111-1111-1111-1111-111111111111' } })
    expect((within(screen.getByRole('dialog')).getByRole('button', { name: 'Lưu' }) as HTMLButtonElement).disabled).toBe(true)
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Sửa trần hiện có' }))
    expect(screen.getByRole('dialog').textContent).toContain(`Sửa trần: ${gv.quotaAccountRef}`)
    expect((within(screen.getByRole('dialog')).getByLabelText('Giờ máy mỗi tuần (phút)') as HTMLInputElement).value).toBe('6000')
    expect(api.putQuotaAccount).not.toHaveBeenCalled()
  })

  it('giá trị mặc định về sau khi đã gõ mã vẫn được điền; lưu xong đóng hộp và tải lại bảng', async () => {
    let resolve: (v: unknown) => void = () => {}
    settings.listSettings.mockReturnValue(new Promise((r) => { resolve = r }))
    renderPage()
    await openAdd()
    fireEvent.change(within(screen.getByRole('dialog')).getByLabelText('Mã người dùng (Keycloak)'), { target: { value: '33333333-3333-3333-3333-333333333333' } })
    resolve([{ key: 'quota.defaultWeeklyMinutes', value: 7000 }, { key: 'quota.defaultMaxConcurrentSessions', value: 50 }, { key: 'quota.defaultReservationSlotHours', value: 200 }])
    await waitFor(() => expect((within(screen.getByRole('dialog')).getByLabelText('Giờ máy mỗi tuần (phút)') as HTMLInputElement).value).toBe('7000'))
    const calls = api.listQuotaAccounts.mock.calls.length
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Lưu' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(api.listQuotaAccounts.mock.calls.length).toBeGreaterThan(calls)
  })

  it('đánh dấu đúng biên 90% và vượt trần', async () => {
    const { Usage } = await import('./QuotasPage')
    const { container: a } = render(<Usage used={90} limit={100} />)
    expect(a.textContent).toContain('Gần hết')
    const { container: b } = render(<Usage used={89} limit={100} />)
    expect(b.textContent).not.toContain('Gần hết')
    const { container: c } = render(<Usage used={120} limit={100} />)
    expect(c.textContent).toContain('Vượt trần')
  })

  it('gõ số trước rồi mới nhập mã trùng: chuyển sang sửa trần hiện có hiện đúng giá trị thật, không giữ số đã gõ', async () => {
    renderPage()
    await openAdd()
    const dialog = () => screen.getByRole('dialog')
    await waitFor(() => expect((within(dialog()).getByLabelText('Giờ máy mỗi tuần (phút)') as HTMLInputElement).value).toBe('6000'))
    fireEvent.change(within(dialog()).getByLabelText('Giờ máy mỗi tuần (phút)'), { target: { value: '100' } })
    fireEvent.change(within(dialog()).getByLabelText('Mã người dùng (Keycloak)'), { target: { value: '11111111-1111-1111-1111-111111111111' } })
    fireEvent.click(within(dialog()).getByRole('button', { name: 'Sửa trần hiện có' }))
    expect((within(dialog()).getByLabelText('Giờ máy mỗi tuần (phút)') as HTMLInputElement).value).toBe(String(gv.weeklyMinutes))
  })

  it('danh sách tải lỗi: không cho thêm giảng viên (không kiểm được trùng mã)', async () => {
    api.listQuotaAccounts.mockRejectedValue({ status: 503 })
    renderPage()
    expect(await screen.findByRole('alert')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Thêm giảng viên' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('tài khoản demo: có nhãn phòng thử và sửa được; nút Thêm khóa khi danh sách đang tải', async () => {
    let resolve: (v: unknown) => void = () => {}
    api.listQuotaAccounts.mockImplementationOnce(() => new Promise((r) => { resolve = r }))
    renderPage()
    expect((screen.getByRole('button', { name: 'Thêm giảng viên' }) as HTMLButtonElement).disabled).toBe(true)
    expect(screen.getByText(/khi danh sách đã tải xong/)).toBeTruthy()
    resolve({ items: [gv, demo] })
    const row = await screen.findByTestId(`quota-${demo.quotaAccountRef}`)
    expect(row.textContent).toContain('Tài khoản phòng thử')
    expect(within(row).getByRole('button', { name: /Sửa trần của demo:/ })).toBeTruthy()
  })
})
