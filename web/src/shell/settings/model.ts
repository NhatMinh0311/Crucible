import type { Setting, SettingsModule } from './settingsApi'

/** Nhóm tham số trên SCR-42 (spec 016 FR-002, CR-DOC-11 mục 7.6); `prefixes` là tiền tố khóa của module sở hữu. */
export type GroupId = 'exam' | 'sessions' | 'cpuAbuse' | 'quota' | 'recording' | 'authoring'
export type Group = { id: GroupId; module: SettingsModule; prefixes: string[] }

export const GROUPS: Group[] = [
  { id: 'exam', module: 'learning', prefixes: ['exam.', 'regrade.'] },
  { id: 'sessions', module: 'runtime', prefixes: ['queue.', 'reservation.'] },
  { id: 'cpuAbuse', module: 'runtime', prefixes: ['cpuAbuse.'] },
  { id: 'quota', module: 'runtime', prefixes: ['quota.'] },
  { id: 'recording', module: 'runtime', prefixes: ['recording.'] },
  { id: 'authoring', module: 'content', prefixes: ['grading.', 'publish.', 'answer.', 'choice.'] },
]

export const inGroup = (g: Group, s: Setting) => g.prefixes.some((p) => s.key.startsWith(p))

/** Lỗi của giá trị đang nhập (spec 016 FR-004, AC-P1.2): rỗng, không phải số, không nguyên, ngoài khoảng. */
export type ValueError = 'required' | 'integer' | 'range'

// Chỉ chữ số, một dấu thập phân (chấm hoặc phẩy). Không nhận dấu phân cách nghìn ("6.000"), 0x10, 1e1 (review PR #98).
const DECIMAL = /^\d+(?:[.,]\d+)?$/

export function validateValue(s: Setting, input: string): ValueError | null {
  const text = input.trim()
  if (text === '') return 'required'
  if (s.unit !== 'RATIO') {
    if (!/^\d+$/.test(text)) return 'integer'
  } else if (!DECIMAL.test(text)) return 'required'
  const v = parseValue(text)
  if (v < s.minimum || v > s.maximum) return 'range'
  return null
}

export const parseValue = (input: string) => Number(input.trim().replace(',', '.'))

/** Đơn vị hiển thị: theo khóa khi đơn vị chung không đủ nghĩa (COUNT của số phiên). */
export const unitKey = (s: Setting) => (s.key === 'quota.defaultMaxConcurrentSessions' ? 'SESSIONS' : s.unit)

/** Thứ tự lưu theo thứ tự tab rồi thứ tự trong nhóm (spec 016 quyết định kỹ thuật 2). */
export const groupIndex = (key: string) => GROUPS.findIndex((g) => g.prefixes.some((p) => key.startsWith(p)))

/** Các thay đổi hợp lệ, khác giá trị hiện hành, theo thứ tự hiển thị. */
export function pendingChanges(settings: Setting[], drafts: Record<string, string>) {
  return [...settings]
    .sort((a, b) => groupIndex(a.key) - groupIndex(b.key))
    .filter((s) => drafts[s.key] !== undefined && validateValue(s, drafts[s.key]!) === null && parseValue(drafts[s.key]!) !== s.value)
    .map((s) => ({ setting: s, value: parseValue(drafts[s.key]!) }))
}
