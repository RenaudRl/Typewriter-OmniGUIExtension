import { describe, expect, it, vi } from 'vitest'

const request = vi.fn()
vi.mock('../net/wsClient', () => ({
  wsClient: { request: (...args: unknown[]) => request(...args), on: () => () => {}, onStatusChange: () => () => {} },
}))

const { useEditorStore } = await import('./editorStore')
const { serializePool } = await import('../model/pool')

const STAGED_POOL = [{ case: 'simple', value: { id: 'main', items: [{ x: 0, y: 0 }] } }]

describe('opening a menu without editor ids (L7 bench)', () => {
  it('sends only reads, gives the ids locally, keeps the staged pool as baseline, and asks for no migration', async () => {
    request.mockImplementation(async (type: string) =>
      type === 'fetchMenu'
        ? {
            success: true,
            entry: { id: 'm', type: 'open_gui', layoutPool: STAGED_POOL },
            templates: [],
            needsMigration: true,
            migrationReason: 'missingIds',
          }
        : { success: false },
    )
    useEditorStore.setState({ docs: {}, selectedMenu: { pageId: 'p', entryId: 'm' } as never })

    await useEditorStore.getState().loadDoc('p', 'm')

    const sent = request.mock.calls.map(([type]) => type as string)
    expect(sent).toContain('fetchMenu')
    expect(sent.filter((type) => /^(update|save|create|delete|migrate|publish)/i.test(type))).toEqual([])
    const doc = useEditorStore.getState().docs.m
    expect(serializePool(doc.baselinePool)).toEqual(STAGED_POOL)
    const layout = doc.pool[0].value as unknown as { editorId?: string; items: { editorId?: string }[] }
    expect(layout.editorId).toBeTruthy()
    expect(layout.items[0].editorId).toBeTruthy()
    expect(doc.needsMigration).toBe(false)
    expect(doc.dirty).toBe(false)
  })
})
