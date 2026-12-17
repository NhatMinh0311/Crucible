import { useAuth } from 'react-oidc-context'

/** `sub` của người dùng đang đăng nhập (mã người dùng trong Keycloak). */
export function useMe(): string | undefined {
  return useAuth().user?.profile.sub
}
