import { afterEach, describe, expect, it } from 'vitest'
import { LoadedClientJar, setClientJar, getClientJar } from '../clientjar/clientAssets'
import { pngHeader } from '../clientjar/syntheticZip'
import { LEGACY_PROFILE, setProfile } from '../net/health'
import { vanillaTextureUrl } from './vanillaTextures'

afterEach(() => {
  setClientJar(null)
  setProfile(LEGACY_PROFILE)
})

function importedJar(): LoadedClientJar {
  setClientJar({
    version: '9.9.9-test',
    assets: new Map([['assets/minecraft/textures/gui/container/furnace.png', pngHeader(176, 166)]]),
  })
  return getClientJar()!
}

describe('vanillaTextureUrl', () => {
  it('keeps the embedded copy without an imported jar', () => {
    expect(vanillaTextureUrl('furnace.png', {}, null)).toBe('./container-textures/furnace.png')
  })

  it('reads the imported jar first, for the containers it holds', () => {
    const jar = importedJar()

    expect(vanillaTextureUrl('furnace.png', {}, jar)).toMatch(/^blob:/)
    expect(vanillaTextureUrl('anvil.png', {}, jar)).toBe('./container-textures/anvil.png')
  })

  it('still paints the server pack when it redefines the texture', () => {
    setProfile({ kind: 'public', capabilities: new Set() }) // the legacy profile reads a token from localStorage
    const url = vanillaTextureUrl('furnace.png', { 'furnace.png': 'assets/minecraft/textures/gui/container/furnace.png' }, importedJar())

    expect(url).toContain('/vanilla-textures?path=')
  })
})
