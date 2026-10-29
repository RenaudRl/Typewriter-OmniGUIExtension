import { describe, expect, test } from 'vitest'
import { diff, diffField } from './jsonPatch'

/**
 * Le patch est le seul chemin d'écriture depuis la suppression du repli vers l'écriture complète :
 * un diff faux ne se rattrape plus par un renvoi de l'entrée entière.
 */
describe('diff', () => {
  test('ne produit aucune opération quand rien ne change', () => {
    expect(diff({ a: 1, b: 'x' }, { a: 1, b: 'x' }, '/entry')).toEqual([])
  })

  test('remplace uniquement la feuille modifiée d’un objet imbriqué', () => {
    const ops = diff({ audio: { onOpen: { track: 'MASTER' } } }, { audio: { onOpen: { track: 'UI' } } })
    expect(ops).toEqual([{ op: 'replace', path: '/audio/onOpen/track', value: 'UI' }])
  })

  test('retire une clé absente de l’état d’arrivée', () => {
    expect(diff({ a: 1, b: 2 }, { a: 1 })).toEqual([{ op: 'remove', path: '/b' }])
  })

  test('traite une valeur passée à undefined comme un retrait', () => {
    expect(diff({ a: 1 }, { a: undefined })).toEqual([{ op: 'remove', path: '/a' }])
  })

  test('ajoute une clé apparue dans l’état d’arrivée', () => {
    expect(diff({ a: 1 }, { a: 1, b: 2 })).toEqual([{ op: 'add', path: '/b', value: 2 }])
  })

  test('descend par index quand les ids du tableau se correspondent', () => {
    const before = [{ id: 'l1', x: 0 }, { id: 'l2', x: 4 }]
    const after = [{ id: 'l1', x: 0 }, { id: 'l2', x: 7 }]
    expect(diff(before, after, '/_visual_layers')).toEqual([
      { op: 'replace', path: '/_visual_layers/1/x', value: 7 },
    ])
  })

  test('remplace le tableau entier dès que l’ordre des ids change', () => {
    const before = [{ id: 'l1' }, { id: 'l2' }]
    const after = [{ id: 'l2' }, { id: 'l1' }]
    expect(diff(before, after, '/_visual_layers')).toEqual([
      { op: 'replace', path: '/_visual_layers', value: after },
    ])
  })

  test('remplace le tableau entier quand un élément est supprimé', () => {
    const before = [{ id: 'l1' }, { id: 'l2' }]
    const after = [{ id: 'l1' }]
    expect(diff(before, after, '/pool')).toEqual([{ op: 'replace', path: '/pool', value: after }])
  })

  test('échappe les caractères réservés du pointeur JSON dans les clés', () => {
    const ops = diff({ 'a/b': 1 }, { 'a/b': 2 })
    expect(ops).toEqual([{ op: 'replace', path: '/a~1b', value: 2 }])
  })
})

describe('diffField', () => {
  test('émet un ajout unique quand le champ n’existait pas', () => {
    expect(diffField('_gui_states', undefined, { s1: {} })).toEqual([
      { op: 'add', path: '/_gui_states', value: { s1: {} } },
    ])
  })

  test('diffe normalement quand le champ existait déjà', () => {
    expect(diffField('mainLayoutId', 'a', 'b')).toEqual([
      { op: 'replace', path: '/mainLayoutId', value: 'b' },
    ])
  })
})
