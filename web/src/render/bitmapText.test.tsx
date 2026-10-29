import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { buildRegistry } from '../assets/assetRegistry'
import { GuiLayerSchema, type GuiLayer } from '../model/layers'
import { LEGACY_PROFILE, setProfile, type EditorProfile } from '../net/health'
import { BitmapText } from './BitmapText'
import { LayerRenderer } from './LayerRenderer'
import { SlotAmount } from './PoolRenderer'
import { charAdvance } from './mcfont'

/** Les URL d'aperçu lisent le jeton de session dans localStorage, absent sous Node. */
beforeAll(() => vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {}, removeItem: () => {} }))
afterEach(() => setProfile(LEGACY_PROFILE))

const PUBLIC: EditorProfile = { kind: 'public', capabilities: new Set() }
const registry = buildRegistry({ assets: [], glyphWidths: {} })

const textLayer = (text: string, extra: Record<string, unknown> = {}): GuiLayer =>
  GuiLayerSchema.parse({ id: 't1', type: 'text', name: 'label', x: 0, y: 90, width: 80, height: 8, color: '#FFFFFF', text, ...extra })

const markupOf = (layer: GuiLayer) => renderToStaticMarkup(<LayerRenderer layer={layer} registry={registry} mode="edit" />)

/** What a reader would get from a system font: a font stack, or the glyphs as text. */
const SYSTEM_FONT = /font-family|Courier|monospace|Segoe/i

describe('texte des calques en profil public : planches de police, jamais une police système (L5e)', () => {
  it('dessine « Hi » lettre par lettre, sans police ni texte brut', () => {
    setProfile(PUBLIC)
    const markup = markupOf(textLayer('Hi'))
    expect(markup).toContain('bitmap-text')
    expect(markup).not.toMatch(SYSTEM_FONT)
    // Letters are masks over a sheet, so the glyphs themselves are not in the document.
    expect(markup.replace(/<[^>]*>/g, '')).toBe('')
  })

  it('lit les balises MiniMessage : la couleur passe, la balise disparaît', () => {
    setProfile(PUBLIC)
    const markup = markupOf(textLayer('<gold>x'))
    expect(markup).not.toContain('gold')
    expect(markup.toLowerCase()).toContain('#ffaa00')
  })

  it('pose chaque ligne à 8 px, et la boîte à la largeur de VANILLA_ADVANCES', () => {
    setProfile(PUBLIC)
    const markup = renderToStaticMarkup(<BitmapText text={'Hi\nHi'} registry={registry} color="#FFFFFF" />)
    expect(markup).toContain('height:16px')
    expect(markup).toContain(`width:${charAdvance('H') + charAdvance('i')}px`)
  })

  it('le calque déjà dessiné par le titre ne repeint rien', () => {
    setProfile(PUBLIC)
    const markup = renderToStaticMarkup(
      <LayerRenderer layer={textLayer('Hi')} registry={registry} mode="edit" compiledLayerIds={new Set(['t1'])} />,
    )
    expect(markup).not.toContain('bitmap-text')
  })

  it('le profil hérité garde la police système, inchangée', () => {
    const markup = markupOf(textLayer('Hi'))
    expect(markup).toMatch(/font-family/i)
    expect(markup).not.toContain('bitmap-text')
    expect(markup).toContain('>Hi<')
  })
})

describe('quantité d’un slot (L5e)', () => {
  it('public : des chiffres dessinés avec les planches, pas du texte', () => {
    setProfile(PUBLIC)
    const markup = renderToStaticMarkup(<SlotAmount amount={64} />)
    expect(markup).toContain('bitmap-text')
    expect(markup.replace(/<[^>]*>/g, '')).toBe('')
  })

  it('hérité : le nombre en texte, comme avant', () => {
    expect(renderToStaticMarkup(<SlotAmount amount={64} />)).toBe('<span class="pool-slot-amount">64</span>')
  })
})
