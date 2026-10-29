import { afterEach, describe, expect, it } from 'vitest'
import {
  CAPABILITY_ASSETS_UPLOAD,
  CAPABILITY_AUTH_SESSION,
  LEGACY_PROFILE,
  fetchHealth,
  hasCapability,
  isPublicProfile,
  parseHealth,
  setProfile,
  usesSessionAuth,
} from './health'
import { ClientError, ServerError, describeError, ui } from './text'

afterEach(() => setProfile(LEGACY_PROFILE))

describe('parseHealth', () => {
  it('reads a health document without capabilities as the inherited BTC profile', () => {
    expect(parseHealth({ status: 'ok', port: 8082, clients: 2 })).toEqual({ profile: LEGACY_PROFILE, authenticated: false })
  })

  it('reads the capability list of a public host', () => {
    const health = parseHealth({ status: 'ok', api: 1, authenticated: true, capabilities: ['auth.session', 'assets.upload'] })
    expect(health?.authenticated).toBe(true)
    expect(health?.profile).toEqual({ kind: 'public', capabilities: new Set(['auth.session', 'assets.upload']) })
  })

  it('treats a malformed capability field as a public host with nothing enabled (fail-closed)', () => {
    expect(parseHealth({ capabilities: 'auth.session' })?.profile).toEqual({ kind: 'public', capabilities: new Set() })
  })

  it('refuses a document that is not an object', () => {
    expect(parseHealth('ok')).toBeNull()
  })
})

describe('fetchHealth', () => {
  it('is null when the server cannot be reached or answers an error', async () => {
    expect(await fetchHealth((() => Promise.reject(new Error('down'))) as typeof fetch)).toBeNull()
    expect(await fetchHealth((() => Promise.resolve(new Response('{}', { status: 502 }))) as typeof fetch)).toBeNull()
  })
})

describe('profile predicates', () => {
  it('keeps every feature on for the inherited profile', () => {
    expect(isPublicProfile()).toBe(false)
    expect(hasCapability(CAPABILITY_ASSETS_UPLOAD)).toBe(true)
    expect(usesSessionAuth()).toBe(false)
  })

  it('turns off a capability the public host did not list', () => {
    setProfile({ kind: 'public', capabilities: new Set([CAPABILITY_AUTH_SESSION]) })
    expect(usesSessionAuth()).toBe(true)
    expect(hasCapability(CAPABILITY_ASSETS_UPLOAD)).toBe(false)
    expect(hasCapability('something.unknown')).toBe(false)
  })
})

describe('texts by profile', () => {
  it('speaks French for the inherited profile and English for the public one', () => {
    expect(ui('Publier', 'Publish')).toBe('Publier')
    setProfile({ kind: 'public', capabilities: new Set() })
    expect(ui('Publier', 'Publish')).toBe('Publish')
  })

  it('shows the server sentence as is for the inherited profile', () => {
    expect(describeError(new ServerError('Menu introuvable'))).toBe('Menu introuvable')
  })

  it('maps a stable error code to a text on the public profile, never showing an unknown detail', () => {
    setProfile({ kind: 'public', capabilities: new Set() })
    expect(describeError(new ServerError('busy'))).toMatch(/busy/i)
    expect(describeError(new ServerError('conflict'))).toMatch(/another editor/i)
    expect(describeError(new ServerError('java.lang.NullPointerException at X'))).toBe('The server could not complete the request.')
    expect(describeError(new ClientError('Not connected to the editor server'))).toBe('Not connected to the editor server')
  })
})
