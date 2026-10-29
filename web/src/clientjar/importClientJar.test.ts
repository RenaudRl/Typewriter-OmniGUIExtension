import { IDBFactory } from 'fake-indexeddb'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { getClientJar, setClientJar } from './clientAssets'
import { indexedDbClientAssetStore, type ClientAssetStore, type StoredClientJar } from './clientAssetStore'
import { ClientJarError } from './clientJarError'
import { MAX_WHITELISTED_ENTRIES } from './extractWhitelisted'
import { MAX_TOTAL_PIXELS, forgetClientJar, importClientJar, restoreClientJar } from './importClientJar'
import { buildZip, pngHeader, type ZipEntrySpec } from './syntheticZip'

const CONTAINER = 'assets/minecraft/textures/gui/container/furnace.png'
const ITEM = 'assets/minecraft/textures/item/apple.png'
const FONT = 'assets/minecraft/textures/font/ascii.png'
const PROVIDERS = 'assets/minecraft/font/include/default.json'

const text = (value: string) => new TextEncoder().encode(value)

/** A jar made up for the test: right layout, nothing from Mojang. */
const ownJar = (extra: ZipEntrySpec[] = []): ZipEntrySpec[] => [
  { name: 'version.json', data: text('{"id":"9.9.9-test","name":"9.9.9-test"}') },
  { name: CONTAINER, data: pngHeader(176, 166) },
  { name: ITEM, data: pngHeader(16, 16) },
  { name: FONT, data: pngHeader(128, 128) },
  { name: PROVIDERS, data: text('{"providers":[]}') },
  { name: 'assets/minecraft/sounds/click.ogg', data: new Uint8Array(2000) },
  { name: 'assets/minecraft/textures/item/clock.png.mcmeta', data: text('{}') },
  { name: 'net/minecraft/client/Main.class', data: new Uint8Array(3000) },
  ...extra,
]

const jarFile = async (entries: ZipEntrySpec[]) => new Blob([await buildZip(entries)])

function memoryStore(): ClientAssetStore & { saved: StoredClientJar | null } {
  const store = {
    saved: null as StoredClientJar | null,
    load: async () => store.saved,
    save: async (jar: StoredClientJar) => {
      store.saved = jar
    },
    clear: async () => {
      store.saved = null
    },
  }
  return store
}

const decodeAll = () => vi.fn(async () => {})

afterEach(() => {
  setClientJar(null)
  vi.unstubAllGlobals()
})

describe('importClientJar', () => {
  it('stores the whitelisted entries and the version of an own jar, then forgets them', async () => {
    const store = memoryStore()

    const imported = await importClientJar(await jarFile(ownJar()), { store, decodePng: decodeAll() })

    expect(imported.version).toBe('9.9.9-test')
    expect([...imported.assets.keys()].sort()).toEqual([CONTAINER, FONT, ITEM, PROVIDERS].sort())
    expect(store.saved).toBe(imported)
    expect(getClientJar()?.version).toBe('9.9.9-test')
    expect(getClientJar()?.bytes(PROVIDERS)).toEqual(text('{"providers":[]}'))
    expect(getClientJar()?.containerUrl('furnace.png')).toMatch(/^blob:/)
    expect(getClientJar()?.itemUrl('APPLE')).toMatch(/^blob:/)
    expect(getClientJar()?.itemUrl('stone')).toBeNull()

    await forgetClientJar(store)

    expect(store.saved).toBeNull()
    expect(getClientJar()).toBeNull()
  })

  it('makes no request while importing', async () => {
    const requests = vi.fn(() => {
      throw new Error('network used during the import')
    })
    vi.stubGlobal('fetch', requests)
    vi.stubGlobal('XMLHttpRequest', requests)
    vi.stubGlobal('WebSocket', requests)
    vi.stubGlobal('EventSource', requests)
    vi.stubGlobal('navigator', { sendBeacon: requests })

    await importClientJar(await jarFile(ownJar()), { store: memoryStore(), decodePng: decodeAll() })
    getClientJar()?.containerUrl('furnace.png')

    expect(requests).not.toHaveBeenCalled()
  })

  it('refuses an image too tall before any decoder sees it, and stores nothing', async () => {
    const store = memoryStore()
    const decodePng = decodeAll()

    const attempt = importClientJar(await jarFile(ownJar([{ name: 'assets/minecraft/textures/item/tall.png', data: pngHeader(1, 100_000) }])), { store, decodePng })

    await expect(attempt).rejects.toMatchObject({ code: 'png-too-large' })
    expect(decodePng).not.toHaveBeenCalled()
    expect(store.saved).toBeNull()
    expect(getClientJar()).toBeNull()
  })

  it('measures each image as it is extracted: a too-tall one is refused before the entries after it are read', async () => {
    const tall = { name: 'assets/minecraft/textures/item/tall.png', data: pngHeader(1, 100_000) }
    const broken = { name: 'assets/minecraft/textures/item/broken.png', data: pngHeader(1, 1), declaredSize: 1 } // corrupt-entry if it were read

    await expect(importClientJar(await jarFile([ownJar()[0], tall, broken]), { store: memoryStore(), decodePng: decodeAll() })).rejects.toMatchObject({
      code: 'png-too-large',
    })
  })

  it('refuses images past the total pixel budget, each one being within bounds', async () => {
    const side = Math.floor(Math.sqrt(MAX_TOTAL_PIXELS / 16)) // 16 of them fill the budget exactly
    const square = (count: number) => Array.from({ length: count }, (_, i) => ({ name: `assets/minecraft/textures/item/p${i}.png`, data: pngHeader(side, side) }))
    const store = memoryStore()

    await expect(importClientJar(await jarFile([ownJar()[0], ...square(17)]), { store, decodePng: decodeAll() })).rejects.toMatchObject({
      code: 'png-pixels-too-large',
    })
    expect(store.saved).toBeNull()
    await expect(importClientJar(await jarFile([ownJar()[0], ...square(16)]), { store, decodePng: decodeAll() })).resolves.toBeDefined()
  })

  it('refuses an image the decoder cannot read, and keeps the previous import', async () => {
    const store = memoryStore()
    await importClientJar(await jarFile(ownJar()), { store, decodePng: decodeAll() })
    const previous = store.saved

    const attempt = importClientJar(await jarFile(ownJar()), {
      store,
      decodePng: async () => {
        throw new Error('corrupt image')
      },
    })

    await expect(attempt).rejects.toMatchObject({ code: 'png-undecodable' })
    expect(store.saved).toBe(previous)
    expect(getClientJar()?.version).toBe('9.9.9-test')
  })

  it('decodes one image at a time', async () => {
    let running = 0
    let peak = 0
    const decodePng = async () => {
      running++
      peak = Math.max(peak, running)
      await Promise.resolve()
      running--
    }

    await importClientJar(await jarFile(ownJar()), { store: memoryStore(), decodePng })

    expect(peak).toBe(1)
  })

  it.each([
    ['no version.json', ownJar().slice(1)],
    ['an unreadable version.json', [{ name: 'version.json', data: text('not json') }, ...ownJar().slice(1)]],
    ['a version name with markup', [{ name: 'version.json', data: text('{"name":"<img src=x>"}') }, ...ownJar().slice(1)]],
  ])('refuses a jar with %s', async (_label, entries) => {
    await expect(importClientJar(await jarFile(entries), { store: memoryStore(), decodePng: decodeAll() })).rejects.toMatchObject({
      code: 'not-a-client-jar',
    })
  })

  it('refuses a file that is not a zip', async () => {
    await expect(importClientJar(new Blob([text('hello')]), { store: memoryStore() })).rejects.toBeInstanceOf(ClientJarError)
  })
})

describe('indexedDbClientAssetStore', () => {
  const freshStore = () => {
    const factory = new IDBFactory()
    return indexedDbClientAssetStore(() => factory)
  }

  it('keeps an imported jar across page loads, replaces it whole, and forgets it', async () => {
    const factory = new IDBFactory()
    const store = indexedDbClientAssetStore(() => factory)
    await importClientJar(await jarFile(ownJar()), { store, decodePng: decodeAll() })
    setClientJar(null)

    await restoreClientJar(indexedDbClientAssetStore(() => factory))

    expect(getClientJar()?.version).toBe('9.9.9-test')
    expect(getClientJar()?.bytes(ITEM)).toEqual(pngHeader(16, 16))

    await importClientJar(await jarFile([ownJar()[0], { name: ITEM, data: pngHeader(32, 32) }]), { store, decodePng: decodeAll() })
    const replaced = await store.load()
    expect([...replaced!.assets.keys()]).toEqual([ITEM])

    await forgetClientJar(store)
    expect(await store.load()).toBeNull()
  })

  it('answers null when nothing is stored', async () => {
    expect(await freshStore().load()).toBeNull()
  })

  it('answers null for a record it does not understand', async () => {
    const factory = new IDBFactory()
    const open = factory.open('omnigui-client-assets', 1)
    open.onupgradeneeded = () => open.result.createObjectStore('jar')
    const database = await new Promise<IDBDatabase>((resolve) => {
      open.onsuccess = () => resolve(open.result)
    })
    await new Promise<void>((resolve) => {
      const transaction = database.transaction('jar', 'readwrite')
      transaction.objectStore('jar').put({ version: 3, assets: 'nope' }, 'current')
      transaction.oncomplete = () => resolve()
    })
    database.close()

    expect(await indexedDbClientAssetStore(() => factory).load()).toBeNull()
  })

  describe('a stored record is checked again on load, and forgotten when it breaks a bound', () => {
    async function rawRecord(factory: IDBFactory, put?: unknown): Promise<unknown> {
      const open = factory.open('omnigui-client-assets', 1)
      open.onupgradeneeded = () => open.result.createObjectStore('jar')
      const database = await new Promise<IDBDatabase>((resolve) => {
        open.onsuccess = () => resolve(open.result)
      })
      const request = await new Promise<IDBRequest>((resolve) => {
        const transaction = database.transaction('jar', put === undefined ? 'readonly' : 'readwrite')
        const request = put === undefined ? transaction.objectStore('jar').get('current') : transaction.objectStore('jar').put(put, 'current')
        transaction.oncomplete = () => resolve(request)
      })
      database.close()
      return request.result
    }

    const png = (width: number, height: number) => pngHeader(width, height)
    const tooMany = new Map(Array.from({ length: MAX_WHITELISTED_ENTRIES + 1 }, (_, i) => [`assets/minecraft/textures/item/i${i}.png`, png(1, 1)]))
    const bigPng = () => Object.assign(new Uint8Array(900 * 1024), png(1, 1)) // a valid header, then padding
    const tooBig = new Map(Array.from({ length: 5 }, (_, i) => [`assets/minecraft/textures/item/b${i}.png`, bigPng()]))

    it.each([
      ['a name outside the whitelist', new Map([['assets/minecraft/textures/block/stone.png', png(16, 16)]])],
      ['a name that is not a png of the whitelist', new Map([['net/minecraft/client/Main.class', new Uint8Array(4)]])],
      ['an image whose header is not a png', new Map([[ITEM, new Uint8Array(40)]])],
      ['an image too tall', new Map([[ITEM, png(1, 100_000)]])],
      ['more entries than the cap', tooMany],
      ['more than 4 MiB of bytes', tooBig],
    ])('ignores and forgets a record with %s', async (_label, assets) => {
      const factory = new IDBFactory()
      await rawRecord(factory, { version: '1', assets })
      const store = indexedDbClientAssetStore(() => factory)

      expect(await store.load()).toBeNull()
      expect(await rawRecord(factory)).toBeUndefined()
    })

    it('still loads a record that keeps every bound', async () => {
      const factory = new IDBFactory()
      await rawRecord(factory, { version: '1', assets: new Map([[ITEM, png(16, 16)], [PROVIDERS, text('{"providers":[]}')]]) })

      expect((await indexedDbClientAssetStore(() => factory).load())?.version).toBe('1')
    })
  })

  it('reports storage-unavailable when the browser has no IndexedDB', async () => {
    const store = indexedDbClientAssetStore(() => {
      throw new Error('IndexedDB is not defined')
    })

    await expect(store.save({ version: '1', assets: new Map() })).rejects.toMatchObject({ code: 'storage-unavailable' })
    expect(await store.load()).toBeNull()
  })
})
