import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '../i18n/i18n'
import { pendingChanges, validateValue } from './model'
import type { Setting } from './settingsApi'

const setting = (key: string, over: Partial<Setting> = {}): Setting => ({
  key, value: 10, defaultValue: 10, minimum: 1, maximum: 60, unit: 'MINUTES', description: key, ...over,
})

const api = vi.hoisted(() => ({
  listSettings: vi.fn(),
  updateSetting: vi.fn(async () => ({})),
  listSettingChanges: vi.fn(async () => []),
}))
vi.mock('./settingsApi', () => api)
const { SettingsPage } = await import('./SettingsPage')
const i18n = initI18n('vi')

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  api.listSettings.mockImplementation(async (m: string) => {
    if (m === 'runtime')
      return [setting('queue.timeoutMinutes'), setting('reservation.maxCapacityRatio', { value: 0.8, defaultValue: 0.8, minimum: 0.5, maximum: 0.95, unit: 'RATIO' })]
    throw { status: 501, code: 'NOT_IMPLEMENTED' }
  })
})
afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

const renderPage = () => render(<QueryClientProvider client={new QueryClient()}><SettingsPage /></QueryClientProvider>)

describe('SCR-42 tham số hệ thống (spec 016 SC-001)', () => {
  it('FR-004 AC-P1.2 kiểm khoảng, số nguyên (trừ RATIO), rỗng', () => {
    const minutes = setting('queue.timeoutMinutes')
    expect(validateValue(minutes, '61')).toBe('range')
    expect(validateValue(minutes, '0')).toBe('range')
    expect(validateValue(minutes, '2.5')).toBe('integer')
    expect(validateValue(minutes, '')).toBe('required')
    expect(validateValue(minutes, '60')).toBeNull()
    const ratio = setting('cpuAbuse.ratio', { minimum: 0.5, maximum: 1, unit: 'RATIO' })
    expect(validateValue(ratio, '0,95')).toBeNull()
    expect(pendingChanges([minutes], { 'queue.timeoutMinutes': '10' })).toEqual([])
    // Không nhận dấu phân cách nghìn, hệ 16, số mũ.
    const big = setting('quota.defaultWeeklyMinutes', { minimum: 0, maximum: 100000 })
    for (const v of ['6.000', '6,000', '0x10', '1e1']) expect(validateValue(big, v), v).toBe('integer')
    expect(validateValue(ratio, '1e-1')).toBe('required')
  })

  it('FR-006 AC-P1.1 hộp xác nhận liệt kê cũ, mới; lưu gọi API của module sở hữu', async () => {
    renderPage()
    const input = await screen.findByLabelText('Thời gian chờ cấp tối đa của phiên')
    fireEvent.change(input, { target: { value: '99' } })
    expect(screen.getByText('Giá trị phải trong khoảng 1–60.')).toBeTruthy()
    expect((screen.getByRole('button', { name: /Lưu thay đổi/ }) as HTMLButtonElement).disabled).toBe(true)
    fireEvent.change(input, { target: { value: '20' } })
    expect(screen.getByText('Khác mặc định')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thay đổi (1)' }))
    const row = within(screen.getByRole('dialog')).getByTestId('confirm-queue.timeoutMinutes')
    expect(row.textContent).toContain('10')
    expect(row.textContent).toContain('20')
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Lưu' }))
    await waitFor(() => expect(api.updateSetting).toHaveBeenCalledWith('runtime', 'queue.timeoutMinutes', 20))
    expect(api.updateSetting).toHaveBeenCalledTimes(1)
  })

  it('FR-008 nhóm của module trả 501 báo chưa sẵn sàng; nhóm M1 vẫn dùng được', async () => {
    renderPage()
    expect(await screen.findByLabelText('Thời gian chờ cấp tối đa của phiên')).toBeTruthy()
    fireEvent.click(screen.getByRole('tab', { name: 'Soạn bài, chấm' }))
    expect((await screen.findByTestId('module-unavailable')).textContent).toContain('M2 Bài lab và chấm chưa cung cấp tham số')
    fireEvent.click(screen.getByRole('tab', { name: 'Kỳ thi' }))
    expect((await screen.findByTestId('module-unavailable')).textContent).toContain('M3')
    expect(screen.getByText(/chốt vào kỳ thi khi lên lịch/)).toBeTruthy()
  })

  it('FR-007 lịch sử sửa của tham số', async () => {
    api.listSettingChanges.mockResolvedValueOnce([
      { key: 'queue.timeoutMinutes', oldValue: 10, newValue: 20, changedAt: '2026-12-17T03:00:00Z', changedBy: '11111111-1111-1111-1111-111111111111' },
    ] as never)
    renderPage()
    await screen.findByLabelText('Thời gian chờ cấp tối đa của phiên')
    fireEvent.click(within(screen.getByTestId('setting-queue.timeoutMinutes')).getByRole('button', { name: 'Lịch sử sửa' }))
    const dialog = await screen.findByRole('dialog')
    await waitFor(() => expect(dialog.textContent).toContain('11111111'))
    expect(dialog.textContent).toContain('10:00')
    expect(api.listSettingChanges).toHaveBeenCalledWith('runtime', 'queue.timeoutMinutes', 0, 10)
    fireEvent.keyDown(document, { key: 'Escape' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it('FR-006 tham số của M2 lưu qua API của M2', async () => {
    api.listSettings.mockImplementation(async (m: string) => {
      if (m === 'content') return [setting('answer.defaultMaxTries', { value: 3, defaultValue: 3, minimum: 1, maximum: 10, unit: 'COUNT' })]
      if (m === 'runtime') return [setting('queue.timeoutMinutes')]
      throw { status: 501 }
    })
    renderPage()
    await screen.findByLabelText('Thời gian chờ cấp tối đa của phiên')
    fireEvent.click(screen.getByRole('tab', { name: 'Soạn bài, chấm' }))
    fireEvent.change(await screen.findByLabelText('Số lần trả lời mặc định của bước tự luận'), { target: { value: '5' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thay đổi (1)' }))
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Lưu' }))
    await waitFor(() => expect(api.updateSetting).toHaveBeenCalledWith('content', 'answer.defaultMaxTries', 5))
  })

  it('FR-006 mất kết nối giữa chừng: dừng gửi, giữ thay đổi chưa gửi; lưu theo thứ tự tab', async () => {
    api.listSettings.mockImplementation(async (m: string) => {
      if (m === 'runtime')
        return [setting('cpuAbuse.windowMinutes'), setting('queue.timeoutMinutes'), setting('reservation.leadMinutes', { value: 15, defaultValue: 15, minimum: 5, maximum: 60 })]
      throw { status: 501 }
    })
    // queue lưu được; reservation mất kết nối; cpuAbuse không được gửi.
    api.updateSetting.mockResolvedValueOnce({} as never).mockRejectedValueOnce({})
    renderPage()
    fireEvent.change(await screen.findByLabelText('Thời gian chờ cấp tối đa của phiên'), { target: { value: '20' } })
    fireEvent.change(screen.getByLabelText('Thời gian giữ chỗ trước giờ thi'), { target: { value: '30' } })
    fireEvent.click(screen.getByRole('tab', { name: 'Dùng CPU bất thường' }))
    fireEvent.change(await screen.findByLabelText('Cửa sổ tính trung bình để phát hiện'), { target: { value: '40' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thay đổi (3)' }))
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Lưu' }))
    await waitFor(() => expect(api.updateSetting).toHaveBeenCalledTimes(2))
    await new Promise((r) => setTimeout(r, 20))
    expect(api.updateSetting.mock.calls.map((c) => (c as unknown[])[1])).toEqual(['queue.timeoutMinutes', 'reservation.leadMinutes'])
    // Tham số mất kết nối còn bản nháp và báo lỗi mạng; tham số đã lưu không còn nháp.
    await waitFor(() => expect((screen.getByLabelText('Cửa sổ tính trung bình để phát hiện') as HTMLInputElement).value).toBe('40'))
    fireEvent.click(screen.getByRole('tab', { name: 'Phiên và đặt trước' }))
    expect((screen.getByLabelText('Thời gian giữ chỗ trước giờ thi') as HTMLInputElement).value).toBe('30')
    expect(screen.getByText(/Không kết nối được/)).toBeTruthy()
    expect((screen.getByLabelText('Thời gian chờ cấp tối đa của phiên') as HTMLInputElement).value).toBe('10')
    expect(screen.getByRole('button', { name: 'Lưu thay đổi (2)' })).toBeTruthy()
  })

  it('FR-006 lỗi 422 của một tham số báo tại dòng, tham số khác vẫn lưu', async () => {
    api.updateSetting.mockRejectedValueOnce({ status: 422, code: 'SETTING_OUT_OF_RANGE' }).mockResolvedValueOnce({} as never)
    renderPage()
    fireEvent.change(await screen.findByLabelText('Thời gian chờ cấp tối đa của phiên'), { target: { value: '20' } })
    fireEvent.change(screen.getByLabelText('Tỉ lệ sức chứa tối đa dành cho đặt trước'), { target: { value: '0,9' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu thay đổi (2)' }))
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Lưu' }))
    await waitFor(() => expect(api.updateSetting).toHaveBeenCalledTimes(2))
    expect(api.updateSetting).toHaveBeenLastCalledWith('runtime', 'reservation.maxCapacityRatio', 0.9)
    expect(await screen.findByRole('alert')).toBeTruthy()
    expect(within(screen.getByTestId('setting-queue.timeoutMinutes')).getByRole('alert')).toBeTruthy()
  })

  it('FR-008 module chưa có route tham số (404) cũng báo chưa sẵn sàng', async () => {
    api.listSettings.mockImplementation(async (m: string) => {
      if (m === 'runtime') return [setting('queue.timeoutMinutes')]
      throw { status: 404, code: 'NOT_FOUND' }
    })
    renderPage()
    await screen.findByLabelText('Thời gian chờ cấp tối đa của phiên')
    fireEvent.click(screen.getByRole('tab', { name: 'Soạn bài, chấm' }))
    expect((await screen.findByTestId('module-unavailable')).textContent).toContain('chưa cung cấp tham số')
    expect(screen.queryByRole('alert')).toBeNull()
  })
})
