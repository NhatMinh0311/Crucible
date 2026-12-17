import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '../i18n/i18n'
import { AppRouter, routes } from '../router'

let roles: string[] = []
vi.mock('react-oidc-context', () => ({
  useAuth: () => ({
    user: { access_token: `h.${btoa(JSON.stringify({ realm_access: { roles } }))}.s`, profile: { name: 'Người Dùng' } },
    signinSilent: vi.fn(),
    signoutRedirect: vi.fn(),
  }),
}))

const i18n = initI18n('vi')
// Route tải lười (xterm.js) có thể mất hơn 1 giây khi cả bộ kiểm thử chạy song song.
const LAZY = { timeout: 5000 }
const open = (path: string) =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />
    </QueryClientProvider>,
  )

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener() {}, removeEventListener() {} }))
})
afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('chặn route theo vai trò khai báo trên route (W8)', () => {
  it('sinh viên gõ thẳng /admin/cluster: trang không có quyền trong khung, có nút về trang chủ', async () => {
    roles = ['STUDENT']
    open('/admin/cluster')
    // Route tải lười: khung và thông báo hiện sau khi tải xong mô-đun của route.
    expect(await screen.findByText('Tài khoản không có quyền truy cập trang này.', undefined, LAZY)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Về trang chủ' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Lớp học' })).toBeTruthy()
  })

  it('quản trị vào được /admin/cluster', async () => {
    roles = ['ADMIN']
    open('/admin/cluster')
    expect(screen.queryByText('Tài khoản không có quyền truy cập trang này.')).toBeNull()
    expect(await screen.findByRole('heading', { name: 'Sức chứa và phiên' }, LAZY)).toBeTruthy()
  })

  it('sinh viên không vào thư viện bài lab; giảng viên vào được', () => {
    roles = ['STUDENT']
    open('/labs')
    expect(screen.getByText('Tài khoản không có quyền truy cập trang này.')).toBeTruthy()
    cleanup()
    roles = ['INSTRUCTOR']
    open('/labs')
    expect(screen.getByText(/SCR-23/)).toBeTruthy()
  })

  it('route không khai báo vai trò thì ai cũng vào được', () => {
    roles = ['ADMIN']
    open('/notifications')
    expect(screen.getByText(/SCR-02/)).toBeTruthy()
  })

  it('quản trị viên vào trang chủ thì chuyển tới SCR-40', async () => {
    roles = ['ADMIN']
    open('/')
    expect(await screen.findByRole('heading', { name: 'Sức chứa và phiên' }, LAZY)).toBeTruthy()
  })

  it('router tạo khi gắn nên đọc địa chỉ đã đổi sau callback đăng nhập (quay về trang đang xem)', async () => {
    roles = ['ADMIN']
    window.history.replaceState({}, '', '/admin/settings')
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <AppRouter />
      </QueryClientProvider>,
    )
    expect(await screen.findByRole('heading', { name: 'Tham số hệ thống' }, LAZY)).toBeTruthy()
    window.history.replaceState({}, '', '/')
  })
})
