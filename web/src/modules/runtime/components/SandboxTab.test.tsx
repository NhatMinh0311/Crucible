import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'

const session = (phase: string) => ({
  id: 'aaaaaaaa-0000-0000-0000-000000000001', phase, priority: 'PRACTICE', profile: 'small', image: 'img', ownerUserId: 'me',
  quotaAccountRef: 'demo:me', createdAt: '2026-12-17T03:00:00Z', labels: {},
})
const api = vi.hoisted(() => ({
  PROFILES: ['small', 'medium'],
  PRIORITIES: ['EXAM', 'PRACTICE', 'LAB_CI'],
  listSessions: vi.fn(),
  createSession: vi.fn(),
  extendSession: vi.fn(),
  terminateSession: vi.fn(),
}))
vi.mock('../api/runtimeApi', () => api)
vi.mock('./Terminal', () => ({ Terminal: () => <div data-testid="terminal" /> }))
vi.mock('./RecordingPlayer', () => ({ RecordingPlayer: () => null }))
const { SandboxTab } = await import('./SandboxTab')
const i18n = initI18n('vi')

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  vi.useFakeTimers({ shouldAdvanceTime: true })
})
afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.clearAllMocks()
})

describe('Phòng thử (spec 015 FR-016)', () => {
  it('phiên đang dựng: hỏi lại mỗi giây; READY thì thôi hỏi nhanh', async () => {
    api.listSessions.mockResolvedValueOnce({ items: [session('PROVISIONING')], total: 1 }).mockResolvedValue({ items: [session('READY')], total: 1 })
    render(<QueryClientProvider client={new QueryClient()}><SandboxTab me="me" /></QueryClientProvider>)
    await screen.findByText(/aaaaaaaa/)
    expect(api.listSessions).toHaveBeenCalledTimes(1)
    await act(async () => { await vi.advanceTimersByTimeAsync(1100) })
    expect(api.listSessions).toHaveBeenCalledTimes(2)
    await act(async () => { await vi.advanceTimersByTimeAsync(3000) })
    expect(api.listSessions).toHaveBeenCalledTimes(2)
  })

  it('ô số phiên (Chạy thử) xóa được rồi gõ số mới; ngoài 1–10 thì khóa nút tạo; tạo đúng số phiên', async () => {
    api.listSessions.mockResolvedValue({ items: [], total: 0 })
    api.createSession.mockResolvedValue({ id: 'x', phase: 'PENDING' })
    render(<QueryClientProvider client={new QueryClient()}><SandboxTab me="me" /></QueryClientProvider>)
    fireEvent.change(screen.getByLabelText('Độ ưu tiên'), { target: { value: 'LAB_CI' } })
    const count = screen.getByLabelText('Số phiên') as HTMLInputElement
    const submit = screen.getByRole('button', { name: 'Tạo phiên' }) as HTMLButtonElement
    fireEvent.change(count, { target: { value: '' } })
    expect(count.value).toBe('')
    expect(submit.disabled).toBe(true)
    fireEvent.change(count, { target: { value: '11' } })
    expect(submit.disabled).toBe(true)
    fireEvent.change(count, { target: { value: '4' } })
    expect(submit.disabled).toBe(false)
    fireEvent.click(submit)
    await waitFor(() => expect(api.createSession).toHaveBeenCalledTimes(4))
  })

  it('không hoạt động tối đa và gia hạn tối đa chỉnh được, ngoài khoảng thì khóa nút, gửi đúng vào environment', async () => {
    api.listSessions.mockResolvedValue({ items: [], total: 0 })
    api.createSession.mockResolvedValue({ id: 'x', phase: 'PENDING' })
    render(<QueryClientProvider client={new QueryClient()}><SandboxTab me="me" /></QueryClientProvider>)
    const idle = screen.getByLabelText(/Không hoạt động tối đa/) as HTMLInputElement
    const ext = screen.getByLabelText(/Gia hạn tối đa/) as HTMLInputElement
    const submit = screen.getByRole('button', { name: 'Tạo phiên' }) as HTMLButtonElement
    for (const v of ['4', '61', '1e1', '5.5', '']) {
      fireEvent.change(idle, { target: { value: v } })
      expect(submit.disabled, v).toBe(true)
    }
    fireEvent.change(idle, { target: { value: '60' } })
    fireEvent.change(ext, { target: { value: '61' } })
    expect(submit.disabled).toBe(true)
    fireEvent.change(ext, { target: { value: '0' } })
    fireEvent.click(submit)
    await waitFor(() => expect(api.createSession).toHaveBeenCalled())
    const body = api.createSession.mock.calls[0]![0] as { environment: { idleMinutes: number; maxExtensionMinutes: number } }
    expect(body.environment.idleMinutes).toBe(60)
    expect(body.environment.maxExtensionMinutes).toBe(0)
  })

  it('phiên Thi, Chạy thử không hiện ô không hoạt động, gia hạn (chỉ áp dụng cho Luyện tập)', async () => {
    api.listSessions.mockResolvedValue({ items: [], total: 0 })
    render(<QueryClientProvider client={new QueryClient()}><SandboxTab me="me" /></QueryClientProvider>)
    expect(screen.getByLabelText(/Không hoạt động tối đa/)).toBeTruthy()
    fireEvent.change(screen.getByLabelText('Độ ưu tiên'), { target: { value: 'LAB_CI' } })
    expect(screen.queryByLabelText(/Không hoạt động tối đa/)).toBeNull()
    expect(screen.queryByLabelText(/Gia hạn tối đa/)).toBeNull()
  })
})
