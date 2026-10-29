import { beforeEach, describe, expect, it, vi } from 'vitest'

const request = vi.fn()
vi.mock('../net/wsClient', () => ({
  wsClient: { request: (...args: unknown[]) => request(...args), onStatus: () => () => {}, onEvent: () => () => {} },
}))

const { useEditorStore } = await import('./editorStore')
import type { MenuDoc } from './editorStore'
import type { PoolElement } from '../model/pool'

const layout = (id: string, caseName = 'simple'): PoolElement =>
  ({ case: caseName, value: { id, editorId: `e-${id}`, items: [] } }) as PoolElement

/** Un document minimal : seuls les champs que les actions de pool lisent. */
function seed(pool: PoolElement[]) {
  const doc = { entryId: 'm', pageId: 'p', pool, past: [], future: [], layers: [], dirty: false } as unknown as MenuDoc
  useEditorStore.setState({
    selectedMenu: { entryId: 'm', pageId: 'p' } as never,
    docs: { m: doc },
    saveError: null,
    vocabulary: null,
    vocabularyStatus: 'idle',
  })
}
const ids = () => useEditorStore.getState().docs.m.pool.map((element) => element.value.id)

describe('actions de pool', () => {
  beforeEach(() => seed([layout('main'), layout('list')]))

  it('refuse un layout dont l’identifiant existe déjà, et le dit', () => {
    useEditorStore.getState().addPoolLayout('simple', 'list')
    expect(ids()).toEqual(['main', 'list'])
    expect(useEditorStore.getState().saveError).toContain('« list » existe déjà')
  })

  it('crée un layout libre et le sélectionne', () => {
    useEditorStore.getState().addPoolLayout('simple', '  extra  ')
    expect(ids()).toEqual(['main', 'list', 'extra'])
    const selected = useEditorStore.getState().selectedLayoutId
    expect(useEditorStore.getState().docs.m.pool.find((element) => element.value.editorId === selected)?.value.id).toBe('extra')
  })

  it('ignore un identifiant vide', () => {
    useEditorStore.getState().addPoolLayout('simple', '   ')
    expect(ids()).toEqual(['main', 'list'])
  })

  it('crée une liste défilante sans collision d’identifiants', () => {
    seed([layout('list'), layout('list_items')])
    useEditorStore.getState().createScrollableList('list', 3)
    expect(ids()).toEqual(['list', 'list_items', 'list_items_2', 'list_2'])
  })

  it('l’assistant place la liste à l’écran et dit où (R4.7)', () => {
    seed([layout('list')])
    expect(useEditorStore.getState().createScrollableList('liste', 6)).toContain('devenu le layout principal')
    expect(useEditorStore.getState().docs.m.mainLayoutId).toBe('liste')
    const notice = useEditorStore.getState().createPaginatedList('pages', 2)
    expect(notice).toContain('pas encore à l’écran'.replace('’', "'"))
    expect(ids()).toEqual(['list', 'liste_items', 'liste', 'pages'])
  })

  it('refuse de renommer vers un identifiant pris', () => {
    useEditorStore.getState().renamePoolLayout('list', 'main')
    expect(ids()).toEqual(['main', 'list'])
    expect(useEditorStore.getState().saveError).toContain('« main » existe déjà')
  })
})

describe('chargement du vocabulaire', () => {
  beforeEach(() => {
    seed([])
    request.mockReset()
  })

  it('passe à ready sur une réponse valide', async () => {
    request.mockResolvedValue({ success: true, materials: ['STONE'] })
    await useEditorStore.getState().loadVocabulary()
    expect(useEditorStore.getState().vocabularyStatus).toBe('ready')
    expect(useEditorStore.getState().vocabulary?.materials).toEqual(['STONE'])
  })

  it('passe à failed sur un refus du serveur ou une erreur réseau', async () => {
    request.mockResolvedValue({ success: false })
    await useEditorStore.getState().loadVocabulary()
    expect(useEditorStore.getState().vocabularyStatus).toBe('failed')

    request.mockRejectedValue(new Error('coupure'))
    vi.spyOn(console, 'warn').mockImplementation(() => {})
    await useEditorStore.getState().loadVocabulary()
    expect(useEditorStore.getState().vocabularyStatus).toBe('failed')
    expect(useEditorStore.getState().vocabulary).toBeNull()
  })

  it('ne relance pas une seconde requête pendant le premier chargement', async () => {
    let release: (value: unknown) => void = () => {}
    request.mockReturnValue(new Promise((resolve) => { release = resolve }))
    const first = useEditorStore.getState().loadVocabulary()
    await useEditorStore.getState().loadVocabulary()
    expect(request).toHaveBeenCalledTimes(1)
    release({ success: true })
    await first
    expect(useEditorStore.getState().vocabularyStatus).toBe('ready')
  })
})
