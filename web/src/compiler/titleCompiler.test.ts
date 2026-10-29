import { beforeAll, describe, expect, it, vi } from 'vitest'
import type { AssetInfo, AssetRegistry } from '../assets/assetRegistry'
import type { ContainerMeta } from '../model/container'
import type { GuiLayer } from '../model/layers'
import { ninePatchAdvances, ninePatchChar, ninePatchTextureFile } from '../model/ninePatch'
import { compileTitle, escapeGuiLineTags } from './titleCompiler'

describe('escapeGuiLineTags (L-14)', () => {
  it('escapes nested gui_line tags only, keeping other tags and placeholders', () => {
    expect(escapeGuiLineTags('a</gui_line>b<GUI_LINE:1:left:0:x>c')).toBe('a\\</gui_line>b\\<GUI_LINE:1:left:0:x>c')
    expect(escapeGuiLineTags('<bold>%player_name%</bold> <gui_lines>')).toBe('<bold>%player_name%</bold> <gui_lines>')
  })
})

/**
 * compileTitle lit les positions dans le DOM du canvas. Deux méthodes suffisent :
 * `getBoundingClientRect` sur la racine et `querySelector('[data-layer-id="…"]')`.
 * Les positions sont données en pixels écran, donc multipliées par le zoom.
 */
function fakeCanvas(
  positions: Record<string, { x: number; y: number }>,
  zoom = 1,
  /** Défilement d'un viewport qui contient tous les calques (`data-scroll-*` de son conteneur interne). */
  viewportScroll?: { x: number; y: number },
): HTMLElement {
  const origin = { left: 100, top: 50 }
  const scrollingParent = viewportScroll
    ? { dataset: { scrollX: String(viewportScroll.x), scrollY: String(viewportScroll.y) }, parentElement: null }
    : null
  return {
    getBoundingClientRect: () => origin,
    querySelector: (selector: string) => {
      const id = /data-layer-id="([^"]+)"/.exec(selector)?.[1]
      const pos = id ? positions[id] : undefined
      if (!pos) return null
      return {
        getBoundingClientRect: () => ({ left: origin.left + pos.x * zoom, top: origin.top + pos.y * zoom }),
        parentElement: scrollingParent,
      }
    },
  } as unknown as HTMLElement
}

function layer(id: string, type: GuiLayer['type'], extra: Partial<GuiLayer> = {}): GuiLayer {
  return {
    id,
    type,
    name: id,
    visible: true,
    locked: false,
    x: 0,
    y: 0,
    width: 18,
    height: 18,
    alignment: 'left',
    children: [],
    lockToViewport: false,
    opacity: 1,
    ...extra,
  }
}

function registry(assets: AssetInfo[], glyphWidths: [number, number][] = []): AssetRegistry {
  return {
    assets,
    // Comme le vrai registre : la clé est le caractère décodé, pas la séquence `\uXXXX`.
    byUnicode: new Map(assets.map((a) => [String.fromCodePoint(Number.parseInt(a.unicode.slice(2), 16)), a])),
    byId: new Map(assets.map((a) => [a.id, a])),
    glyphWidths: new Map(glyphWidths),
  }
}

const GLYPH: AssetInfo = {
  id: 'btc:panel',
  name: 'panel',
  path: 'btc:gui/panel.png',
  unicode: '\\uE900',
  previewUrl: '',
  width: 10,
  height: 18,
  ascent: 7,
}

// Coffre : le titre commence en (8, 6), la ligne de base vanilla est donc à y = 13.
const META = { titleOrigin: { x: 8, y: 6 } } as ContainerMeta

describe('compileTitle — passe horizontale', () => {
  it("n'émet aucun shift pour un glyphe posé sur l'origine, puis ramène le curseur", () => {
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 6 } }), [layer('a', 'image', { src: GLYPH.id })], registry([GLYPH]), META, 1)
    // Avance d'un bitmap sans mesure : largeur déclarée + 1.
    expect(result.title).toBe('<color:#FFFFFF></color><shift:-11>')
    expect(result.titleEscaped).toBe('<color:#FFFFFF>\\uE900</color><shift:-11>')
    expect(result.fontProviders).toEqual([])
    expect(result.warnings).toEqual([])
  })

  it('dans un écran centré, finit à la largeur de l’écran pour que le client pose l’origine en 0 (T9)', () => {
    const dispenser = { titleMode: 'centered', titleOrigin: { x: 0, y: 6 }, widthPx: 176 } as ContainerMeta
    const result = compileTitle(fakeCanvas({ a: { x: 62, y: 6 } }), [layer('a', 'image', { src: GLYPH.id })], registry([GLYPH]), dispenser, 1)
    // 62 + 11 d'avance = 73 ; il reste 176 − 73 = 103 : (176 − 176) / 2 = 0, l'image tombe en x = 62.
    expect(result.titleEscaped).toBe('<shift:62><color:#FFFFFF>\\uE900</color><shift:103>')
  })

  it('préfère la largeur mesurée par le serveur à la largeur déclarée', () => {
    const result = compileTitle(
      fakeCanvas({ a: { x: 8, y: 6 } }),
      [layer('a', 'image', { src: GLYPH.id })],
      registry([GLYPH], [[0xe900, 7]]),
      META,
      1,
    )
    expect(result.title).toBe('<color:#FFFFFF></color><shift:-8>')
  })

  it("avance de l'avance mesurée, pas de la case dessinée (F-06)", () => {
    // Case 128 dessinée, mais le dessin s'arrête à 100 : le client avance de 100 + 1.
    const wide = { ...GLYPH, width: 128, height: 128, advance: 101 }
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 6 } }), [layer('a', 'image', { src: wide.id })], registry([wide]), META, 1)
    expect(result.title).toBe(`<color:#FFFFFF>${String.fromCodePoint(0xe900)}</color><shift:-101>`)
  })

  it('déplace le curseur de proche en proche, en relatif', () => {
    const result = compileTitle(
      fakeCanvas({ a: { x: 20, y: 6 }, b: { x: 40, y: 6 } }),
      [layer('a', 'image', { src: GLYPH.id }), layer('b', 'image', { src: GLYPH.id })],
      registry([GLYPH]),
      META,
      1,
    )
    // a : 20 - 8 = 12 ; après a, curseur 23 ; b : 32 - 23 = 9 ; retour -(32 + 11).
    expect(result.title).toBe('<shift:12><color:#FFFFFF></color><shift:9><color:#FFFFFF></color><shift:-43>')
  })

  it('divise les positions DOM par le zoom', () => {
    const result = compileTitle(fakeCanvas({ a: { x: 20, y: 6 } }, 3), [layer('a', 'image', { src: GLYPH.id })], registry([GLYPH]), META, 3)
    expect(result.title).toBe('<shift:12><color:#FFFFFF></color><shift:-23>')
  })

  it('avance le texte avec les largeurs vanilla exactes et échappe les balises', () => {
    const text = layer('t', 'text', { text: 'Ab<', color: '#FF0000' })
    const result = compileTitle(fakeCanvas({ t: { x: 20, y: 6 } }), [text], registry([]), META, 1)
    // A = 6, b = 6, < = 5 : le retour vaut -(12 + 17).
    expect(result.title).toBe('<shift:12><color:#FF0000>Ab\\<</color><shift:-29>')
  })

  it('met le glyphe dans sa police déclarée quand il reste à sa hauteur', () => {
    const inFont = { ...GLYPH, font: 'gui:glyphs' }
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 6 } }), [layer('a', 'image', { src: inFont.id })], registry([inFont]), META, 1)
    expect(result.title).toBe('<color:#FFFFFF><font:gui:glyphs></font></color><shift:-11>')
  })
})

describe('compileTitle — passe verticale', () => {
  it('range un glyphe déplacé dans gui:ascent_<n>, avec le même caractère', () => {
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 16 } }), [layer('a', 'image', { src: GLYPH.id })], registry([GLYPH]), META, 1)
    expect(result.title).toBe('<color:#FFFFFF><font:gui:ascent_neg3></font></color><shift:-11>')
    expect(result.fontProviders).toEqual([
      { assetId: GLYPH.id, file: GLYPH.path, char: '', charEscaped: '\\uE900', height: 18, ascent: -3, defaultAscent: 7 },
    ])
  })

  it("ne crée qu'un fournisseur par couple (asset, ascent)", () => {
    const result = compileTitle(
      fakeCanvas({ a: { x: 8, y: 10 }, b: { x: 30, y: 10 } }),
      [layer('a', 'image', { src: GLYPH.id }), layer('b', 'image', { src: GLYPH.id })],
      registry([GLYPH]),
      META,
      1,
    )
    expect(result.fontProviders).toHaveLength(1)
    expect(result.fontProviders[0].ascent).toBe(3)
  })

  it('refuse un ascent plus grand que la hauteur : le client rejetterait la police', () => {
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: -20 } }), [layer('a', 'image', { src: GLYPH.id })], registry([GLYPH]), META, 1)
    expect(result.fontProviders).toEqual([])
    expect(result.title).toBe('<color:#FFFFFF></color><shift:-11>')
    expect(result.warnings).toHaveLength(1)
    expect(result.warnings[0]).toContain('ascent 33')
  })

  it.each([['F0001', 0xf0001], ['10FFFD', 0x10fffd]])(
    "garde un codepoint hors plan de base (\\u%s) entier, dans le titre comme dans le fournisseur (2.2)",
    (digits, codepoint) => {
      const high = { ...GLYPH, unicode: `\\u${digits}` }
      const char = String.fromCodePoint(codepoint)
      const atRest = compileTitle(fakeCanvas({ a: { x: 8, y: 6 } }), [layer('a', 'image', { src: high.id })], registry([high]), META, 1)
      expect(atRest.title).toBe(`<color:#FFFFFF>${char}</color><shift:-11>`)
      expect(atRest.titleEscaped).toBe(`<color:#FFFFFF>\\u${digits}</color><shift:-11>`)

      const moved = compileTitle(fakeCanvas({ a: { x: 8, y: 16 } }), [layer('a', 'image', { src: high.id })], registry([high]), META, 1)
      expect(moved.fontProviders[0]).toMatchObject({ char, charEscaped: `\\u${digits}` })
    },
  )

  it("refuse une texture sans identifiant de pack valide", () => {
    const bad = { ...GLYPH, path: 'Gui/Panel.PNG' }
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 16 } }), [layer('a', 'image', { src: bad.id })], registry([bad]), META, 1)
    expect(result.fontProviders).toEqual([])
    expect(result.warnings[0]).toContain('Gui/Panel.PNG')
  })
})

describe('compileTitle — ninepatch et tilemap', () => {
  it('compile un ninepatch à sa largeur exacte, toujours dans une police ascent', () => {
    const patch = layer('n', 'ninepatch', { src: GLYPH.id, width: 40, height: 20 })
    const result = compileTitle(fakeCanvas({ n: { x: 8, y: 6 } }), [patch], registry([GLYPH]), META, 1)
    const char = ninePatchChar(patch)
    expect(result.title).toBe(`<color:#FFFFFF><font:gui:ascent_7>${char}</font></color><shift:-41>`)
    expect(result.fontProviders).toHaveLength(1)
    expect(result.fontProviders[0]).toMatchObject({ file: ninePatchTextureFile(patch), ascent: 7, height: 20, char })
  })

  it("refuse un ninepatch dont le bas est au-dessus de la ligne de base : le client rejetterait la police (2.2)", () => {
    // Ligne de base 13, bas du calque à 6 : ascent 13 > hauteur 6. Le serveur écarte le fournisseur
    // (`GuiFontSet.rejectionOf`) et le ninepatch disparaît du jeu ; l'éditeur doit le dire.
    const patch = layer('n', 'ninepatch', { src: GLYPH.id, width: 40, height: 6 })
    const result = compileTitle(fakeCanvas({ n: { x: 8, y: 0 } }), [patch], registry([GLYPH]), META, 1)

    expect(result.fontProviders).toEqual([])
    expect(result.title).toBe('')
    expect(result.warnings[0]).toContain('ascent 13 > hauteur 6')
  })

  it("avertit d'un ninepatch sans source", () => {
    const result = compileTitle(fakeCanvas({ n: { x: 8, y: 6 } }), [layer('n', 'ninepatch')], registry([GLYPH]), META, 1)
    expect(result.elementCount).toBe(0)
    expect(result.warnings).toHaveLength(2)
  })

  it('éclate une tilemap en tuiles, cases vides sautées, calque compté une fois', () => {
    const tiles = layer('m', 'tilemap', { tileCols: 2, tileSize: 18, tiles: [GLYPH.id, null, null, GLYPH.id] })
    const result = compileTitle(fakeCanvas({ m: { x: 8, y: 6 } }), [tiles], registry([GLYPH]), META, 1)
    expect(result.elementCount).toBe(2)
    expect(result.compiledLayerIds).toEqual(['m'])
    // Seconde tuile en (26, 24) : 18 px à droite, 18 px plus bas donc ascent -11.
    expect(result.title).toBe('<color:#FFFFFF></color><shift:7><color:#FFFFFF><font:gui:ascent_neg11></font></color><shift:-29>')
  })

  it("nomme l'asset introuvable d'un calque image au lieu d'un glyphe manquant", () => {
    const image = layer('a', 'image', { src: 'btc:disparu' })
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 6 } }), [image], registry([GLYPH]), META, 1)
    expect(result.warnings[0]).toBe(
      'Layer "a" : asset « btc:disparu » introuvable (supprimé, renommé ou identifiant invalide) — invisible en jeu.',
    )
  })

  it("signale un texte hors de la ligne du titre et les balises qu'il affichera telles quelles", () => {
    const result = compileTitle(
      fakeCanvas({ t: { x: 8, y: 40 }, ok: { x: 30, y: 6 } }),
      [layer('t', 'text', { text: 'Or : <typewriter_gold>' }), layer('ok', 'text', { text: 'a < b' })],
      registry([]),
      META,
      1,
    )
    expect(result.warnings).toEqual([
      'Layer "t" : un texte s\'affiche en jeu sur la ligne du titre (y = 6), pas à y = 40.',
      'Layer "t" : balises et placeholders d\'un calque texte s\'affichent tels quels en jeu — les mettre dans le nom ou la lore d\'un slot.',
    ])
  })

  it('compile un texte hors ligne ou balisé en <gui_line>, sans avancer le curseur ni avertir', () => {
    const withAlphabets = { ...registry([GLYPH]), textAlphabets: ['uicore:text/d0', 'uicore:btc/d0'] }
    const result = compileTitle(
      fakeCanvas({ t: { x: 8, y: 40 }, f: { x: 20, y: 6 }, g: { x: 30, y: 6 } }),
      [
        layer('t', 'text', { text: 'Or : <typewriter_gold>', alignment: 'center', width: 60 }),
        layer('f', 'text', { text: 'Ab', textFont: 'uicore:btc/d0', color: '#FF0000' }),
        layer('g', 'image', { src: GLYPH.id }),
      ],
      withAlphabets,
      META,
      1,
    )
    expect(result.warnings).toEqual([])
    expect(result.title).toBe(
      '<gui_line:-27:center:60:uicore:text/d0><color:#FFFFFF>Or : <typewriter_gold></color></gui_line>'
        + '<shift:12><gui_line:7:left:18:uicore:btc/d0><color:#FF0000>Ab</color></gui_line>'
        + `<shift:10><color:#FFFFFF>${String.fromCodePoint(0xe900)}</color><shift:-33>`,
    )
    // Le canevas garde ces calques : l'aperçu du titre ne les montre pas.
    expect(result.compiledLayerIds).toEqual(['g'])
  })

  it('avertit quand l\'ascent d\'une <gui_line> dépasse ce que l\'alphabet accepte (L-12)', () => {
    const limited = { ...registry([]), textAlphabets: ['uicore:text/d0'], textAlphabetMaxAscent: { 'uicore:text/d0': 8 } }
    const canvas = fakeCanvas({ ok: { x: 8, y: 5 }, haut: { x: 8, y: 2 } })
    const layers = [layer('ok', 'text', { text: '<b>a' }), layer('haut', 'text', { text: '<b>b' })]
    // Ligne de base 13 : y = 5 donne l'ascent 8 (accepté), y = 2 donne 11 (> 8).
    const result = compileTitle(canvas, layers, limited, META, 1)
    expect(result.warnings).toEqual([
      'Layer "haut" : trop haut pour l\'alphabet « uicore:text/d0 » (ascent 11 > maximum 8) — le serveur écarte la police, le texte reste sur la ligne du titre.',
    ])
    // Limite inconnue : aucune garde.
    expect(compileTitle(canvas, layers, { ...limited, textAlphabetMaxAscent: undefined }, META, 1).warnings).toEqual([])
  })

  it('garde la sortie historique pour un texte simple sur la ligne du titre', () => {
    const withAlphabets = { ...registry([]), textAlphabets: ['uicore:text/d0'] }
    const result = compileTitle(fakeCanvas({ t: { x: 8, y: 6 } }), [layer('t', 'text', { text: 'a < b' })], withAlphabets, META, 1)
    expect(result.title.startsWith('<color:#FFFFFF>a \\< b</color>')).toBe(true)
  })

  it('colore un texte sans couleur avec le défaut du serveur, et laisse sa couleur à un texte coloré', () => {
    const configured = { ...registry([]), textAlphabets: ['uicore:text/d0'], textStyle: { color: '#101010' } }
    const result = compileTitle(
      fakeCanvas({ a: { x: 8, y: 6 }, b: { x: 8, y: 40 } }),
      [layer('a', 'text', { text: 'Ab' }), layer('b', 'text', { text: 'Cd', color: '#FF0000' })],
      configured,
      META,
      1,
    )
    expect(result.title).toContain('<color:#101010>Ab</color>')
    expect(result.title).toContain('<color:#FF0000>Cd</color>')
  })

  it('avertit une seule fois par tilemap des cases à asset introuvable, cases vides exclues', () => {
    const tiles = layer('m', 'tilemap', { tileCols: 2, tileSize: 18, tiles: ['btc:x', null, 'btc:y', GLYPH.id] })
    const result = compileTitle(fakeCanvas({ m: { x: 8, y: 6 } }), [tiles], registry([GLYPH]), META, 1)
    expect(result.warnings).toEqual(['Tilemap "m" : 2 case(s) avec un asset introuvable (btc:x, btc:y) — invisibles en jeu.'])
  })

  it('avertit des cases dont l’asset existe sans glyphe unicode : le titre ne peut pas les écrire (3.10)', () => {
    const bare: AssetInfo = { ...GLYPH, id: 'btc:nu', unicode: '' }
    const tiles = layer('m', 'tilemap', { tileCols: 2, tileSize: 18, tiles: ['btc:nu', GLYPH.id, 'btc:nu', null] })
    const base = registry([GLYPH])
    base.byId.set(bare.id, bare)
    const result = compileTitle(fakeCanvas({ m: { x: 8, y: 6 } }), [tiles], base, META, 1)
    expect(result.warnings).toEqual(['Tilemap "m" : 2 case(s) dont l\'asset n\'a pas de glyphe unicode — invisibles en jeu.'])
    expect(result.elementCount).toBe(1)
  })
})

describe('compileTitle — parcours', () => {
  it("suit l'ordre de l'arbre et saute un calque caché avec ses enfants", () => {
    const hidden = layer('h', 'container', { visible: false, children: [layer('hc', 'image', { src: GLYPH.id })] })
    const parent = layer('p', 'container', { children: [layer('c', 'image', { src: GLYPH.id })] })
    const result = compileTitle(
      fakeCanvas({ h: { x: 8, y: 6 }, hc: { x: 8, y: 6 }, p: { x: 8, y: 6 }, c: { x: 8, y: 6 } }),
      [hidden, parent],
      registry([GLYPH]),
      META,
      1,
    )
    expect(result.compiledLayerIds).toEqual(['c'])
  })

  it("ne signale rien pour un menu sans calque, mais avertit si des calques n'ont rien produit", () => {
    const empty = compileTitle(fakeCanvas({}), [], registry([]), META, 1)
    expect(empty.title).toBe('')
    expect(empty.warnings).toEqual([])

    const orphan = compileTitle(fakeCanvas({ a: { x: 8, y: 6 } }), [layer('a', 'image')], registry([]), META, 1)
    expect(orphan.title).toBe('')
    expect(orphan.warnings).toHaveLength(2)
  })
})

describe('compileTitle — ce que le jeu ne fait pas', () => {
  const GUI_LINE_REGISTRY = { ...registry([]), textAlphabets: ['uicore:btc/d0'] }

  it('ignore le défilement du mode Navigation (BD-02)', () => {
    const image = [layer('a', 'image', { src: GLYPH.id })]
    // Le viewport est défilé de (18, 9) : le DOM montre `a` 18 px à gauche et 9 px plus haut.
    const scrolled = compileTitle(fakeCanvas({ a: { x: 20, y: 7 } }, 1, { x: 18, y: 9 }), image, registry([GLYPH]), META, 1)
    const atRest = compileTitle(fakeCanvas({ a: { x: 38, y: 16 } }), image, registry([GLYPH]), META, 1)
    expect(scrolled.title).toBe(atRest.title)
    expect(scrolled.fontProviders).toEqual(atRest.fontProviders)
  })

  it('retranche le défilement avant de diviser par le zoom, en pixels natifs', () => {
    const image = [layer('a', 'image', { src: GLYPH.id })]
    const scrolled = compileTitle(fakeCanvas({ a: { x: 20, y: 6 } }, 3, { x: 18, y: 0 }), image, registry([GLYPH]), META, 3)
    expect(scrolled.title).toBe(compileTitle(fakeCanvas({ a: { x: 38, y: 6 } }), image, registry([GLYPH]), META, 1).title)
  })

  it('nomme un calque dont l’opacité n’agit pas en jeu (BD-03)', () => {
    const half = layer('a', 'image', { src: GLYPH.id, opacity: 0.5 })
    const warnings = compileTitle(fakeCanvas({ a: { x: 8, y: 6 } }), [half], registry([GLYPH]), META, 1).warnings
    expect(warnings).toEqual(['Layer "a" : opacité 50 % sans effet en jeu — le calque s\'affiche plein.'])
  })

  it('ne dit rien d’une opacité pleine, ni d’un calque masqué', () => {
    const full = layer('a', 'image', { src: GLYPH.id })
    const hidden = layer('h', 'image', { src: GLYPH.id, opacity: 0.2, visible: false })
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 6 }, h: { x: 8, y: 6 } }), [full, hidden], registry([GLYPH]), META, 1)
    expect(result.warnings).toEqual([])
  })

  it('compile un viewport en balise <gui_viewport:KEY> et en spécification à cuire côté serveur', () => {
    const viewport = layer('v', 'viewport', { children: [layer('c', 'image', { src: GLYPH.id, x: 30 })] })
    const result = compileTitle(fakeCanvas({ v: { x: 8, y: 6 }, c: { x: 38, y: 6 } }), [viewport], registry([GLYPH]), META, 1)
    const spec = result.viewports?.[0]
    expect(spec).toMatchObject({ name: 'v', width: 18, height: 18, ascent: 7, contentWidth: 48, items: [{ asset: GLYPH.id, x: 30, y: 0 }] })
    // Balise sans avance : le curseur reste à l'origine, aucun shift de retour.
    expect(result.title).toBe(`<gui_viewport:${spec?.key}>`)
    expect(result.warnings).toEqual([])
    // Ses enfants partent dans la planche, pas dans le titre : le canevas continue de les peindre.
    expect(result.compiledLayerIds).toEqual([])
  })

  it('distingue le texte en <gui_line> du texte en chemin historique', () => {
    const line = layer('l', 'text', { text: 'A', textFont: 'uicore:btc/d0' })
    const plain = layer('p', 'text', { text: 'B' })
    const result = compileTitle(fakeCanvas({ l: { x: 8, y: 6 }, p: { x: 8, y: 6 } }), [line, plain], GUI_LINE_REGISTRY, META, 1)
    expect(result.guiLineLayerIds).toEqual(['l'])
  })
})
import { layoutTitle } from '../render/TitleRenderer'

describe('compileTitle -> layoutTitle (aller-retour)', () => {
  // L'URL d'aperçu d'un asset lit le jeton de session dans localStorage, absent sous Node.
  beforeAll(() => vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {}, removeItem: () => {} }))

  const place = (title: string, reg: AssetRegistry) =>
    layoutTitle(title, reg).placed.map((p) => {
      const style = (p.node as { props: { style: { left: number; top: number } } }).props.style
      return { left: style.left, top: style.top }
    })

  it('relit chaque glyphe et chaque texte à la position compilée, curseur ramené à 0', () => {
    const reg = registry([GLYPH])
    const result = compileTitle(
      fakeCanvas({ a: { x: 20, y: 6 }, t: { x: 40, y: 6 }, b: { x: 70, y: 6 } }),
      [layer('a', 'image', { src: GLYPH.id }), layer('t', 'text', { text: 'Abc' }), layer('b', 'image', { src: GLYPH.id })],
      reg,
      META,
      1,
    )
    expect(layoutTitle(result.title, reg).advance).toBe(0)
    // « Abc » : une lettre par position, avances du client (6 px chacune).
    expect(place(result.title, reg).map((p) => p.left)).toEqual([12, 32, 38, 44, 62])
  })

  it('pose chaque lettre avec les avances du client, pas celles de la police web', () => {
    // i = 2, l = 3, M = 6, espace = 4 dans la table extraite du client.
    expect(place('<white>Mil i', registry([])).map((p) => p.left)).toEqual([0, 6, 8, 11, 15])
    expect(layoutTitle('<white>Mil i', registry([])).advance).toBe(17)
  })

  it("dessine le glyphe manquant pour une lettre placée dans une police gui:ascent_N", () => {
    const layout = layoutTitle('<white>A<font:gui:ascent_5>B</font>', registry([]))
    expect(place('<white>A<font:gui:ascent_5>B</font>', registry([]))).toEqual([{ left: 0, top: 0 }, { left: 6, top: 0 }])
    const box = (layout.placed[1].node as { props: { style: { width: number; height: number } } }).props.style
    expect([box.width, box.height]).toEqual([5, 8])
    expect(layout.advance).toBe(12)
  })

  it('relit un glyphe déplacé verticalement à sa hauteur compilée', () => {
    const reg = registry([GLYPH])
    const result = compileTitle(fakeCanvas({ a: { x: 8, y: 16 } }), [layer('a', 'image', { src: GLYPH.id })], reg, META, 1)
    // Ascent -3 : le haut du glyphe est à 7 - (-3) = 10 px sous l'origine du titre, soit y = 16.
    expect(place(result.title, reg)).toEqual([{ left: 0, top: 10 }])
  })

  it('relit un ninepatch à sa largeur, sans décaler la suite', () => {
    const reg = registry([GLYPH])
    const patch = layer('n', 'ninepatch', { src: GLYPH.id, width: 40, height: 20 })
    const result = compileTitle(
      fakeCanvas({ n: { x: 8, y: 6 }, a: { x: 60, y: 6 } }),
      [patch, layer('a', 'image', { src: GLYPH.id })],
      reg,
      META,
      1,
    )
    const drawn = ninePatchAdvances([patch])
    const layout = layoutTitle(result.title, reg, drawn)
    expect(layout.advance).toBe(0)
    // Le titre ne dessine pas le ninepatch (le canevas le peint) : seul le glyphe est placé.
    expect(layout.placed).toHaveLength(1)
    expect((layout.placed[0].node as { props: { style: { left: number } } }).props.style.left).toBe(52)
    expect(result.compiledLayerIds).toEqual(['a'])
  })

  it("ignore un ninepatch caché dans la table d'avances", () => {
    const patch = layer('n', 'ninepatch', { src: GLYPH.id, width: 40, visible: false })
    expect(ninePatchAdvances([layer('p', 'container', { children: [patch] })]).size).toBe(0)
    expect(ninePatchAdvances([layer('p', 'container', { children: [{ ...patch, visible: true }] })]).size).toBe(1)
  })
})
