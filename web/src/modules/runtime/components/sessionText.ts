import type { TFunction } from 'i18next'

/** Mã người dùng rút gọn; phiên của chính quản trị viên ghi "Bạn" (M1 không lưu tên người dùng). */
export function ownerLabel(ownerUserId: string, me: string | undefined, t: TFunction<'runtime'>) {
  return ownerUserId === me ? t('table.you') : ownerUserId.slice(0, 8)
}

/** Thời gian còn lại dạng phút:giây, hoặc undefined khi không có hạn. */
export function timeLeft(until: string | undefined, now: number = Date.now()) {
  if (!until) return undefined
  const s = Math.max(0, Math.floor((new Date(until).getTime() - now) / 1000))
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

/** Thời gian đã trôi qua kể từ `since`, dạng phút:giây. */
export function elapsed(since: string, now: number = Date.now()) {
  const s = Math.max(0, Math.floor((now - new Date(since).getTime()) / 1000))
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}
