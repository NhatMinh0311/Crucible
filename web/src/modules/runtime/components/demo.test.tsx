import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import type { ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'

const api = vi.hoisted(() => ({
  PROFILES: ['small', 'medium'],
  PRIORITIES: ['EXAM', 'PRACTICE', 'LAB_CI'],
  execInSession: vi.fn(),
  listSessionEvents: vi.fn(),
  getCapacity: vi.fn(),
  listReservations: vi.fn(async () => ({ items: [] })),
  createReservation: vi.fn(),
  cancelReservation: vi.fn(),
  resizeReservation: vi.fn(),
  findCapacityWindows: vi.fn(async () => ({ windows: [] })),
  listSessions: vi.fn(async () => ({ items: [], total: 0 })),
  createSession: vi.fn(async () => ({ id: 'x', phase: 'PENDING' })),
  extendSession: vi.fn(),
  terminateSession: vi.fn(),
}))
vi.mock('../api/runtimeApi', () => api)
vi.mock('./Terminal', () => ({ Terminal: () => null }))
vi.mock('./RecordingPlayer', () => ({ RecordingPlayer: () => null }))
const { advancedEnvironment, advancedErrors, DEFAULT_ADVANCED } = await import('./AdvancedEnvironment')
const { ExecPanel } = await import('./ExecPanel')
const { EventsDialog } = await import('./EventsDialog')
const { SandboxTab } = await import('./SandboxTab')
const { ReservationsTab } = await import('./ReservationsTab')
const i18n = initI18n('vi')

const wrap = (ui: ReactNode) => render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>{ui}</QueryClientProvider>)

beforeEach(async () => { await i18n.changeLanguage('vi') })
afterEach(() => { cleanup(); vi.clearAllMocks() })

describe('trình diễn M1 (spec 018 SC-002)', () => {
  it('FR-010 phần nâng cao: environment đúng, bỏ trường rỗng; tệp sai đường dẫn hoặc quyền bị chặn', () => {
    expect(advancedEnvironment(DEFAULT_ADVANCED)).toEqual({ network: 'none', cpuIntensive: false })
    const a = { network: 'mirror' as const, netAdmin: true, cpuIntensive: true, files: [{ path: '/root/a', content: 'x', mode: '0644' }], setup: 'exit 1' }
    expect(advancedEnvironment(a)).toEqual({ network: 'mirror', cpuIntensive: true, capabilities: ['NET_ADMIN'], files: a.files, setup: 'exit 1' })
    expect(advancedErrors({ ...a, files: [{ path: 'root/a', content: '', mode: '0644' }] })).toContain('file')
    expect(advancedErrors({ ...a, files: [{ path: '/a', content: '', mode: '999' }] })).toContain('file')
    expect(advancedErrors(a)).toEqual([])
  })

  it('FR-010 phòng thử gửi mạng mirror và NET_ADMIN trong environment', async () => {
    wrap(<SandboxTab me="me" />)
    fireEvent.click(screen.getByText('Nâng cao (trình diễn)'))
    fireEvent.change(screen.getByLabelText('Mạng'), { target: { value: 'mirror' } })
    fireEvent.click(screen.getByLabelText(/Cấp NET_ADMIN/))
    fireEvent.click(screen.getByRole('button', { name: 'Tạo phiên' }))
    await waitFor(() => expect(api.createSession).toHaveBeenCalled())
    const env = ((api.createSession.mock.calls as unknown[][])[0]![0] as { environment: Record<string, unknown> }).environment
    expect(env.network).toBe('mirror')
    expect(env.capabilities).toEqual(['NET_ADMIN'])
  })

  it('FR-011 lệnh kiểm tra: CHECK tối đa 15 giây, gửi đúng thân, hiện mã thoát và đầu ra', async () => {
    api.execInSession.mockResolvedValue({ exitCode: 1, timedOut: false, invalidCommand: false, stdout: 'thiếu tệp', stderr: '', durationMs: 42 })
    wrap(<ExecPanel sessionId="s1" />)
    const timeout = screen.getByLabelText(/Thời hạn/) as HTMLInputElement
    const run = screen.getByRole('button', { name: 'Chạy' }) as HTMLButtonElement
    fireEvent.change(timeout, { target: { value: '16' } })
    expect(run.disabled).toBe(true)
    fireEvent.change(screen.getByLabelText('Mục đích'), { target: { value: 'RESTORE' } })
    expect(run.disabled).toBe(false)
    fireEvent.change(screen.getByLabelText('Mục đích'), { target: { value: 'CHECK' } })
    fireEvent.change(timeout, { target: { value: '5' } })
    fireEvent.change(screen.getByLabelText('Script'), { target: { value: 'test -f /x' } })
    fireEvent.click(run)
    const result = await screen.findByTestId('exec-result')
    expect(api.execInSession).toHaveBeenCalledWith('s1', { purpose: 'CHECK', script: 'test -f /x', timeoutSeconds: 5 })
    expect(result.textContent).toContain('Mã thoát: 1')
    expect(result.textContent).toContain('thiếu tệp')
    expect(result.textContent).toContain('42 ms')
  })

  it('FR-013 nhật ký sự kiện: theo sequence, dữ liệu mở rộng được, dòng sổ giờ máy', async () => {
    api.listSessionEvents.mockResolvedValue({
      items: [
        { id: 'a', sequence: 1, type: 'runtime.session.ready', createdAt: '2026-12-17T03:00:00Z', sentAt: '2026-12-17T03:00:01Z', data: { sessionId: 's1' } },
        { id: 'b', sequence: 2, type: 'runtime.session.terminated', createdAt: '2026-12-17T03:10:00Z', data: { endReason: 'ADMIN' } },
      ],
      usage: { quotaAccountRef: 'demo:me', weekStartsAt: '2026-12-13T17:00:00Z', minutes: 10 },
    })
    wrap(<EventsDialog sessionId="s1" onClose={() => {}} />)
    expect((await screen.findByTestId('event-1')).textContent).toContain('runtime.session.ready')
    expect(screen.getByTestId('event-2').textContent).toContain('Chưa gửi')
    expect(within(screen.getByTestId('event-2')).getByText(/"endReason": "ADMIN"/)).toBeTruthy()
    expect(screen.getByTestId('events-usage').textContent).toContain('10 phút')
  })

  it('FR-012 xem trước sức chứa của khung trước khi tạo đặt trước; vượt phần còn lại thì cảnh báo', async () => {
    api.getCapacity.mockResolvedValue({ profile: 'small', totalSlots: 10, reservedSlots: 8, availableSlots: 2 })
    wrap(<ReservationsTab me="me" />)
    fireEvent.click(await screen.findByRole('button', { name: 'Tạo đặt trước' }))
    const preview = await screen.findByTestId('capacity-preview')
    expect(preview.textContent).toContain('còn đặt được 2 chỗ')
    expect(preview.textContent).not.toContain('vượt phần còn lại') // mặc định 2 chỗ, vừa đủ
    fireEvent.change(screen.getByLabelText('Chỗ'), { target: { value: '3' } })
    expect(screen.getByTestId('capacity-preview').textContent).toContain('Yêu cầu 3 chỗ vượt phần còn lại')
    expect(api.getCapacity).toHaveBeenCalledWith(expect.objectContaining({ profile: 'small' }))
  })

  it('FR-012 khung giờ ngược không gọi getCapacity; tệp sai thì có dòng giải thích', async () => {
    api.getCapacity.mockResolvedValue({ profile: 'small', totalSlots: 10, reservedSlots: 0, availableSlots: 10 })
    wrap(<ReservationsTab me="me" />)
    fireEvent.click(await screen.findByRole('button', { name: 'Tạo đặt trước' }))
    await screen.findByTestId('capacity-preview')
    const calls = api.getCapacity.mock.calls.length
    fireEvent.change(screen.getByLabelText('Kết thúc'), { target: { value: '2020-01-01T00:00' } })
    await new Promise((r) => setTimeout(r, 20))
    expect(api.getCapacity.mock.calls.length).toBe(calls)
    cleanup()
    wrap(<SandboxTab me="me" />)
    fireEvent.click(screen.getByText('Nâng cao (trình diễn)'))
    fireEvent.click(screen.getByRole('button', { name: 'Thêm tệp' }))
    expect(screen.getByText(/Phần Nâng cao có ô chưa hợp lệ/)).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Tạo phiên' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('phần Nâng cao giữ mở khi gõ ký tự đầu của đường dẫn tệp và khi xóa tệp', async () => {
    wrap(<SandboxTab me="me" />)
    fireEvent.click(screen.getByText('Nâng cao (trình diễn)'))
    const details = screen.getByText('Nâng cao (trình diễn)').closest('details')!
    fireEvent.click(screen.getByRole('button', { name: 'Thêm tệp' }))
    expect(details.open).toBe(true)
    fireEvent.change(screen.getByLabelText('Đường dẫn tệp 1'), { target: { value: '/' } })
    expect(details.open).toBe(true)
    fireEvent.click(screen.getByRole('button', { name: 'Thêm tệp' }))
    fireEvent.click(screen.getByRole('button', { name: 'Bỏ tệp 2' }))
    expect(details.open).toBe(true)
    fireEvent.click(screen.getByRole('button', { name: 'Bỏ tệp 1' }))
    expect(details.open).toBe(true)
  })
})
