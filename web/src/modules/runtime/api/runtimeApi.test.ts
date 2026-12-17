import { afterEach, describe, expect, it, vi } from 'vitest'

const client = vi.hoisted(() => ({ POST: vi.fn(), GET: vi.fn(), PATCH: vi.fn(), DELETE: vi.fn() }))
vi.mock('@/shell/api/client', () => ({ runtimeApi: client }))
const api = await import('./runtimeApi')

afterEach(() => vi.clearAllMocks())

describe('client runtime-api của SCR-40', () => {
  it('FR-012 kết thúc phiên với lý do ADMIN', async () => {
    client.POST.mockResolvedValue({ data: { id: 's1' } })
    await api.terminateSession('s1')
    expect(client.POST).toHaveBeenCalledWith('/v1/sessions/{sessionId}/terminate', { params: { path: { sessionId: 's1' } }, body: { reason: 'ADMIN' } })
  })

  it('lỗi API ném nguyên Problem; không có phản hồi ném đối tượng rỗng (errors.network)', async () => {
    client.GET.mockResolvedValueOnce({ error: { code: 'FORBIDDEN', status: 403 } })
    await expect(api.getLabStatus()).rejects.toEqual({ code: 'FORBIDDEN', status: 403 })
    client.GET.mockRejectedValueOnce(new TypeError('Failed to fetch'))
    await expect(api.getLabStatus()).rejects.toEqual({})
  })
})
