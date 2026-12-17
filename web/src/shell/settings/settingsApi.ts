// Gọi API tham số hệ thống của từng module (CR-DOC-03 mục 3.6). Mọi module dùng chung khuôn dạng /v1/settings.
import { contentApi, runtimeApi } from '../api/client'
import type { ApiProblem } from '../i18n/problem'

export type SettingUnit = 'MINUTES' | 'DAYS' | 'RATIO' | 'COUNT' | 'SLOT_HOURS'

export type Setting = {
  key: string
  value: number
  defaultValue: number
  minimum: number
  maximum: number
  unit: SettingUnit
  description: string
  updatedAt?: string
  updatedBy?: string
}

export type SettingChange = { key: string; oldValue: number; newValue: number; changedAt: string; changedBy: string }

/** Module sở hữu tham số. M3 chưa có API tham số (#46): không gọi, coi như chưa sẵn sàng. */
export type SettingsModule = 'runtime' | 'content' | 'learning'

type Result<T> = { data?: T; error?: unknown; response?: Response }

/** Không có phản hồi: đối tượng rỗng (errors.network). Có phản hồi lỗi: nguyên Problem, kèm status. */
async function call<T>(p: Promise<Result<T>>): Promise<T> {
  let r: Result<T>
  try {
    r = await p
  } catch {
    throw {}
  }
  if (r.error !== undefined || r.data === undefined) {
    const problem = (r.error ?? {}) as ApiProblem
    throw { ...problem, status: problem.status ?? r.response?.status } satisfies ApiProblem
  }
  return r.data
}

// Hai client có kiểu khóa khác nhau (enum SettingKey của từng hợp đồng); màn hình dùng chung kiểu Setting ở trên.
type Untyped = {
  GET: (path: string, init?: object) => Promise<Result<unknown>>
  PUT: (path: string, init?: object) => Promise<Result<unknown>>
}
const clients: Record<Exclude<SettingsModule, 'learning'>, Untyped> = {
  runtime: runtimeApi as unknown as Untyped,
  content: contentApi as unknown as Untyped,
}

/** Module chưa có API tham số trong hợp đồng: lỗi 501 giả lập để giao diện xử lý như module trả NOT_IMPLEMENTED. */
const notAvailable = (): never => {
  throw { status: 501, code: 'NOT_IMPLEMENTED' } satisfies ApiProblem
}

export async function listSettings(module: SettingsModule): Promise<Setting[]> {
  if (module === 'learning') return notAvailable()
  const data = (await call(clients[module].GET('/v1/settings'))) as { items: Setting[] }
  return data.items
}

export async function updateSetting(module: SettingsModule, key: string, value: number): Promise<Setting> {
  if (module === 'learning') return notAvailable()
  return (await call(clients[module].PUT('/v1/settings/{key}', { params: { path: { key } }, body: { value } }))) as Setting
}

export async function listSettingChanges(module: SettingsModule, key: string, page: number, size = 10): Promise<SettingChange[]> {
  if (module === 'learning') return notAvailable()
  const data = (await call(clients[module].GET('/v1/settings/{key}/history', { params: { path: { key }, query: { page, size } } }))) as {
    items: SettingChange[]
  }
  return data.items
}
