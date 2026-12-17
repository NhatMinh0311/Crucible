// Phân loại lỗi đăng nhập và đường quay về sau khi đăng nhập lại.

/** Mã lỗi OAuth cho biết phiên đăng nhập ở Keycloak đã hết (gia hạn bị từ chối), cần đăng nhập lại. */
const SESSION_ENDED = new Set(['invalid_grant', 'login_required', 'interaction_required'])

/** Lỗi của react-oidc-context có `innerError` là ErrorResponse của oidc-client-ts mang mã lỗi OAuth. */
export function sessionEnded(error: unknown): boolean {
  const inner = (error as { innerError?: unknown } | undefined)?.innerError
  const code = inner && typeof inner === 'object' && 'error' in inner ? (inner as { error: unknown }).error : undefined
  return typeof code === 'string' && SESSION_ENDED.has(code)
}

/** Đường dẫn hiện tại để quay về sau khi đăng nhập. */
export const currentPath = () => window.location.pathname + window.location.search

/** Chỉ quay về đường dẫn tương đối cùng trang (chặn chuyển hướng mở tới tên miền khác qua `//`). */
export function safeReturnTo(state: unknown): string {
  const p = (state as { returnTo?: unknown } | undefined)?.returnTo
  return typeof p === 'string' && p.startsWith('/') && !p.startsWith('//') ? p : '/'
}
