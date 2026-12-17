// Phân loại lỗi đăng nhập và đường quay về sau khi đăng nhập lại.

/** Mã lỗi OAuth cho biết phiên đăng nhập ở Keycloak đã hết (gia hạn bị từ chối), cần đăng nhập lại. */
const SESSION_ENDED = new Set(['invalid_grant', 'login_required', 'interaction_required'])

/** Mã lỗi OAuth tạm thời của máy chủ đăng nhập: thử lại như mất mạng. */
const TEMPORARY = new Set(['server_error', 'temporarily_unavailable'])

/** Mã lỗi OAuth trong `innerError` (ErrorResponse của oidc-client-ts); không có khi lỗi mạng. */
function oauthCode(error: unknown): string | undefined {
  const inner = (error as { innerError?: unknown } | undefined)?.innerError
  const code = inner && typeof inner === 'object' && 'error' in inner ? (inner as { error: unknown }).error : undefined
  return typeof code === 'string' ? code : undefined
}

/** Lỗi gia hạn: lần tự gia hạn (renewSilent) hoặc lần thử lại của giao diện (signinSilent). */
export const renewError = (error: { source?: string } | undefined) => error?.source === 'renewSilent' || error?.source === 'signinSilent'

/** Phiên ở Keycloak đã hết: cần đăng nhập lại. */
export function sessionEnded(error: unknown): boolean {
  const code = oauthCode(error)
  return code !== undefined && SESSION_ENDED.has(code)
}

/** Lỗi tạm thời (mất mạng, máy chủ đăng nhập tạm lỗi): giữ trang và thử lại. Lỗi OAuth khác không thuộc loại này. */
export function temporary(error: unknown): boolean {
  const code = oauthCode(error)
  return code === undefined || TEMPORARY.has(code)
}

/** Tham số của callback đăng nhập: không đưa vào đường quay về (quay về với code cũ sẽ lỗi callback lần nữa). */
const AUTH_PARAMS = ['code', 'state', 'session_state', 'iss', 'error', 'error_description']

/** Đường dẫn hiện tại để quay về sau khi đăng nhập, bỏ tham số callback. */
export function currentPath(): string {
  const u = new URL(window.location.href)
  for (const p of AUTH_PARAMS) u.searchParams.delete(p)
  return u.pathname + u.search
}

/** Chỉ quay về đường dẫn cùng nguồn (chặn `//khac`, `/\\khac`, URL tuyệt đối). */
export function safeReturnTo(state: unknown, origin: string = window.location.origin): string {
  const p = (state as { returnTo?: unknown } | undefined)?.returnTo
  if (typeof p !== 'string' || !p.startsWith('/') || p.includes('\\')) return '/'
  try {
    const u = new URL(p, origin)
    return u.origin === origin ? u.pathname + u.search : '/'
  } catch {
    return '/'
  }
}
