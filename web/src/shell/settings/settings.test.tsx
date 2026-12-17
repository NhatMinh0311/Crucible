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
})
