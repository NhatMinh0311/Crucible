// Ô nhập ngày giờ của SCR-40 hiểu theo giờ Việt Nam (UTC+7, không đổi giờ mùa hè), khớp TIME_ZONE của giao diện.

const OFFSET_MS = 7 * 3600_000

/** Giá trị `datetime-local` (YYYY-MM-DDTHH:mm) theo giờ Việt Nam → Date. */
export function fromVnInput(value: string): Date {
  return new Date(`${value}:00+07:00`)
}

/** Date → giá trị `datetime-local` theo giờ Việt Nam. */
export function toVnInput(d: Date): string {
  return new Date(d.getTime() + OFFSET_MS).toISOString().slice(0, 16)
}

/** Đầu tuần (thứ Hai 00:00 giờ Việt Nam) chứa `d`. */
export function vnWeekStart(d: Date): Date {
  const local = new Date(d.getTime() + OFFSET_MS)
  const day = (local.getUTCDay() + 6) % 7
  const start = Date.UTC(local.getUTCFullYear(), local.getUTCMonth(), local.getUTCDate() - day)
  return new Date(start - OFFSET_MS)
}
