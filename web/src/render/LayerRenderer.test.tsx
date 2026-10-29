import { beforeAll, describe, expect, it, vi } from 'vitest'
import type { ReactElement } from 'react'
import { buildRegistry } from '../assets/assetRegistry'
import { UNSET_FLEX, type GuiLayer } from '../model/layers'
import { LayerRenderer } from './LayerRenderer'

/** Les URL d'aperçu lisent le jeton de session dans localStorage, absent sous Node. */
beforeAll(() => vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {}, removeItem: () => {} }))

// Un calque texte se rend sans état : le composant s'appelle comme une fonction et l'arbre rendu se lit tel quel.
const registry = buildRegistry({ assets: [], glyphWidths: {} })

function textLayer(text: string, color = '#FFFFFF'): GuiLayer {
  return {
    id: 't1',
    type: 'text',
    name: 'texte',
    visible: true,
    locked: false,
    x: 0,
    y: 90,
    width: 80,
    height: 8,
    alignment: 'left',
    children: [],
    lockToViewport: false,
    opacity: 1,
    text,
    color,
  } as GuiLayer
}

interface RunProps {
  style: { color?: string; fontWeight?: number; fontStyle?: string }
  children: string
}

/** Les portées de texte rendues : (texte, couleur propre) ; la couleur du calque est celle de la boîte. */
function runsOf(layer: GuiLayer, compiledLayerIds?: ReadonlySet<string>) {
  const box = LayerRenderer({ layer, registry, mode: 'edit', compiledLayerIds }) as ReactElement<{ children: unknown }>
  const children = (Array.isArray(box.props.children) ? box.props.children : [box.props.children]) as unknown[]
  return children
    .flat()
    .filter((child): child is ReactElement<RunProps> => typeof child === 'object' && child !== null && 'props' in child)
    .filter((child) => typeof child.props.children === 'string')
    .map((child) => ({ text: child.props.children, ...child.props.style }))
}

describe('LayerRenderer — texte à balises MiniMessage (T6, BD-11)', () => {
  it('rend « <gold>Dore » en or, sans montrer la balise', () => {
    expect(runsOf(textLayer('<gold>Dore'))).toEqual([{ text: 'Dore', color: '#FFAA00' }])
  })

  it('garde la couleur du calque pour ce qui n’a pas de balise', () => {
    expect(runsOf(textLayer('Avant <gold>or</gold> après'))).toEqual([
      { text: 'Avant ', color: undefined },
      { text: 'or', color: '#FFAA00' },
      { text: ' après', color: undefined },
    ])
  })

  it('rend gras et italique', () => {
    expect(runsOf(textLayer('<bold><italic>x'))).toEqual([{ text: 'x', color: undefined, fontWeight: 700, fontStyle: 'italic' }])
  })

  it('laisse littéral ce que le moteur ne résout pas, placeholder compris', () => {
    expect(runsOf(textLayer('<orange>x <typewriter_fact>')).map((run) => run.text).join('')).toBe('<orange>x <typewriter_fact>')
  })

  it('ne repeint pas le texte d’un calque que le titre dessine déjà', () => {
    expect(runsOf(textLayer('Historique'), new Set(['t1']))).toEqual([])
  })
})

function imageLayer(): GuiLayer {
  return { ...textLayer(''), id: 'img1', type: 'image', src: 'btc:fond', width: 18, height: 18, x: 25, y: 53 } as GuiLayer
}

const styleOf = (element: unknown) => (element as ReactElement<{ style: Record<string, unknown> }>).props.style

describe('LayerRenderer — un calque ne vole pas le clic d’un slot (V.3)', () => {
  it('en navigation, le calque laisse passer le clic au slot qu’il recouvre', () => {
    const box = LayerRenderer({ layer: imageLayer(), registry, mode: 'nav' })
    expect(styleOf(box).pointerEvents).toBe('none')
  })

  it('en édition, le calque reste sélectionnable', () => {
    const box = LayerRenderer({ layer: imageLayer(), registry, mode: 'edit' })
    expect(styleOf(box).pointerEvents).toBeUndefined()
  })

  it('un viewport garde la molette en navigation : il défile', () => {
    const viewport = { ...imageLayer(), type: 'viewport' } as GuiLayer
    const box = LayerRenderer({ layer: viewport, registry, mode: 'nav' })
    expect(styleOf(box).pointerEvents).toBe('auto')
  })

  // `pointer-events` s'hérite : un viewport sans valeur propre prenait le `none` de son conteneur.
  it('un viewport imbriqué dans un conteneur garde la molette malgré le « none » hérité', () => {
    const viewport = { ...imageLayer(), id: 'vp', type: 'viewport' } as GuiLayer
    const container = { ...imageLayer(), id: 'box', type: 'container', children: [viewport] } as GuiLayer
    const box = LayerRenderer({ layer: container, registry, mode: 'nav' }) as ReactElement<{ children: unknown[] }>
    expect(styleOf(box).pointerEvents).toBe('none')

    const nested = box.props.children.flat().find(
      (child): child is ReactElement<Parameters<typeof LayerRenderer>[0]> =>
        typeof child === 'object' && child !== null && (child as ReactElement<{ layer?: GuiLayer }>).props.layer?.id === 'vp',
    )!
    expect(styleOf(LayerRenderer(nested.props)).pointerEvents).toBe('auto')
  })
})

describe('LayerRenderer — conteneur sans réglage enregistré (3.10, BD-10)', () => {
  const container = (extra: Partial<GuiLayer> = {}) => ({ ...imageLayer(), type: 'container', ...extra }) as GuiLayer

  it('applique UNSET_FLEX, que l’inspecteur affiche : aucun écart, ligne, début', () => {
    const style = styleOf(LayerRenderer({ layer: container(), registry, mode: 'edit' }))
    expect(UNSET_FLEX).toMatchObject({ rowGap: 0, columnGap: 0, direction: 'row', justify: 'start', align: 'start', wrap: 'nowrap' })
    expect(style).toMatchObject({ display: 'flex', flexDirection: 'row', justifyContent: 'flex-start', alignItems: 'flex-start', flexWrap: 'nowrap', rowGap: 0, columnGap: 0 })
  })

  it('rend le même CSS avec ou sans flexProps égal à UNSET_FLEX', () => {
    const bare = styleOf(LayerRenderer({ layer: container(), registry, mode: 'edit' }))
    const explicit = styleOf(LayerRenderer({ layer: container({ flexProps: UNSET_FLEX }), registry, mode: 'edit' }))
    expect(bare).toEqual(explicit)
  })
})

describe('LayerRenderer — calque d’une autre vue (V.2)', () => {
  it('reste dans l’arbre, mais invisible : la compilation du titre le mesure toujours', () => {
    const box = LayerRenderer({ layer: imageLayer(), registry, mode: 'edit', silentLayerIds: new Set(['img1']) })
    expect(styleOf(box).visibility).toBe('hidden')
  })

  it('se peint normalement quand il n’est pas écarté', () => {
    const box = LayerRenderer({ layer: imageLayer(), registry, mode: 'edit', silentLayerIds: new Set(['autre']) })
    expect(styleOf(box).visibility).toBeUndefined()
  })
})