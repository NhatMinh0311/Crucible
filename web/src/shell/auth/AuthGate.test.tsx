import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '../i18n/i18n'

const auth = vi.hoisted(() => ({
  state: {} as Record<string, unknown>,
  removeUser: vi.fn(async () => {}),
  signinRedirect: vi.fn(async () => {}),
}))
vi.mock('react-oidc-context', () => ({
  hasAuthParams: () => false,
  useAuth: () => ({ ...auth.state, removeUser: auth.removeUser, signinRedirect: auth.signinRedirect }),
}))
const { AuthGate } = await import('./AuthGate')
const i18n = initI18n('vi')

beforeEach(async () => {
  await i18n.changeLanguage('vi')
})
afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

describe('AuthGate', () => {
  it('phiên Keycloak hết hạn (gia hạn bị từ chối): bỏ phiên cũ, chuyển tới trang đăng nhập một lần, không hiện trang lỗi', async () => {
    auth.state = { isAuthenticated: true, isLoading: false, error: Object.assign(new Error('Token is not active'), { source: 'renewSilent' }) }
    const { rerender } = render(<AuthGate><p>nội dung</p></AuthGate>)
    expect(screen.getByText(/Phiên đăng nhập đã hết hạn/)).toBeTruthy()
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledWith({ ui_locales: 'vi' }))
    expect(auth.removeUser).toHaveBeenCalledTimes(1)
    rerender(<AuthGate><p>nội dung</p></AuthGate>)
    await new Promise((r) => setTimeout(r, 10))
    expect(auth.signinRedirect).toHaveBeenCalledTimes(1)
    expect(screen.queryByText('Token is not active')).toBeNull()
  })

  it('lỗi đăng nhập khác: không tự chuyển hướng (tránh lặp), có nút đăng nhập lại', async () => {
    auth.state = { isAuthenticated: false, isLoading: false, error: Object.assign(new Error('No matching state found'), { source: 'signinCallback' }) }
    render(<AuthGate><p>nội dung</p></AuthGate>)
    expect(screen.getByRole('alert').textContent).toContain('Không đăng nhập được')
    await new Promise((r) => setTimeout(r, 10))
    expect(auth.signinRedirect).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập lại' }))
    await waitFor(() => expect(auth.signinRedirect).toHaveBeenCalledTimes(1))
    expect(auth.removeUser).toHaveBeenCalled()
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
})
