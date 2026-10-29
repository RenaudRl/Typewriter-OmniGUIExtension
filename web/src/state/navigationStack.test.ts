import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../net/wsClient', () => ({
  wsClient: { request: vi.fn(), onStatus: () => () => {}, onEvent: () => () => {} },
}))

const { useEditorStore } = await import('./editorStore')
import type { MenuDoc } from './editorStore'
import { resolveNavigation, slotNavigation } from '../model/navigation'

/**
 * Parcours de la page de recette : sommaire → E0 → retour. Le moteur empile l'écran quitté à chaque
 * `gui:open` ; `gui:back` le dépile, `gui:home` revient à l'entrée.
 */
const entry = (entryId: string) => ({ entryId, pageId: 'gui_recette_vitrine', name: entryId, containerType: 'CHEST_6_ROW' })

function openFrom(command: string, menu: string, stackDepth: number) {
  const item = { interactionList: [{ type: 'LEFT_CLICK', commands: [command] }] }
  const known = ['gui_vitrine_sommaire', 'gui_vitrine_e0', 'gui_vitrine_decale']
  return resolveNavigation(slotNavigation(item), {
    pool: [],
    pages: {},
    scrolls: {},
    ownLayoutId: menu,
    knownViewIds: new Set(),
    openableMenuIds: new Set(known),
    stackDepth,
    scrollViewports: {},
  })
}

function seed() {
  const doc = (entryId: string) => ({ entryId, pageId: 'gui_recette_vitrine', pool: [], layers: [], past: [], future: [] }) as unknown as MenuDoc
  useEditorStore.setState({
    pages: [{ pageId: 'gui_recette_vitrine', entries: ['gui_vitrine_sommaire', 'gui_vitrine_e0', 'gui_vitrine_decale'].map(entry) }] as never,
    docs: {
      gui_vitrine_sommaire: doc('gui_vitrine_sommaire'),
      gui_vitrine_e0: doc('gui_vitrine_e0'),
      gui_vitrine_decale: doc('gui_vitrine_decale'),
    },
    selectedMenu: { pageId: 'gui_recette_vitrine', entryId: 'gui_vitrine_sommaire' },
    navigationStack: [],
  })
}

const current = () => useEditorStore.getState().selectedMenu?.entryId
const depth = () => useEditorStore.getState().navigationStack.length

describe('pile de navigation de l’aperçu', () => {
  beforeEach(seed)

  it('entre dans un sous-menu, puis revient d’un cran', () => {
    const { pushNavigationMenu, popNavigationMenu } = useEditorStore.getState()

    pushNavigationMenu('gui_vitrine_e0')
    expect([current(), depth()]).toEqual(['gui_vitrine_e0', 1])

    popNavigationMenu(1)
    expect([current(), depth()]).toEqual(['gui_vitrine_sommaire', 0])
  })

  it('revient à l’écran d’entrée en un clic, quelle que soit la profondeur', () => {
    const { pushNavigationMenu, popNavigationMenu } = useEditorStore.getState()
    pushNavigationMenu('gui_vitrine_e0')
    pushNavigationMenu('gui_vitrine_decale')

    popNavigationMenu(depth())

    expect([current(), depth()]).toEqual(['gui_vitrine_sommaire', 0])
  })

  it('un bouton `gui:open` du sommaire ouvre le menu visé et un `gui:back` en revient', () => {
    const open = openFrom('gui:open gui_vitrine_e0', 'main', 0)
    expect(open.effect).toEqual({ kind: 'openMenu', entryId: 'gui_vitrine_e0' })

    const back = openFrom('gui:back', 'main', 1)
    expect(back.effect).toEqual({ kind: 'popMenu', depth: 1 })
  })
})
