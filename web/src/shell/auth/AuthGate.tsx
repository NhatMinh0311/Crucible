import { RefreshCw } from 'lucide-react'
import { type ReactNode, useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { hasAuthParams, useAuth } from 'react-oidc-context'
import { isLanguage } from '../i18n/i18n'
import { storeLanguage } from '../i18n/language'
import { Button } from '../ui/button'
import { Card, CardTitle } from '../ui/card'
import { currentPath, renewError, sessionEnded, temporary } from './session'

/** Thời gian chờ trước mỗi lần thử gia hạn lại khi lỗi tạm thời (mạng, Keycloak tạm lỗi); hết lượt thì chờ người dùng. */
export const RENEW_RETRY_MS = [15_000, 30_000, 60_000]

/**
 * Chuyển tới trang đăng nhập Keycloak khi chưa đăng nhập; trang đăng nhập hiển thị theo ngôn ngữ đang chọn (W1).
 * Sau khi đăng nhập, ngôn ngữ theo claim `locale` của tài khoản nếu có (AC-P2.2); quay về trang đang xem.
 * Gia hạn token lỗi: phiên ở Keycloak đã hết (invalid_grant…) thì đăng nhập lại; lỗi mạng thì giữ trang, báo và thử lại.
 */
export function AuthGate({ children }: { children: ReactNode }) {
  const auth = useAuth()
  const { t, i18n } = useTranslation()
  const autoRelogged = useRef(false)
  const retries = useRef(0)

  const signIn = () => auth.signinRedirect({ ui_locales: i18n.language, state: { returnTo: currentPath() } })
  // Nút đăng nhập lại: luôn chạy, kể cả sau một lần chuyển hướng lỗi (review PR #100).
  const relogin = () => void auth.removeUser().then(signIn)

  useEffect(() => {
    if (!hasAuthParams() && !auth.isAuthenticated && !auth.activeNavigator && !auth.isLoading && !auth.error) {
      void auth.signinRedirect({ ui_locales: i18n.language, state: { returnTo: currentPath() } })
    }
  }, [auth, i18n])

  const renewFailed = renewError(auth.error)
  const expired = renewFailed && sessionEnded(auth.error)
  useEffect(() => {
    // Tự đăng nhập lại đúng một lần cho mỗi lần tải trang (StrictMode gắn effect hai lần).
    if (!expired || autoRelogged.current) return
    autoRelogged.current = true
    relogin()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [expired])

  const transient = renewFailed && !expired && temporary(auth.error)
  useEffect(() => {
    if (!auth.error) retries.current = 0 // gia hạn thành công (USER_LOADED xóa lỗi): đếm lại từ đầu
  }, [auth.error])
  useEffect(() => {
    if (!transient || retries.current >= RENEW_RETRY_MS.length) return
    // Lỗi của lần thử lại mang source signinSilent, vẫn được xử lý ở đây (review PR #100).
    const timer = setTimeout(() => {
      retries.current++
      void auth.signinSilent().catch(() => undefined)
    }, RENEW_RETRY_MS[retries.current])
    return () => clearTimeout(timer)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [transient, auth.error])

  const claim = auth.user?.profile.locale
  useEffect(() => {
    if (isLanguage(claim) && claim !== i18n.language) {
      storeLanguage(claim)
      void i18n.changeLanguage(claim)
    }
  }, [claim, i18n])

  if (expired)
    // Nút phòng khi trang được khôi phục từ bộ nhớ đệm (bấm Back sau khi đã chuyển tới Keycloak) và không tự chuyển lại.
    return (
      <div className="space-y-3 p-8">
        <p className="text-muted-foreground">{t('auth.expired')}</p>
        <Button onClick={relogin}>{t('auth.signInAgain')}</Button>
      </div>
    )
  const band =
    transient && auth.isAuthenticated ? (
      <div role="status" className="grid grid-cols-[2.25rem_minmax(0,1fr)_auto] items-center border-b border-signal bg-surface text-sm">
        <div className="flex h-full items-center justify-center bg-signal text-signal-foreground">
          <RefreshCw className="size-4" aria-hidden />
        </div>
        <span className="px-3 py-2">{t('auth.renewFailed')}</span>
        <Button size="sm" variant="outline" className="mr-2" onClick={relogin}>{t('auth.signInAgain')}</Button>
      </div>
    ) : null
  if (auth.error && !band)
    // Lỗi khác (callback đăng nhập lỗi, Keycloak không phản hồi): không tự chuyển hướng để tránh lặp, cho người dùng bấm.
    return (
      <div className="flex min-h-svh items-center justify-center p-4">
        <Card role="alert" className="w-full max-w-md space-y-3">
          <CardTitle>{t('auth.errorTitle')}</CardTitle>
          <p className="text-sm">{t('auth.errorBody')}</p>
          <p className="label-mono text-xs text-muted-foreground">{auth.error.message}</p>
          <Button onClick={relogin}>{t('auth.signInAgain')}</Button>
        </Card>
      </div>
    )
  if (!auth.isAuthenticated) return <p className="p-8 text-muted-foreground">{t('auth.redirecting')}</p>
  // children luôn ở vị trí thứ hai: dải cảnh báo hiện hay ẩn không làm gắn lại trang (terminal, bản nháp) (review PR #100).
  return (
    <>
      {band}
      {children}
    </>
  )
}
