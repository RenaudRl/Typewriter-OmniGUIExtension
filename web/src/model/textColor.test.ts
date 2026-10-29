import { describe, expect, it } from 'vitest'
import { newLayer } from './layers'
import { defaultTextColor } from './textColor'

describe('defaultTextColor', () => {
  it('lit la couleur réglée par le serveur, normalisée en #RRGGBB', () => {
    expect(defaultTextColor({ textStyle: { color: '#101010' } })).toBe('#101010')
    expect(defaultTextColor({ textStyle: { color: 'gold' } })).toBe('#FFAA00')
  })

  it("se replie sur le blanc tant que le serveur n'a rien envoyé, ou si sa valeur est illisible", () => {
    expect(defaultTextColor({})).toBe('#FFFFFF')
    expect(defaultTextColor({ textStyle: { color: 'pas une couleur' } })).toBe('#FFFFFF')
  })
})

describe('newLayer — texte', () => {
  it('ne fixe pas de couleur : le calque suit le défaut du serveur', () => {
    expect(newLayer('text', 'Texte', 0, 0).color).toBeUndefined()
  })
})
