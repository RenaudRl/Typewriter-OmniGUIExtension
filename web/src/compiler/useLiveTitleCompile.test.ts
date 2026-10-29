import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AssetRegistry } from '../assets/assetRegistry'
import type { ContainerMeta } from '../model/container'
import type { GuiLayer } from '../model/layers'

/**
 * Le hook est exécuté sans React : seul `useEffect` est remplacé, pour récupérer l'effet et le jouer
 * à la main. Le canevas dessine toujours les calques de base, donc la compilation ne dépend d'aucun
 * état prévisualisé (relecture du lot, 17/10).
 */

const effects: Array<() => void | (() => void)> = []
vi.mock('react', () => ({
  useEffect: (effect: () => void | (() => void)) => {
    effects.push(effect)
  },
}))

const setLiveCompile = vi.fn()
vi.mock('../state/editorStore', () => ({
  useEditorStore: (select: (state: { setLiveCompile: typeof setLiveCompile }) => unknown) => select({ setLiveCompile }),
}))

const compileTitle = vi.fn(() => ({ title: 'compilé' }))
vi.mock('./titleCompiler', () => ({ compileTitle: (...args: unknown[]) => (compileTitle as (...a: unknown[]) => unknown)(...args) }))

const { useLiveTitleCompile } = await import('./useLiveTitleCompile')

const layers = [] as GuiLayer[]
const registry = {} as AssetRegistry
const meta = {} as ContainerMeta

/** Rend le hook, joue son effet, laisse passer le débounce. */
function useHookAndFlush(entryId: string | null) {
  effects.length = 0
  useLiveTitleCompile(layers, registry, meta, 1, entryId)
  effects.forEach((effect) => effect())
  vi.advanceTimersByTime(500)
}

describe('compilation continue du titre', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.stubGlobal('window', { setTimeout: globalThis.setTimeout, clearTimeout: globalThis.clearTimeout })
    vi.stubGlobal('requestAnimationFrame', (callback: () => void) => {
      callback()
      return 1
    })
    vi.stubGlobal('cancelAnimationFrame', () => {})
    vi.stubGlobal('document', { getElementById: () => ({}) })
    compileTitle.mockClear()
    setLiveCompile.mockClear()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('compile le DOM du canevas', () => {
    useHookAndFlush('menu_1')
    expect(compileTitle).toHaveBeenCalledTimes(1)
    expect(setLiveCompile).toHaveBeenCalledWith({ title: 'compilé' }, {})
  })

  it('efface le résultat sans menu ouvert', () => {
    useHookAndFlush(null)
    expect(compileTitle).not.toHaveBeenCalled()
    expect(setLiveCompile).toHaveBeenCalledWith(null)
  })
})
