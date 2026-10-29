import { beforeAll, describe, expect, it, vi } from 'vitest'
import { buildRegistry, withAscentOrigins, type AssetInfo } from '../assets/assetRegistry'
import { layoutTitle } from './TitleRenderer'

/** Les URL d'aperçu lisent le jeton de session dans localStorage, absent sous Node. */
beforeAll(() => vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {}, removeItem: () => {} }))

interface PlacedProps {
  style: { left: number; top: number; width?: number; height?: number }
}

const propsOf = (node: unknown) => (node as { props: PlacedProps }).props

/** Texture 128 × 128 dont le dessin s'arrête à la colonne 100 : case 128, avance 100 + 1. */
const WIDE: AssetInfo = {
  id: 'btc:fond',
  name: 'fond',
  path: 'btc:gui/fond.png',
  unicode: '\\uE900',
  previewUrl: '',
  width: 128,
  height: 128,
  advance: 101,
  ascent: 7,
}
const CHAR = String.fromCodePoint(0xe900)

describe('layoutTitle — glyphe dessiné à la case, avancé de l’avance (F-06)', () => {
  const registry = buildRegistry({ assets: [WIDE], glyphWidths: {} })

  it('dessine l’image à la largeur de la case, pas à celle de l’avance', () => {
    const { placed } = layoutTitle(`<white>${CHAR}`, registry)
    expect(propsOf(placed[0].node).style).toMatchObject({ left: 0, width: 128, height: 128 })
  })

  it('avance le curseur de l’avance mesurée', () => {
    const layout = layoutTitle(`<white>${CHAR}${CHAR}`, registry)
    expect(propsOf(layout.placed[1].node).style.left).toBe(101)
    expect(layout.advance).toBe(202)
  })

  it('dessine une case vide à sa taille, sans avancer de plus d’un pixel', () => {
    const empty = buildRegistry({ assets: [{ ...WIDE, advance: 1 }], glyphWidths: {} })
    const layout = layoutTitle(`<white>${CHAR}`, empty)
    expect(propsOf(layout.placed[0].node).style.width).toBe(128)
    expect(layout.advance).toBe(1)
  })

  it('sans avance du serveur, retombe sur la largeur plus un', () => {
    const legacy = buildRegistry({ assets: [{ ...WIDE, advance: undefined }], glyphWidths: {} })
    expect(layoutTitle(`<white>${CHAR}`, legacy).advance).toBe(129)
  })
})

describe('layoutTitle — image hors registre (F-09)', () => {
  const empty = buildRegistry({ assets: [], glyphWidths: {} })

  it('pose un repère « non résolu » nommant l’id, pas une image forcée à 8 px', () => {
    const { placed } = layoutTitle('<white><image:x:y.png>', empty)

    expect(placed).toHaveLength(1)
    const node = placed[0].node as { type: unknown; props: { className: string; title: string; src?: string } }
    expect(node.type).toBe('span')
    expect(node.props.src).toBeUndefined()
    expect(node.props.className).toContain('unresolved')
    expect(node.props.title).toContain('x:y.png')
    expect(node.props.title).toContain('non résolue')
  })

  it('n’avance pas le curseur : la largeur d’une image inconnue ne l’est pas non plus', () => {
    expect(layoutTitle('<white><image:x:y.png>', empty).advance).toBe(0)
  })

  it('une image du registre avance de son avance mesurée', () => {
    const registry = buildRegistry({ assets: [WIDE], glyphWidths: {} })
    const layout = layoutTitle('<white><image:btc:fond>', registry)

    expect(propsOf(layout.placed[0].node).style).toMatchObject({ width: 128, height: 128 })
    expect(layout.advance).toBe(101)
  })
})

// T8 : en jeu le dernier de l'arbre est dessus. Le canevas peint les ninepatch par des calques CSS
// posés au-dessus du titre ; chaque élément du titre porte la bande du ninepatch qui le précède.
describe('layoutTitle — bandes autour d’un ninepatch dessiné par le canevas (T8)', () => {
  const registry = buildRegistry({ assets: [WIDE], glyphWidths: {} })
  const NINEPATCH = String.fromCodePoint(0xf0010)
  const drawn = new Map([[0xf0010, 41]])

  it('range avant le ninepatch ce qui le précède, après lui ce qui le suit', () => {
    const { placed } = layoutTitle(`<white>${CHAR}${NINEPATCH}${CHAR}`, registry, drawn)
    expect(placed.map((item) => item.band)).toEqual([0, 1])
  })

  it('ouvre une bande par ninepatch', () => {
    const { placed } = layoutTitle(`<white>${NINEPATCH}${CHAR}${NINEPATCH}${CHAR}`, registry, drawn)
    expect(placed.map((item) => item.band)).toEqual([1, 2])
  })

  it('laisse tout en bande 0 quand le titre ne porte aucun ninepatch', () => {
    const { placed } = layoutTitle(`<white>${CHAR}${CHAR}`, registry, drawn)
    expect(placed.map((item) => item.band)).toEqual([0, 0])
  })
})

describe('layoutTitle — teinte 0x404040 du client (F-12)', () => {
  const registry = buildRegistry({ assets: [WIDE], glyphWidths: {} })
  const tintOf = (title: string) => (propsOf(layoutTitle(title, registry).placed[0].node) as unknown as Record<string, unknown>)['data-tint']

  it('multiplie un glyphe sans couleur par le gris du titre, comme le client', () => {
    expect(tintOf(CHAR)).toBe('#404040')
    expect(tintOf(`<image:btc:fond>`)).toBe('#404040')
  })

  it('suit la couleur explicite du texte', () => {
    expect(tintOf(`<color:#ff8800>${CHAR}`)).toBe('#FF8800')
  })

  it('ne teinte pas en blanc, ce que fait la compilation', () => {
    expect(tintOf(`<color:#FFFFFF>${CHAR}</color>`)).toBeUndefined()
    expect(tintOf(`<white>${CHAR}`)).toBeUndefined()
  })

  it('ne devine pas la teinte sous un dégradé', () => {
    expect(tintOf(`<gradient:#ff0000:#0000ff>${CHAR}`)).toBeUndefined()
  })

  it('garde la position de l’image sur le nœud placé', () => {
    const { placed } = layoutTitle(`${CHAR}${CHAR}`, registry)
    expect(propsOf(placed[1].node).style).toMatchObject({ left: 101, width: 128, height: 128 })
  })
})

/**
 * CE-01 (recette 2.4) : drapeau, grade et rareté CraftEngine, compilés à trois hauteurs. Deux assets
 * de `grades_v2` partagent le codepoint du drapeau et du grade ; l'aperçu dessinait ceux-là, à leur
 * taille et avec leur avance, et décalait la rareté. Le compilateur sait quel asset il a rangé où.
 */
describe('layoutTitle — assets CraftEngine de polices différentes au même codepoint (CE-01)', () => {
  const glyph = (id: string, codepoint: number, font: string, width: number): AssetInfo => ({
    id,
    name: id,
    path: `${id}.png`,
    unicode: `\\u${codepoint.toString(16).toUpperCase()}`,
    previewUrl: '',
    width,
    height: 7,
    advance: width + 1,
    ascent: 7,
    font,
  })
  const FLAG = 0xe031
  const RANK = 0xe040
  const LEGENDARY = 0xe024
  const assets = [
    glyph('flags:flag1', FLAG, 'flags:flags', 12),
    glyph('grades:rank_emerald', RANK, 'grades:grades', 28),
    glyph('raretes:legendary', LEGENDARY, 'raretes:raretes', 44),
    glyph('grades_v2:es/ascendant_bois', FLAG, 'grades_v2:grades_v2', 40),
    glyph('grades_v2:es/staff', RANK, 'grades_v2:grades_v2', 30),
  ]
  const placedIn = (font: string, codepoint: number) => `<color:#FFFFFF><font:${font}>${String.fromCodePoint(codepoint)}</font></color>`
  // Titre enregistré au banc (17/10) : la compilation pose un `<shift>` entre chaque glyphe.
  const title =
    `<shift:52>${placedIn('gui:ascent_neg37', FLAG)}<shift:-63>${placedIn('gui:ascent_neg77', RANK)}<shift:-29>${placedIn('gui:ascent_neg7', LEGENDARY)}`
  const registry = withAscentOrigins(buildRegistry({ assets, glyphWidths: {} }), [
    { assetId: 'flags:flag1', char: '\\uE031', ascent: -37 },
    { assetId: 'grades:rank_emerald', char: String.fromCodePoint(RANK), ascent: -77 },
    { assetId: 'raretes:legendary', char: '\\uE024', ascent: -7 },
  ])

  it('dessine chaque image de l’asset que le titre y a rangé', () => {
    const { placed } = layoutTitle(title, registry)
    expect(placed.map((item) => (propsOf(item.node) as unknown as { assetId: string }).assetId)).toEqual([
      'flags:flag1',
      'grades:rank_emerald',
      'raretes:legendary',
    ])
  })

  it('les pose aux positions de la compilation, la rareté à côté du grade et non décalée', () => {
    const { placed } = layoutTitle(title, registry)
    expect(placed.map((item) => propsOf(item.node).style.left)).toEqual([52, 2, 2])
    expect(placed.map((item) => propsOf(item.node).style.width)).toEqual([12, 28, 44])
  })
})