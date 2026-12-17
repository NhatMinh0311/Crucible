import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { StrictMode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '../i18n/i18n'
import { safeReturnTo, sessionEnded } from './session'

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
  })

  it('gia hạn lỗi vì mạng: giữ nguyên trang, báo ở dải trên, tự thử gia hạn lại, không chuyển hướng', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    auth.state = { isAuthenticated: true, isLoading: false, error: renewError(new TypeError('Failed to fetch')) }
    render(<AuthGate><p>nội dung</p></AuthGate>)
    expect(screen.getByText('nội dung')).toBeTruthy()
    expect(screen.getByRole('status').textContent).toContain('Không gia hạn được phiên đăng nhập')
    await act(async () => { await vi.advanceTimersByTimeAsync(RENEW_RETRY_MS + 100) })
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
    expect(safeReturnTo({ returnTo: 'https://evil.example' })).toBe('/')
    expect(safeReturnTo(undefined)).toBe('/')
  })
})
