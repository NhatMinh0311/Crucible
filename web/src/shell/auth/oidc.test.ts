import type { User } from 'oidc-client-ts'
import { describe, expect, it } from 'vitest'
import { oidcConfig } from './oidc'

describe('onSigninCallback', () => {
  it('bỏ code, state khỏi địa chỉ và quay về trang trong state.returnTo; returnTo lạ thì về /', async () => {
    window.history.replaceState({}, '', '/?code=abc&state=xyz')
    await oidcConfig.onSigninCallback?.({ state: { returnTo: '/admin/cluster?tab=sandbox' } } as unknown as User)
    expect(window.location.pathname + window.location.search).toBe('/admin/cluster?tab=sandbox')
    window.history.replaceState({}, '', '/?code=abc&state=xyz')
    await oidcConfig.onSigninCallback?.({ state: { returnTo: '//evil.example' } } as unknown as User)
    expect(window.location.pathname + window.location.search).toBe('/')
  })
})
