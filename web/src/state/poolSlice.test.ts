import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { VOCABULARY_RETRY_DELAYS_MS } from '../model/vocabularyStatus'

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
    connection: 'connected',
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

  describe('relance après un échec (serveur encore en préparation)', () => {
    beforeEach(() => {
      vi.useFakeTimers()
      vi.spyOn(console, 'warn').mockImplementation(() => {})
    })
    afterEach(() => {
      vi.useRealTimers()
      vi.restoreAllMocks()
    })

    it('passe à ready quand une relance aboutit, sans rester sur failed entre-temps', async () => {
      request.mockRejectedValueOnce(new Error('timed out')).mockResolvedValue({ success: true, materials: ['STONE'] })
      const loading = useEditorStore.getState().loadVocabulary()
      await vi.advanceTimersByTimeAsync(VOCABULARY_RETRY_DELAYS_MS[0])
      await loading
      expect(request).toHaveBeenCalledTimes(2)
      expect(useEditorStore.getState().vocabularyStatus).toBe('ready')
      expect(useEditorStore.getState().vocabulary?.materials).toEqual(['STONE'])
    })

    it('passe à failed après les tentatives bornées, refus du serveur ou erreur réseau', async () => {
      request.mockRejectedValue(new Error('timed out'))
      const loading = useEditorStore.getState().loadVocabulary()
      await vi.advanceTimersByTimeAsync(VOCABULARY_RETRY_DELAYS_MS.reduce((sum, delay) => sum + delay, 0))
      await loading
      expect(request).toHaveBeenCalledTimes(VOCABULARY_RETRY_DELAYS_MS.length + 1)
      expect(useEditorStore.getState().vocabularyStatus).toBe('failed')
      expect(useEditorStore.getState().vocabulary).toBeNull()

      request.mockReset()
      request.mockResolvedValue({ success: false })
      const refused = useEditorStore.getState().loadVocabulary()
      await vi.advanceTimersByTimeAsync(VOCABULARY_RETRY_DELAYS_MS.reduce((sum, delay) => sum + delay, 0))
      await refused
      expect(useEditorStore.getState().vocabularyStatus).toBe('failed')
    })

    it('espace les tentatives de plus en plus', () => {
      expect([...VOCABULARY_RETRY_DELAYS_MS].sort((a, b) => a - b)).toEqual([...VOCABULARY_RETRY_DELAYS_MS])
      expect(new Set(VOCABULARY_RETRY_DELAYS_MS).size).toBe(VOCABULARY_RETRY_DELAYS_MS.length)
    })

    it('s’arrête quand la session se ferme, et laisse la reconnexion relancer le chargement', async () => {
      request.mockRejectedValue(new Error('timed out'))
      const loading = useEditorStore.getState().loadVocabulary()
      await vi.advanceTimersByTimeAsync(0)
      useEditorStore.setState({ connection: 'disconnected' })
      await vi.advanceTimersByTimeAsync(VOCABULARY_RETRY_DELAYS_MS[0])
      await loading
      expect(request).toHaveBeenCalledTimes(1)
      expect(useEditorStore.getState().vocabularyStatus).toBe('idle')

      useEditorStore.setState({ connection: 'connected' })
      request.mockResolvedValue({ success: true, materials: ['STONE'] })
      await useEditorStore.getState().loadVocabulary()
      expect(useEditorStore.getState().vocabularyStatus).toBe('ready')
    })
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
