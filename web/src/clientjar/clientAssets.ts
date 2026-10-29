import { useSyncExternalStore } from 'react'
import type { StoredClientJar } from './clientAssetStore'
import { CONTAINER_PREFIX, ITEM_PREFIX } from './extractWhitelisted'

/**
 * The imported jar as the renderers read it: bytes by entry name, and a `blob:` URL for an image the first time
 * something paints it (a jar holds over a thousand item icons and a page paints a handful).
 */
export class LoadedClientJar {
  private readonly urls = new Map<string, string>()

  constructor(private readonly stored: StoredClientJar) {}

  get version(): string {
    return this.stored.version
  }

  /** The raw entry (a font sheet, `default.json`), or `undefined` when the jar does not hold it. */
  bytes(path: string): Uint8Array | undefined {
    return this.stored.assets.get(path)
  }

  /** A `blob:` URL for a PNG entry, or `null` when the jar does not hold it. Valid until the jar is replaced or forgotten. */
  imageUrl(path: string): string | null {
    const known = this.urls.get(path)
    if (known) return known
    const bytes = this.stored.assets.get(path)
    if (!bytes) return null
    const url = URL.createObjectURL(new Blob([bytes], { type: 'image/png' }))
    this.urls.set(path, url)
    return url
  }

  /** The background of a vanilla container, by file name (`generic_54.png`). */
  containerUrl(key: string): string | null {
    return this.imageUrl(CONTAINER_PREFIX + key)
  }

  /** The flat icon of an item or material id (`apple`); blocks have no item texture, so they come back `null`. */
  itemUrl(material: string): string | null {
    return this.imageUrl(`${ITEM_PREFIX}${material.toLowerCase()}.png`)
  }

  dispose(): void {
    this.urls.forEach((url) => URL.revokeObjectURL(url))
    this.urls.clear()
  }
}

// ─── The jar of this page load ──────────────────────────────────────────

let current: LoadedClientJar | null = null
const listeners = new Set<() => void>()

export const getClientJar = (): LoadedClientJar | null => current

/** Replaces the jar the page paints from (`null` forgets it). The previous jar's URLs are revoked. */
export function setClientJar(stored: StoredClientJar | null): void {
  const previous = current
  current = stored ? new LoadedClientJar(stored) : null
  previous?.dispose()
  listeners.forEach((listener) => listener())
}

export function onClientJarChange(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** The jar to paint from, re-read whenever an import or a forget changes it. */
export function useClientJar(): LoadedClientJar | null {
  return useSyncExternalStore(onClientJarChange, getClientJar, getClientJar)
}
