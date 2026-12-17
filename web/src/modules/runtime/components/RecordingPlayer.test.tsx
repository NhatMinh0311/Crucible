import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'

const player = vi.hoisted(() => ({ create: vi.fn(() => ({ dispose() {} })) }))
vi.mock('asciinema-player', () => player)
vi.mock('asciinema-player/dist/bundle/asciinema-player.css', () => ({}))
const api = vi.hoisted(() => ({ getRecording: vi.fn() }))
vi.mock('../api/runtimeApi', () => api)
const { RecordingPlayer } = await import('./RecordingPlayer')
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

const renderPlayer = () => render(<QueryClientProvider client={new QueryClient()}><RecordingPlayer sessionId="s1" /></QueryClientProvider>)

describe('trình phát bản ghi (spec 015 FR-018)', () => {
  it('phiên vừa kết thúc: 404 thì báo đang xử lý và thử lại, có bản ghi thì phát, tải ngay', async () => {
    api.getRecording.mockRejectedValueOnce({ status: 404, code: 'NOT_FOUND' }).mockResolvedValueOnce({ url: 'https://h/v1/recordings/s1?sig=x', expiresAt: '', durationSeconds: 84 })
    renderPlayer()
    expect(await screen.findByText('Bản ghi đang được xử lý…')).toBeTruthy()
    await vi.advanceTimersByTimeAsync(2100)
    await waitFor(() => expect(player.create).toHaveBeenCalled())
    expect(player.create.mock.calls[0]).toEqual(expect.arrayContaining(['https://h/v1/recordings/s1?sig=x', expect.objectContaining({ preload: true })]))
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('hết lượt thử mà vẫn 404: báo chưa có bản ghi, không báo "không tìm thấy dữ liệu"', async () => {
    api.getRecording.mockRejectedValue({ status: 404, code: 'NOT_FOUND' })
    renderPlayer()
    await vi.advanceTimersByTimeAsync(12_000)
    expect(await screen.findByText(/Chưa có bản ghi cho phiên này/)).toBeTruthy()
    expect(api.getRecording).toHaveBeenCalledTimes(6)
    expect(screen.queryByText(/Không tìm thấy dữ liệu/)).toBeNull()
  })

  it('lỗi khác 404 không thử lại, báo qua ProblemAlert', async () => {
    api.getRecording.mockRejectedValue({ status: 403, code: 'FORBIDDEN' })
    renderPlayer()
    expect(await screen.findByRole('alert')).toBeTruthy()
    expect(api.getRecording).toHaveBeenCalledTimes(1)
  })
})
