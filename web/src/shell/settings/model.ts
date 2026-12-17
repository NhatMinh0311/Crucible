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

export function validateValue(s: Setting, input: string): ValueError | null {
  const text = input.trim().replace(',', '.')
  if (text === '') return 'required'
  const v = Number(text)
  if (!Number.isFinite(v)) return 'required'
  if (s.unit !== 'RATIO' && !Number.isInteger(v)) return 'integer'
  if (v < s.minimum || v > s.maximum) return 'range'
  return null
}

export const parseValue = (input: string) => Number(input.trim().replace(',', '.'))

/** Các thay đổi hợp lệ, khác giá trị hiện hành, theo thứ tự hiển thị. */
export function pendingChanges(settings: Setting[], drafts: Record<string, string>) {
  return settings
    .filter((s) => drafts[s.key] !== undefined && validateValue(s, drafts[s.key]!) === null && parseValue(drafts[s.key]!) !== s.value)
    .map((s) => ({ setting: s, value: parseValue(drafts[s.key]!) }))
}
