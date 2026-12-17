import { afterEach, describe, expect, it, vi } from 'vitest'

const runtime = vi.hoisted(() => ({ GET: vi.fn(), PUT: vi.fn() }))
const content = vi.hoisted(() => ({ GET: vi.fn(), PUT: vi.fn() }))
vi.mock('../api/client', () => ({ runtimeApi: runtime, contentApi: content }))
const api = await import('./settingsApi')

afterEach(() => vi.clearAllMocks())

describe('client tham số (spec 016 FR-006, FR-008)', () => {
  it('sửa tham số gọi PUT của module sở hữu', async () => {
    content.PUT.mockResolvedValue({ data: { key: 'answer.defaultMaxTries', value: 4 } })
    await api.updateSetting('content', 'answer.defaultMaxTries', 4)
    expect(content.PUT).toHaveBeenCalledWith('/v1/settings/{key}', { params: { path: { key: 'answer.defaultMaxTries' } }, body: { value: 4 } })
    expect(runtime.PUT).not.toHaveBeenCalled()
  })

  it('501 giữ status; M3 chưa có API coi như 501; mất kết nối ném đối tượng rỗng', async () => {
    content.GET.mockResolvedValue({ error: { code: 'NOT_IMPLEMENTED' }, response: { status: 501 } })
    await expect(api.listSettings('content')).rejects.toMatchObject({ status: 501 })
    await expect(api.listSettings('learning')).rejects.toMatchObject({ status: 501 })
    runtime.GET.mockRejectedValue(new TypeError('Failed to fetch'))
    await expect(api.listSettings('runtime')).rejects.toEqual({})
  })
})
