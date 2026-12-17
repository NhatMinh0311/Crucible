import { type ReactNode, useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { hasAuthParams, useAuth } from 'react-oidc-context'
import { isLanguage } from '../i18n/i18n'
import { storeLanguage } from '../i18n/language'
import { Button } from '../ui/button'
import { Card, CardTitle } from '../ui/card'

/**
 * Chuyển tới trang đăng nhập Keycloak khi chưa đăng nhập; trang đăng nhập hiển thị theo ngôn ngữ đang chọn (W1).
 * Sau khi đăng nhập, ngôn ngữ theo claim `locale` của tài khoản nếu có (AC-P2.2).
 * Phiên đăng nhập ở Keycloak hết hạn (gia hạn token bị từ chối, "Token is not active"): bỏ phiên cũ, đăng nhập lại.
 */
export function AuthGate({ children }: { children: ReactNode }) {
  const auth = useAuth()
  const { t, i18n } = useTranslation()
  const relogging = useRef(false)

  const relogin = () => {
    if (relogging.current) return
    relogging.current = true
    void auth.removeUser().then(() => auth.signinRedirect({ ui_locales: i18n.language }))
  }

  useEffect(() => {
    if (!hasAuthParams() && !auth.isAuthenticated && !auth.activeNavigator && !auth.isLoading && !auth.error) {
      void auth.signinRedirect({ ui_locales: i18n.language })
    }
  }, [auth, i18n])

  const expired = auth.error?.source === 'renewSilent'
  useEffect(() => {
    if (expired) relogin()
    // relogin chỉ chạy một lần nhờ relogging.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [expired])

  const claim = auth.user?.profile.locale
  useEffect(() => {
    if (isLanguage(claim) && claim !== i18n.language) {
      storeLanguage(claim)
      void i18n.changeLanguage(claim)
    }
  }, [claim, i18n])

  if (expired) return <p className="p-8 text-muted-foreground">{t('auth.expired')}</p>
  if (auth.error)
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
  return <>{children}</>
}
