import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { StrictMode, useEffect, useState } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '../i18n/i18n'
import { currentPath, safeReturnTo, sessionEnded, temporary } from './session'

const auth = vi.hoisted(() => ({
  state: {} as Record<string, unknown>,
  removeUser: vi.fn(async () => {}),
  signinRedirect: vi.fn(async () => {}),
  signinSilent: vi.fn(async () => null),
}))
vi.mock('react-oidc-context', () => ({
  hasAuthParams: () => false,
  useAuth: () => ({ ...auth.state, removeUser: auth.removeUser, signinRedirect: auth.signinRedirect, signinSilent: auth.signinSilent }),
}))
const { AuthGate, RENEW_RETRY_MS } = await import('./AuthGate')
const i18n = initI18n('vi')

const renewError = (inner: unknown) => Object.assign(new Error('renew'), { source: 'renewSilent', innerError: inner })

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  window.history.replaceState({}, '', '/admin/cluster?tab=sandbox')
})
afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.clearAllMocks()
})

describe('AuthGate', () => {
  it('phiên Keycloak hết hạn (invalid_grant): bỏ phiên cũ, đăng nhập lại đúng một lần kể cả StrictMode, quay về trang đang xem', async () => {
    auth.state = { isAuthenticated: true, isLoading: false, error: renewError({ error: 'invalid_grant' }) }
    render(<StrictMode><AuthGate><p>nội dung</p></AuthGate></StrictMode>)
    expect(screen.getByText(/Phiên đăng nhập đã hết hạn/)).toBeTruthy()
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(1))
    expect(auth.signinRedirect).toHaveBeenCalledWith({ ui_locales: 'vi', state: { returnTo: '/admin/cluster?tab=sandbox' } })
    expect(auth.removeUser).toHaveBeenCalledTimes(1)
    expect(screen.queryByText('nội dung')).toBeNull()
    // Quay lại bằng Back (bfcache): vẫn có nút để đăng nhập lại.
    fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập lại' }))
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(2))
  })

  it('gia hạn lỗi vì mạng: giữ nguyên trang, báo ở dải trên, tự thử gia hạn lại, không chuyển hướng', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    auth.state = { isAuthenticated: true, isLoading: false, error: renewError(new TypeError('Failed to fetch')) }
    render(<AuthGate><p>nội dung</p></AuthGate>)
    expect(screen.getByText('nội dung')).toBeTruthy()
    expect(screen.getByRole('status').textContent).toContain('Không gia hạn được phiên đăng nhập')
    await act(async () => { await vi.advanceTimersByTimeAsync(RENEW_RETRY_MS[0]! + 100) })
    expect(auth.signinSilent).toHaveBeenCalledTimes(1)
    expect(auth.signinRedirect).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập lại' }))
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(1))
  })

  it('lỗi đăng nhập khác: không tự chuyển hướng; nút đăng nhập lại chạy được nhiều lần', async () => {
    auth.state = { isAuthenticated: false, isLoading: false, error: Object.assign(new Error('Failed to fetch'), { source: 'signinRedirect' }) }
    const { rerender } = render(<AuthGate><p>nội dung</p></AuthGate>)
    expect(screen.getByRole('alert').textContent).toContain('Không đăng nhập được')
    await new Promise((r) => setTimeout(r, 10))
    expect(auth.signinRedirect).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập lại' }))
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(1))
    auth.state = { ...auth.state, error: Object.assign(new Error('Failed to fetch again'), { source: 'signinRedirect' }) }
    rerender(<AuthGate><p>nội dung</p></AuthGate>)
    fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập lại' }))
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(2))
  })

  it('chưa đăng nhập: chuyển tới trang đăng nhập; đã đăng nhập: hiện nội dung', async () => {
    auth.state = { isAuthenticated: false, isLoading: false }
    const { unmount } = render(<AuthGate><p>nội dung</p></AuthGate>)
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalled())
    unmount()
    auth.state = { isAuthenticated: true, isLoading: false, user: { profile: {} } }
    render(<AuthGate><p>nội dung</p></AuthGate>)
    expect(screen.getByText('nội dung')).toBeTruthy()
  })

  it('phân loại lỗi và đường quay về an toàn', () => {
    expect(sessionEnded(renewError({ error: 'login_required' }))).toBe(true)
    expect(sessionEnded(renewError({ error: 'server_error' }))).toBe(false)
    expect(sessionEnded(renewError(new TypeError('x')))).toBe(false)
    expect(safeReturnTo({ returnTo: '/admin/settings' })).toBe('/admin/settings')
    expect(safeReturnTo({ returnTo: '//evil.example/x' })).toBe('/')
    expect(safeReturnTo({ returnTo: '/\\evil.example' })).toBe('/')
    expect(safeReturnTo({ returnTo: '/admin/cluster?tab=x' }, 'https://crucible.local')).toBe('/admin/cluster?tab=x')
    expect(temporary(renewError(new TypeError('x')))).toBe(true)
    expect(temporary(renewError({ error: 'temporarily_unavailable' }))).toBe(true)
    expect(temporary(renewError({ error: 'invalid_client' }))).toBe(false)
    expect(safeReturnTo({ returnTo: 'https://evil.example' })).toBe('/')
    expect(safeReturnTo(undefined)).toBe('/')
  })

  it('lần thử lại cũng lỗi mạng (source signinSilent): vẫn giữ trang, thử tiếp với thời gian chờ tăng, có giới hạn', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    auth.state = { isAuthenticated: true, isLoading: false, error: renewError(new TypeError('Failed to fetch')) }
    const { rerender } = render(<AuthGate><p>nội dung</p></AuthGate>)
    let n = 0
    for (const delay of RENEW_RETRY_MS) {
      await act(async () => { await vi.advanceTimersByTimeAsync(delay + 100) })
      expect(auth.signinSilent).toHaveBeenCalledTimes(++n)
      auth.state = { ...auth.state, error: Object.assign(new Error('retry ' + n), { source: 'signinSilent', innerError: new TypeError('x') }) }
      rerender(<AuthGate><p>nội dung</p></AuthGate>)
      expect(screen.getByText('nội dung')).toBeTruthy()
    }
    await act(async () => { await vi.advanceTimersByTimeAsync(120_000) })
    expect(auth.signinSilent).toHaveBeenCalledTimes(RENEW_RETRY_MS.length)
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('lần thử lại trả invalid_grant (source signinSilent): đăng nhập lại', async () => {
    auth.state = { isAuthenticated: true, isLoading: false, error: Object.assign(new Error('x'), { source: 'signinSilent', innerError: { error: 'invalid_grant' } }) }
    render(<AuthGate><p>nội dung</p></AuthGate>)
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(1))
  })

  it('lỗi OAuth khác khi gia hạn (invalid_client): khung lỗi, không thử lại', async () => {
    auth.state = { isAuthenticated: true, isLoading: false, error: renewError({ error: 'invalid_client' }) }
    render(<AuthGate><p>nội dung</p></AuthGate>)
    expect(screen.getByRole('alert')).toBeTruthy()
  })

  it('dải cảnh báo hiện rồi ẩn không gắn lại trang: trạng thái của trang (terminal, bản nháp) còn nguyên', async () => {
    let mounts = 0
    function Stateful() {
      const [n, setN] = useState(0)
      useEffect(() => { mounts++ }, [])
      return <button onClick={() => setN(n + 1)}>đếm {n}</button>
    }
    auth.state = { isAuthenticated: true, isLoading: false }
    const { rerender } = render(<AuthGate><Stateful /></AuthGate>)
    fireEvent.click(screen.getByRole('button', { name: 'đếm 0' }))
    auth.state = { ...auth.state, error: renewError(new TypeError('Failed to fetch')) }
    rerender(<AuthGate><Stateful /></AuthGate>)
    expect(screen.getByRole('status')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'đếm 1' })).toBeTruthy()
    auth.state = { isAuthenticated: true, isLoading: false }
    rerender(<AuthGate><Stateful /></AuthGate>)
    expect(screen.queryByRole('status')).toBeNull()
    expect(screen.getByRole('button', { name: 'đếm 1' })).toBeTruthy()
    expect(mounts).toBe(1)
  })

  it('gia hạn thành công thì đếm lượt thử lại từ đầu', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const failing = () => ({ isAuthenticated: true, isLoading: false, error: renewError(new TypeError('x' + Math.random())) })
    auth.state = failing()
    const { rerender } = render(<AuthGate><p>nội dung</p></AuthGate>)
    await act(async () => { await vi.advanceTimersByTimeAsync(RENEW_RETRY_MS[0]! + 100) })
    auth.state = failing(); rerender(<AuthGate><p>nội dung</p></AuthGate>)
    await act(async () => { await vi.advanceTimersByTimeAsync(RENEW_RETRY_MS[1]! + 100) })
    expect(auth.signinSilent).toHaveBeenCalledTimes(2)
    auth.state = { isAuthenticated: true, isLoading: false } // USER_LOADED xóa lỗi
    rerender(<AuthGate><p>nội dung</p></AuthGate>)
    auth.state = failing(); rerender(<AuthGate><p>nội dung</p></AuthGate>)
    // Lượt mới bắt đầu lại từ 15 giây, không phải 60 giây.
    await act(async () => { await vi.advanceTimersByTimeAsync(RENEW_RETRY_MS[0]! + 100) })
    expect(auth.signinSilent).toHaveBeenCalledTimes(3)
  })

  it('đường quay về bỏ tham số callback đăng nhập', () => {
    window.history.replaceState({}, '', '/?code=old&state=old&session_state=s&iss=x')
    expect(currentPath()).toBe('/')
    window.history.replaceState({}, '', '/admin/cluster?tab=sandbox&code=old')
    expect(currentPath()).toBe('/admin/cluster?tab=sandbox')
  })
})
