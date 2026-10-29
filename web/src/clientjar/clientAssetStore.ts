import { ClientJarError } from './clientJarError'
import { MAX_TOTAL_BYTES, MAX_WHITELISTED_ENTRIES, isWhitelisted } from './extractWhitelisted'
import { readPngSize } from './pngHeader'

/** What an import leaves in the browser: the jar's version and the whitelisted entries, by entry name. */
export interface StoredClientJar {
  readonly version: string
  readonly assets: ReadonlyMap<string, Uint8Array>
}

/**
 * Where the imported textures live between visits. The jar always replaces the previous one as a whole, so a
 * reader never sees half of two imports. Nothing here reaches the network: the data stays in this browser.
 */
export interface ClientAssetStore {
  /** `null` when nothing is stored, or when what is stored is not a readable jar (an old schema, a damaged record). */
  load(): Promise<StoredClientJar | null>
  /** @throws ClientJarError `storage-unavailable` when the browser refuses to store. */
  save(jar: StoredClientJar): Promise<void>
  clear(): Promise<void>
}

const DATABASE = 'omnigui-client-assets'
const OBJECT_STORE = 'jar'
const CURRENT_KEY = 'current'

/**
 * What comes back from IndexedDB is not trusted any more than the jar it came from: the bounds of an import hold again
 * (whitelisted names, entry count, total bytes, PNG headers). A record that breaks one is as good as no record.
 */
function isStoredClientJar(value: unknown): value is StoredClientJar {
  if (typeof value !== 'object' || value === null) return false
  const { version, assets } = value as Partial<StoredClientJar>
  if (typeof version !== 'string' || !(assets instanceof Map) || assets.size > MAX_WHITELISTED_ENTRIES) return false

  let total = 0
  for (const [name, bytes] of assets) {
    if (typeof name !== 'string' || !isWhitelisted(name) || !(bytes instanceof Uint8Array)) return false
    total += bytes.length
    if (total > MAX_TOTAL_BYTES) return false
    if (name.endsWith('.png')) {
      try {
        readPngSize(bytes, name)
      } catch {
        return false
      }
    }
  }
  return true
}

/** The store backed by IndexedDB database `omnigui-client-assets`. [factory] is injected so tests need no browser. */
export function indexedDbClientAssetStore(factory: () => IDBFactory = () => indexedDB): ClientAssetStore {
  const openDatabase = () =>
    new Promise<IDBDatabase>((resolve, reject) => {
      const request = factory().open(DATABASE, 1)
      request.onupgradeneeded = () => request.result.createObjectStore(OBJECT_STORE)
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error)
    })

  /** Resolves once the transaction has committed, not merely once the request has been queued. */
  async function run<T>(mode: IDBTransactionMode, action: (store: IDBObjectStore) => IDBRequest<T>): Promise<T> {
    try {
      const database = await openDatabase()
      try {
        return await new Promise<T>((resolve, reject) => {
          const transaction = database.transaction(OBJECT_STORE, mode)
          const request = action(transaction.objectStore(OBJECT_STORE))
          transaction.oncomplete = () => resolve(request.result)
          transaction.onerror = () => reject(transaction.error)
          transaction.onabort = () => reject(transaction.error)
        })
      } finally {
        database.close()
      }
    } catch (error) {
      throw new ClientJarError('storage-unavailable', undefined, { cause: error })
    }
  }

  return {
    async load() {
      try {
        const stored: unknown = await run('readonly', (store) => store.get(CURRENT_KEY))
        if (isStoredClientJar(stored)) return stored
        // A record that cannot be trusted is forgotten, so the next visit does not read it again.
        if (stored !== undefined) await run('readwrite', (store) => store.delete(CURRENT_KEY))
        return null
      } catch {
        return null
      }
    },
    async save(jar) {
      await run('readwrite', (store) => store.put({ version: jar.version, assets: new Map(jar.assets) }, CURRENT_KEY))
    },
    async clear() {
      await run('readwrite', (store) => store.delete(CURRENT_KEY))
    },
  }
}

/** The store of this page: IndexedDB is only touched when one of its operations is called. */
export const browserClientAssetStore: ClientAssetStore = indexedDbClientAssetStore()
