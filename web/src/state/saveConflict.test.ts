import { beforeEach, describe, expect, it, vi } from 'vitest'

const request = vi.fn()
vi.mock('../net/wsClient', () => ({
  wsClient: { request: (...args: unknown[]) => request(...args), onStatus: () => () => {}, onEvent: () => () => {} },
}))

const { useEditorStore } = await import('./editorStore')
import type { MenuDoc } from './editorStore'

const SETTINGS = { guiType: null, containerType: null, size: null, autoRefreshTicks: null, baseMenuId: null }

/** Un menu dont ce client a changé `note` ; la base dit `note: 'base'`. */
function seed() {
  const baseline = { id: 'm', type: 'open_gui', note: 'base', autre: 'base' }
  const doc = {
    entryId: 'm', pageId: 'p', past: [], future: [], dirty: true,
    rawEntry: { ...baseline, note: 'mien' }, baselineRawEntry: baseline,
    layers: [], baselineLayers: [], pool: [], baselinePool: [], mainLayoutId: null, baselineMainLayoutId: null,
    settings: SETTINGS, baselineSettings: SETTINGS, states: {}, baselineStates: {}, statesStatus: 'pending',
    hadServerStates: false, validation: { errors: [], warnings: [] }, inheritedPool: [], inheritedOwners: {}, templates: [],
  } as unknown as MenuDoc
  useEditorStore.setState({
    selectedMenu: { entryId: 'm', pageId: 'p' } as never,
    docs: { m: doc },
    pages: [{ pageId: 'p', entries: [{ entryId: 'm', title: 't', type: 'open_gui' }] }] as never,
    saveError: null,
    liveCompile: null,
    assetsLoaded: true,
  })
}

describe('titre compilé après la suppression du dernier calque (BD-04)', () => {
  beforeEach(() => request.mockReset())

  it('vide le titre que le serveur détient, même si la liste chargée le croit vide', async () => {
    seed()
    const doc = useEditorStore.getState().docs.m
    const baseline = { id: 'm', type: 'open_gui', title: '<gui_line>A</gui_line>', _compiled_font_providers: [] }
    useEditorStore.setState({
      docs: { m: { ...doc, rawEntry: baseline, baselineRawEntry: baseline } },
      pages: [{ pageId: 'p', entries: [{ entryId: 'm', title: '', type: 'open_gui' }] }] as never,
      liveCompile: { title: '', titleEscaped: '', elementCount: 0, fontProviders: [], warnings: [], guiLineLayerIds: [] } as never,
    })
    request.mockResolvedValueOnce({ success: true })
    await useEditorStore.getState().saveDoc()
    const [, payload] = request.mock.calls[0] as [string, { patch: unknown[] }]
    expect(payload.patch).toContainEqual({ op: 'add', path: '/title', value: '' })
    expect(payload.patch).toContainEqual({ op: 'remove', path: '/_compiled_font_providers' })
  })

  it('ne touche pas au titre tant que le registre d’assets n’est pas chargé', async () => {
    seed()
    const doc = useEditorStore.getState().docs.m
    const baseline = { id: 'm', type: 'open_gui', title: '<gui_line>A</gui_line>', _compiled_font_providers: [] }
    useEditorStore.setState({
      docs: { m: { ...doc, rawEntry: { ...baseline, note: 'mien' }, baselineRawEntry: baseline } },
      liveCompile: { title: '', titleEscaped: '', elementCount: 0, fontProviders: [], warnings: [], guiLineLayerIds: [] } as never,
      assetsLoaded: false,
    })
    request.mockResolvedValueOnce({ success: true })
    await useEditorStore.getState().saveDoc()
    const [, payload] = request.mock.calls[0] as [string, { patch: { path: string }[] }]
    expect(payload.patch.filter((op) => op.path === '/title' || op.path === '/_compiled_font_providers')).toEqual([])
  })
})

describe('sauvegarde concurrente (R3.7)', () => {
  beforeEach(() => {
    request.mockReset()
    seed()
  })

  it('garde le patch par un test sur la valeur de la base', async () => {
    request.mockResolvedValueOnce({ success: true })
    await useEditorStore.getState().saveDoc()
    expect(useEditorStore.getState().saveError).toBeNull()
    const [route, payload] = request.mock.calls[0] as [string, { patch: unknown[] }]
    expect(route).toBe('patchMenu')
    expect(payload.patch[0]).toEqual({ op: 'test', path: '/note', value: 'base' })
    const doc = useEditorStore.getState().docs.m
    expect(doc.baselineRawEntry.note).toBe('mien')
    expect(doc.dirty).toBe(false)
  })

  it('sur conflit : rien d’écrasé, base resynchronisée, bannière qui nomme le champ', async () => {
    request
      .mockResolvedValueOnce({ success: false, error: 'conflict', conflicts: ['/note'] })
      .mockResolvedValueOnce({ success: true, entry: { id: 'm', type: 'open_gui', note: 'autre client', autre: 'change' } })
    await useEditorStore.getState().saveDoc()

    expect(request.mock.calls.map(([route]) => route)).toEqual(['patchMenu', 'fetchMenu'])
    const state = useEditorStore.getState()
    expect(state.saveError).toContain('Entrée modifiée ailleurs (champs : note)')
    const doc = state.docs.m
    expect(doc.baselineRawEntry).toEqual({ id: 'm', type: 'open_gui', note: 'autre client', autre: 'change' })
    // Le champ modifié ici reste le sien ; celui qu'il n'a pas touché suit le serveur.
    expect(doc.rawEntry.note).toBe('mien')
    expect(doc.rawEntry.autre).toBe('change')
    expect(doc.dirty).toBe(true)

    // Réenregistrer impose le champ, en connaissance de cause : le test porte la valeur du serveur.
    request.mockResolvedValueOnce({ success: true })
    await useEditorStore.getState().saveDoc()
    const [, payload] = request.mock.calls[2] as [string, { patch: unknown[] }]
    expect(payload.patch).toEqual([
      { op: 'test', path: '/note', value: 'autre client' },
      { op: 'replace', path: '/note', value: 'mien' },
    ])
  })
})

describe('édition pendant l’aller-retour de sauvegarde (F-04)', () => {
  beforeEach(() => {
    request.mockReset()
    seed()
  })

  /** Lance la sauvegarde, modifie les calques pendant que `patchMenu` est en vol, puis rend la réponse. */
  async function editWhileSaving(response: unknown) {
    let answer!: (value: unknown) => void
    request.mockReturnValueOnce(new Promise((resolve) => { answer = resolve }))
    const saving = useEditorStore.getState().saveDoc()
    const sent = useEditorStore.getState().docs.m
    const edited = [{ id: 'ajout-pendant-l-envoi' }] as never
    useEditorStore.setState({ docs: { m: { ...sent, layers: edited, dirty: true } } })
    answer(response)
    await saving
    return { edited, sent }
  }

  it('ne perd pas l’édition faite pendant l’envoi, garde la base envoyée et reste modifié', async () => {
    const { edited } = await editWhileSaving({ success: true })
    const doc = useEditorStore.getState().docs.m
    expect(doc.layers).toBe(edited)
    expect(doc.baselineLayers).toEqual([])
    expect(doc.baselineRawEntry.note).toBe('mien')
    expect(doc.dirty).toBe(true)
  })

  it('garde aussi l’édition quand le serveur rejette sur validation', async () => {
    const issue = { code: 'X', message: 'invalide', path: '' }
    const { edited } = await editWhileSaving({ success: false, message: 'refusé', validation: { errors: [issue], warnings: [] } })
    const doc = useEditorStore.getState().docs.m
    expect(doc.layers).toBe(edited)
    expect(doc.dirty).toBe(true)
    expect(doc.validation.errors).toHaveLength(1)
  })

  it('garde aussi l’édition quand la base est resynchronisée après un conflit', async () => {
    request.mockResolvedValueOnce({ success: true, entry: { id: 'm', type: 'open_gui', note: 'autre', autre: 'base' } })
    const { edited } = await editWhileSaving({ success: false, error: 'conflict', conflicts: ['/note'] })
    const doc = useEditorStore.getState().docs.m
    expect(doc.layers).toBe(edited)
    expect(doc.dirty).toBe(true)
  })
})

describe('états chargés pendant l’aller-retour de sauvegarde (L-06)', () => {
  beforeEach(() => {
    request.mockReset()
    seed()
  })

  it('garde les états du serveur comme base : la sauvegarde suivante ne les réécrit pas', async () => {
    let answer!: (value: unknown) => void
    request.mockReturnValueOnce(new Promise((resolve) => { answer = resolve }))
    const saving = useEditorStore.getState().saveDoc()

    // Les états arrivent pendant que `patchMenu` est en vol.
    request.mockResolvedValueOnce({ success: true, states: { vip: { name: 'VIP', priority: 1 } } })
    await useEditorStore.getState().loadStates('m')
    answer({ success: true })
    await saving

    const doc = useEditorStore.getState().docs.m
    expect(doc.statesStatus).toBe('loaded')
    expect(doc.baselineStates).toBe(doc.states)
    expect(doc.hadServerStates).toBe(true)
    expect(doc.dirty).toBe(false)
  })
})

describe('échec du chargement des états (F-02)', () => {
  beforeEach(() => {
    request.mockReset()
    seed()
  })

  it('une sauvegarde après un fetchMenuStates en échec n’écrit jamais _gui_states', async () => {
    request.mockRejectedValueOnce(new Error('délai dépassé'))
    await useEditorStore.getState().loadStates('m')

    request.mockResolvedValueOnce({ success: true })
    await useEditorStore.getState().saveDoc()

    const [route, payload] = request.mock.calls[1] as [string, { patch: { path: string }[] }]
    expect(route).toBe('patchMenu')
    expect(payload.patch.length).toBeGreaterThan(0)
    expect(payload.patch.filter((op) => op.path.startsWith('/_gui_states'))).toEqual([])
  })
})
