import { WebStorageStateStore } from 'oidc-client-ts'
import type { AuthProviderProps } from 'react-oidc-context'
import { safeReturnTo } from './session'

// Môi trường chuẩn: Keycloak cùng tên miền với giao diện, sau reverse proxy tại /auth (CR-DOC-04 mục 3.3), nên một image
// dùng được cho mọi tên miền. Khi phát triển, web/.env.development trỏ tới Keycloak của dev/compose.yaml.
export const OIDC_AUTHORITY: string =
  import.meta.env.VITE_OIDC_AUTHORITY ?? `${window.location.origin}/auth/realms/crucible`
export const OIDC_CLIENT_ID: string = import.meta.env.VITE_OIDC_CLIENT_ID ?? 'crucible-web'

/** Đăng nhập bằng Authorization Code + PKCE với Keycloak (ADR-0004). */
export const oidcConfig: AuthProviderProps = {
  authority: OIDC_AUTHORITY,
  client_id: OIDC_CLIENT_ID,
  redirect_uri: `${window.location.origin}/`,
  post_logout_redirect_uri: `${window.location.origin}/`,
  scope: 'openid profile email',
  userStore: new WebStorageStateStore({ store: window.sessionStorage }),
  automaticSilentRenew: true,
  // Bỏ tham số code, state trên thanh địa chỉ; quay về trang đang xem trước khi đăng nhập.
  onSigninCallback: (user) => {
    window.history.replaceState({}, document.title, safeReturnTo(user?.state))
  },
}
