import { afterEach, describe, expect, it } from 'vitest'
import { LEGACY_PROFILE, setProfile } from '../net/health'
import { isHiddenCase, isItemVarShape } from './itemChoice'

afterEach(() => setProfile(LEGACY_PROFILE))

const shapeWith = (...cases: string[]) => ({ kind: 'algebraic', cases: Object.fromEntries(cases.map((name) => [name, {}])) })

describe('btc_item in the public profile', () => {
  it('is required for the item picker on the inherited profile', () => {
    expect(isItemVarShape(shapeWith('custom_item', 'serialized_item'))).toBe(false)
    expect(isItemVarShape(shapeWith('custom_item', 'btc_item'))).toBe(true)
    expect(isHiddenCase('btc_item')).toBe(false)
  })

  it('is not required, and never offered, on the public profile', () => {
    setProfile({ kind: 'public', capabilities: new Set() })
    expect(isItemVarShape(shapeWith('custom_item', 'serialized_item'))).toBe(true)
    expect(isHiddenCase('btc_item')).toBe(true)
    expect(isHiddenCase('custom_item')).toBe(false)
  })
})
