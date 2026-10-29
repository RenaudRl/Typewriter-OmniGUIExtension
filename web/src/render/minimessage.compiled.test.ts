import { describe, expect, test } from 'vitest'
import { parseMiniMessage } from './minimessage'

/**
 * Chaîne produite par la compilation des calques de `demo_2d_scroll`. Elle ne rendait aucun nœud
 * dans l'aperçu alors qu'elle porte un texte visible.
 */
const COMPILED = '<shift:92><color:#ffffff>test test</color><shift:-134>'

describe('titre compilé depuis les calques', () => {
  test('le texte survit à la balise <color:#hex>', () => {
    const tokens = parseMiniMessage(COMPILED)
    const texte = tokens.filter((t) => t.kind === 'text').map((t) => (t as { text: string }).text)
    expect(texte).toEqual(['test test'])
  })

  test('les décalages encadrent le texte', () => {
    const tokens = parseMiniMessage(COMPILED)
    expect(tokens.filter((t) => t.kind === 'shift')).toEqual([
      { kind: 'shift', px: 92 },
      { kind: 'shift', px: -134 },
    ])
  })

  test('la couleur nommée par <color:...> est normalisée en majuscules', () => {
    const tokens = parseMiniMessage('<color:#ffffff>abc')
    expect(tokens).toHaveLength(1)
    expect(tokens[0]).toMatchObject({ kind: 'text', text: 'abc' })
    expect((tokens[0] as { style: { color?: string } }).style.color).toBe('#FFFFFF')
  })
})
