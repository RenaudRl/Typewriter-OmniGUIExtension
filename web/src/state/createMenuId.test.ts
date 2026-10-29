import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { LEGACY_PROFILE, setProfile } from '../net/health'

const request = vi.fn()
vi.mock('../net/wsClient', () => ({
  wsClient: { request: (...args: unknown[]) => request(...args), onStatus: () => () => {}, onEvent: () => () => {} },
}))

const { useEditorStore } = await import('./editorStore')

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-/

function createdId(): string {
  const [type, payload] = request.mock.calls[0] as [string, { menuData: { id: string } }]
  expect(type).toBe('createMenu')
  return payload.menuData.id
}

beforeEach(() => {
  request.mockReset()
  request.mockImplementation(async (type: string) => {
    if (type === 'createMenu') return { success: true }
    throw new Error('not needed here')
  })
  useEditorStore.setState({
    pages: [{ pageId: 'p', entries: [{ entryId: 'main_menu_abcdef', title: 't', type: 'open_gui' }] }] as never,
    saveError: null,
  })
})

afterEach(() => setProfile(LEGACY_PROFILE))

describe('id of a new menu', () => {
  it('is a slug with a short suffix on the public profile, accepted by the host pattern', async () => {
    setProfile({ kind: 'public', capabilities: new Set() })
    await useEditorStore.getState().createMenu('Main Menu', 'p', 'chest')

    expect(createdId()).toMatch(/^main_menu_[0-9a-f]{6}$/)
    expect(createdId()).not.toBe('main_menu_abcdef')
  })

  it('stays a UUID on the inherited profile', async () => {
    await useEditorStore.getState().createMenu('Main Menu', 'p', 'chest')

    expect(createdId()).toMatch(UUID)
  })

  it('shows the English text of a refusal code on the public profile', async () => {
    setProfile({ kind: 'public', capabilities: new Set() })
    request.mockImplementation(async () => ({ success: false, error: 'idTaken', message: 'raw' }))

    expect(await useEditorStore.getState().createMenu('Main Menu', 'p', 'chest')).toBeNull()
    expect(useEditorStore.getState().saveError).toBe('Another entry already uses this id.')
  })
})
