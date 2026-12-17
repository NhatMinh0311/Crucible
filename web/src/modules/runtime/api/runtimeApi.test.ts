import { afterEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import { problemMessage } from '@/shell/i18n/problem'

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
    const err = await api.getLabStatus().catch((e: unknown) => e)
    expect(err).toEqual({})
    const i18n = initI18n('vi')
    await i18n.changeLanguage('vi')
    expect(problemMessage(i18n, err as object, 'runtime')).toMatch(/^Không kết nối được/)
  })
})
