import { afterEach, describe, expect, it, vi } from 'vitest'
import { uploadFailure } from '../assets/uploadFailure'
import { customAssetId, uploadCustomPng } from './assetUpload'
import { LEGACY_PROFILE, setProfile } from './health'

afterEach(() => setProfile(LEGACY_PROFILE))

const png = (name: string) => Object.assign(new Blob([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], { type: 'image/png' }), { name })

describe('customAssetId', () => {
  it.each([
    ['Wing Icon.png', 'wing_icon'],
    ['logo.PNG', 'logo'],
    ['é-ça!.png', 'a'],
    ['--.png', null],
    ['a'.repeat(80) + '.png', 'a'.repeat(64)],
  ])('%s gives %s', (name, id) => {
    expect(customAssetId(name)).toBe(id)
  })
})

describe('uploadCustomPng', () => {
  it('posts the raw PNG to the id route with the request header, same-origin', async () => {
    const fetchImpl = vi.fn(async () => new Response('{"success":true}', { status: 200 }))
    const file = png('Wing Icon.png')

    expect(await uploadCustomPng(file, fetchImpl as unknown as typeof fetch)).toEqual({ success: true })

    const [url, init] = fetchImpl.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/assets/custom/wing_icon')
    expect(init.method).toBe('POST')
    expect(init.credentials).toBe('same-origin')
    expect(init.headers).toMatchObject({ 'Content-Type': 'image/png', 'X-OmniGUI-Request': '1' })
    expect(init.body).toBe(file)
  })

  it('does not call the server for a file name that gives no id', async () => {
    const fetchImpl = vi.fn()
    expect(await uploadCustomPng(png('---.png'), fetchImpl as unknown as typeof fetch)).toEqual({ success: false, code: 'INVALID_NAME' })
    expect(fetchImpl).not.toHaveBeenCalled()
  })

  it.each([
    [400, '{"success":false,"code":"INVALID_NAME"}', 'INVALID_NAME'],
    [409, '{"success":false,"code":"NAME_COLLISION"}', 'NAME_COLLISION'],
    [413, '{"success":false,"code":"TOO_LARGE"}', 'TOO_LARGE'],
    [415, '{"success":false,"code":"NOT_PNG"}', 'NOT_PNG'],
    [422, '{"success":false,"code":"BAD_DIMENSIONS"}', 'BAD_DIMENSIONS'],
    [408, '{"error":408}', 'TIMEOUT'],
    [401, '{"error":401}', 'UNAUTHORIZED'],
    [503, '{"error":503}', 'UNAVAILABLE'],
    [503, '{"success":false,"code":"ownerOffline"}', 'ownerOffline'],
    [415, '{"success":false,"error":"NOT_PNG"}', 'NOT_PNG'],
    [413, '{"success":false,"error":"Rejected: too big"}', 'TOO_LARGE'],
    [403, '{"error":403}', 'FORBIDDEN'],
  ])('maps HTTP %i to %s', async (status, body, code) => {
    const outcome = await uploadCustomPng(png('a.png'), (async () => new Response(body, { status })) as unknown as typeof fetch)
    expect(outcome).toEqual({ success: false, code })
  })

  it('reports a network failure', async () => {
    const outcome = await uploadCustomPng(png('a.png'), (() => Promise.reject(new Error('down'))) as unknown as typeof fetch)
    expect(outcome).toEqual({ success: false, code: 'NETWORK' })
  })
})

describe('uploadFailure texts', () => {
  it('stays French on the inherited profile', () => {
    expect(uploadFailure({ success: false, code: 'NOT_PNG' }, 'a.png')).toBe('« a.png » n’est pas un PNG valide : import refusé.')
  })

  it('is English on the public profile, also for the codes of the upload route', () => {
    setProfile({ kind: 'public', capabilities: new Set(['assets.upload']) })
    expect(uploadFailure({ success: false, code: 'NOT_PNG' }, 'a.png')).toBe('"a.png" is not a valid PNG: import refused.')
    expect(uploadFailure({ success: false, code: 'BAD_DIMENSIONS' }, 'a.png')).toMatch(/1024 x 1024/)
    expect(uploadFailure({ success: true }, 'a.png')).toBeNull()
    expect(uploadFailure({ success: false, code: 'UNAVAILABLE' }, 'a.png')).toMatch(/busy/)
    expect(uploadFailure({ success: false, code: 'ownerOffline' }, 'a.png')).toMatch(/offline.*reconnect in game/)
  })
})
