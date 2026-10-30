import { beforeEach, describe, expect, it, vi } from 'vitest'

const request = vi.fn()
const sessionExpired = vi.fn()
const closeSession = vi.fn(async () => {})
const handlers = new Map<string, (data: unknown) => void>()
vi.mock('../net/wsClient', () => ({
  wsClient: {
    request: (...args: unknown[]) => request(...args),
    sessionExpired: () => sessionExpired(),
    on: (event: string, handler: (data: unknown) => void) => {
      handlers.set(event, handler)
      return () => handlers.delete(event)
    },
    onStatusChange: () => () => {},
    connect: () => {},
  },
}))
vi.mock('../net/session', () => ({ closeSession: () => closeSession() }))

const { useEditorStore } = await import('./editorStore')

describe('Sign out', () => {
  beforeEach(() => {
    request.mockReset()
    sessionExpired.mockReset()
    closeSession.mockClear()
  })

  it('closes the session, then forgets the menus and documents the session had loaded', async () => {
    useEditorStore.setState({
      pages: [{ pageId: 'p', entries: [{ entryId: 'm', title: 't', type: 'open_gui' }] }] as never,
      selectedMenu: { pageId: 'p', entryId: 'm' } as never,
      docs: { m: { entryId: 'm' } } as never,
      assetsLoaded: true,
    })

    await useEditorStore.getState().signOut()

    expect(closeSession).toHaveBeenCalledOnce()
    expect(sessionExpired).toHaveBeenCalledOnce()
    const state = useEditorStore.getState()
    expect(state.pages).toEqual([])
    expect(state.selectedMenu).toBeNull()
    expect(state.docs).toEqual({})
    expect(state.assetsLoaded).toBe(false)
  })
})

describe('guiAssetsUpdate', () => {
  it('reloads the vanilla overrides too, since a pack rebuild (/iazip) pushes it', async () => {
    useEditorStore.getState().bootstrap()
    request.mockResolvedValueOnce({ success: true, overrides: { 'gui/container/stonecutter': 'minecraft:x' } })

    handlers.get('guiAssetsUpdate')?.({ assets: [] })
    await vi.waitFor(() => expect(request).toHaveBeenCalledWith('fetchVanillaOverrides', {}))
  })
})
