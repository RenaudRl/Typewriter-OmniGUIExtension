import { describe, expect, it } from 'vitest'
import { applyPatch, type PatchOp } from '../model/jsonPatch'
import { fullRewriteBaselines, rebaseOnServer, withConcurrencyGuards } from './concurrentEdit'

// R3.7 : deux clients éditeur sur la même entrée. Le patch dit ce qu'il croyait trouver ; un
// conflit n'écrit rien, la base se resynchronise, et seules les modifications locales restent.

describe('withConcurrencyGuards', () => {
  it('précède le patch d’un test par champ de premier niveau touché, valeur de la base', () => {
    const ops: PatchOp[] = [
      { op: 'replace', path: '/layoutPool/0/value/id', value: 'b' },
      { op: 'replace', path: '/layoutPool/1/value/id', value: 'c' },
      { op: 'add', path: '/title', value: 'T' },
    ]
    const base = { layoutPool: [{ value: { id: 'a' } }, { value: { id: 'x' } }], title: 'avant' }
    expect(withConcurrencyGuards(base, ops)).toEqual([
      { op: 'test', path: '/layoutPool', value: base.layoutPool },
      { op: 'test', path: '/title', value: 'avant' },
      ...ops,
    ])
  })

  it('exige l’absence d’un champ que la base n’avait pas (test sans valeur)', () => {
    const guarded = withConcurrencyGuards({}, [{ op: 'add', path: '/_gui_states', value: {} }])
    expect(guarded[0]).toEqual({ op: 'test', path: '/_gui_states' })
  })

  it('ne garde rien quand il n’y a rien à écrire', () => {
    expect(withConcurrencyGuards({ a: 1 }, [])).toEqual([])
  })
})

describe('applyPatch', () => {
  it('rejoue les opérations comme le serveur, sans toucher à l’entrée', () => {
    const base = { title: 'a', pool: [{ id: 1 }, { id: 2 }] }
    const next = applyPatch(base, [
      { op: 'test', path: '/title', value: 'a' },
      { op: 'replace', path: '/title', value: 'b' },
      { op: 'add', path: '/pool/1', value: { id: 9 } },
      { op: 'remove', path: '/pool/0' },
    ])
    expect(next).toEqual({ title: 'b', pool: [{ id: 9 }, { id: 2 }] })
    expect(base).toEqual({ title: 'a', pool: [{ id: 1 }, { id: 2 }] })
  })

  it('lève sur un chemin cassé', () => {
    expect(() => applyPatch({}, [{ op: 'replace', path: '/a/b', value: 1 }])).toThrow()
  })
})

describe('fullRewriteBaselines', () => {
  it('vide la base des seuls champs de structure en conflit', () => {
    expect(fullRewriteBaselines(['layoutPool', 'title'])).toEqual({ baselinePool: [] })
    expect(fullRewriteBaselines(['_visual_layers', '_gui_states'])).toEqual({ baselineLayers: [], hadServerStates: false })
    expect(fullRewriteBaselines([])).toEqual({})
  })
})

describe('rebaseOnServer', () => {
  it('prend la version du serveur pour ce que ce client n’a pas touché, garde le reste', () => {
    const base = { title: 'a', lore: 'x', gone: 1 }
    const local = { title: 'mien', lore: 'x', gone: 1 }
    const server = { title: 'autre', lore: 'y', added: true }
    expect(rebaseOnServer(base, local, server)).toEqual({
      baselineRawEntry: server,
      rawEntry: { title: 'mien', lore: 'y', added: true },
    })
  })

  it('garde une suppression locale, même si le serveur a changé le champ', () => {
    expect(rebaseOnServer({ a: 1, b: 2 }, { b: 2 }, { a: 5, b: 3 }).rawEntry).toEqual({ b: 3 })
  })

  it('compare en profondeur : un objet recopié à l’identique n’est pas une modification', () => {
    const rebased = rebaseOnServer({ s: { k: [1] } }, { s: { k: [1] } }, { s: { k: [2] } })
    expect(rebased.rawEntry).toEqual({ s: { k: [2] } })
  })
})
