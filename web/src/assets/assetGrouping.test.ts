import { describe, expect, it } from 'vitest'
import { assetGroupKey, groupAssets } from './assetGrouping'

describe('assetGroupKey', () => {
  it('sépare l origine du dossier du pack', () => {
    expect(assetGroupKey('craftengine:gui/menus/shop.png')).toEqual({
      origin: 'craftengine',
      folder: 'gui/menus',
      label: 'craftengine / gui/menus',
    })
  })

  it('n annonce que l origine pour un asset à la racine', () => {
    expect(assetGroupKey('chest_tiers:identifier_common').label).toBe('chest_tiers')
  })

  it('range un identifiant sans namespace à part', () => {
    expect(assetGroupKey('import_atelier').label).toBe('sans origine')
  })
})

describe('groupAssets', () => {
  const asset = (id: string, name: string) => ({ id, name })

  it('trie les groupes et leur contenu par ordre alphabétique', () => {
    const groups = groupAssets([
      asset('zed:b', 'Bravo'),
      asset('alpha:gui/x', 'Xray'),
      asset('zed:a', 'Alpha'),
      asset('alpha:gui/y', 'Yankee'),
    ])
    expect(groups.map((group) => group.label)).toEqual(['alpha / gui', 'zed'])
    expect(groups[1].assets.map((a) => a.name)).toEqual(['Alpha', 'Bravo'])
  })

  it('ne perd aucun asset', () => {
    const assets = [asset('a:1', 'A'), asset('b:x/2', 'B'), asset('a:3', 'C')]
    const total = groupAssets(assets).reduce((sum, group) => sum + group.assets.length, 0)
    expect(total).toBe(assets.length)
  })

  it('ne rend aucun groupe sans asset', () => {
    expect(groupAssets([])).toEqual([])
  })
})
