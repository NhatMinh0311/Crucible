import { useState } from 'react'
import { createBrowserRouter, type RouteObject, RouterProvider } from 'react-router'
import { contentRoutes } from '@/modules/content/routes'
import { learningRoutes } from '@/modules/learning/routes'
import { runtimeRoutes } from '@/modules/runtime/routes'
import { RoleGate } from './auth/RoleGate'
import { settingsRoutes } from './settings/routes'
import { AppShell } from './layout/AppShell'
import { ErrorPage } from './pages/ErrorPage'
import { Home } from './pages/Home'

export const routes: RouteObject[] = [
  {
    path: '/',
    element: <AppShell />,
    errorElement: <ErrorPage />,
    children: [
      {
        // Route không có đường dẫn: lỗi và chặn theo vai trò hiển thị bên trong khung, menu vẫn dùng được.
        element: <RoleGate />,
        errorElement: <ErrorPage />,
        children: [
          { index: true, element: <Home /> },
          ...learningRoutes,
          ...contentRoutes,
          ...runtimeRoutes,
          ...settingsRoutes,
          { path: '*', element: <ErrorPage kind="notFound" /> },
        ],
      },
    ],
  },
]

/**
 * Router tạo khi gắn component, tức sau khi AuthGate đã xử lý callback đăng nhập và `onSigninCallback` đã đổi địa chỉ về
 * trang cần quay lại. Tạo lúc nạp module thì router giữ địa chỉ callback `/?code=…` (review PR #100).
 */
export function AppRouter() {
  const [router] = useState(() => createBrowserRouter(routes))
  return <RouterProvider router={router} />
}
