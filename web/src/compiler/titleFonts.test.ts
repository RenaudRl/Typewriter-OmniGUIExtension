import { describe, expect, it } from 'vitest'
import { parseMiniMessage } from '../render/minimessage'
import { ascentFont, fontAscent, glyphMarkup, isValidTextureId } from './titleFonts'

describe('ascentFont', () => {
  it('nomme la police comme GuiFonts.ascent côté serveur', () => {
    expect(ascentFont(7)).toBe('gui:ascent_7')
    expect(ascentFont(0)).toBe('gui:ascent_0')
    expect(ascentFont(-3)).toBe('gui:ascent_neg3')
  })
})

describe('glyphMarkup', () => {
  it('enveloppe le glyphe dans sa police, teint en blanc', () => {
    expect(glyphMarkup('\uE900', 'gui:ascent_3')).toBe('<color:#FFFFFF><font:gui:ascent_3>\uE900</font></color>')
    expect(glyphMarkup('\uE00A', 'emoji:emoji')).toBe('<color:#FFFFFF><font:emoji:emoji>\uE00A</font></color>')
  })

  it('ne met pas de police à un glyphe de la police par défaut ou de police inconnue, mais le teint', () => {
    expect(glyphMarkup('\uE00A', 'minecraft:default')).toBe('<color:#FFFFFF>\uE00A</color>')
    expect(glyphMarkup('\uE00A', undefined)).toBe('<color:#FFFFFF>\uE00A</color>')
  })

  it("reste lisible par l'aperçu : le caractère arrive comme texte, avec sa police et sa teinte", () => {
    const tokens = parseMiniMessage(glyphMarkup('\uE900', 'gui:ascent_3'))
    expect(tokens).toEqual([{ kind: 'text', text: '\uE900', style: { font: 'gui:ascent_3', color: '#FFFFFF' } }])
    expect(parseMiniMessage(`${glyphMarkup('\uE900', 'gui:ascent_3')}A`)[1]).toEqual({ kind: 'text', text: 'A', style: {} })
  })
})

describe('isValidTextureId', () => {
  it('accepte les identifiants de pack', () => {
    expect(isValidTextureId('gui/ninepatch/abc.png')).toBe(true)
    expect(isValidTextureId('minecraft:gui/custom/icon_1.png')).toBe(true)
    expect(isValidTextureId('emoji:font/emoji/blue_heart.png')).toBe(true)
  })

  it('refuse ce qui ferait tomber la police côté client', () => {
    expect(isValidTextureId('C:\\plugins\\gui\\a.png')).toBe(false)
    expect(isValidTextureId('minecraft:gui/Icon.png')).toBe(false)
    expect(isValidTextureId('minecraft:gui/mon icone.png')).toBe(false)
    expect(isValidTextureId('minecraft:gui/a')).toBe(false)
    expect(isValidTextureId('minecraft:../a.png')).toBe(false)
    expect(isValidTextureId('')).toBe(false)
  })
})

describe('fontAscent', () => {
  it('relit la hauteur que porte le nom de police, dans les deux signes', () => {
    for (const ascent of [7, 0, -3, 120]) expect(fontAscent(ascentFont(ascent))).toBe(ascent)
  })

  it("ne déduit rien d'une autre police", () => {
    expect(fontAscent(undefined)).toBeUndefined()
    expect(fontAscent('minecraft:default')).toBeUndefined()
    expect(fontAscent('gui:glyphs')).toBeUndefined()
    expect(fontAscent('gui:ascent_x')).toBeUndefined()
  })
})
