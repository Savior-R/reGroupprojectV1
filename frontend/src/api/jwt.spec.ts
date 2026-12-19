import { expect, it } from 'vitest'
import { homeFor, isAdmin, isSystemAdmin, rolesOf } from './jwt'

it('lands system admin on the data dashboard', () => {
  const claims = {
    sub: '00000000-0000-0000-0000-000000000999',
    account_type: 'system_admin' as const,
    roles: ['system_admin' as const],
  }

  expect(isSystemAdmin(claims)).toBe(true)
  expect(isAdmin(claims)).toBe(false)
  expect(rolesOf(claims)).toEqual(['system_admin'])
  expect(homeFor(claims)).toBe('/system/dashboard')
})

it('keeps school admin landing on admin org / setup', () => {
  const withSchool = {
    sub: 'u1',
    account_type: 'admin' as const,
    roles: ['admin' as const],
    school_id: 's1',
  }
  const withoutSchool = { sub: 'u2', account_type: 'admin' as const, roles: ['admin' as const] }

  expect(homeFor(withSchool)).toBe('/admin/org')
  expect(homeFor(withoutSchool)).toBe('/admin/setup')
})
