import { z } from 'zod'
import { setClientJar } from './clientAssets'
import type { ClientAssetStore, StoredClientJar } from './clientAssetStore'
import { ClientJarError } from './clientJarError'
import { VERSION_PATH, extractWhitelisted } from './extractWhitelisted'
import { readPngSize } from './pngHeader'
import { blobZipSource } from './zipCentralDirectory'

/** Resolves when [bytes] is a PNG the platform can decode, rejects otherwise. Injected because Node has no `createImageBitmap`. */
export type PngDecoder = (bytes: Uint8Array) => Promise<void>

export const browserPngDecoder: PngDecoder = async (bytes) => {
  const bitmap = await createImageBitmap(new Blob([bytes], { type: 'image/png' }))
  bitmap.close()
}

export interface ImportDeps {
  store: ClientAssetStore
  decodePng?: PngDecoder
}

/** Σ width x height of the imported images; the vanilla jar holds about 5 Mpx, so this is three times that. */
export const MAX_TOTAL_PIXELS = 16 * 1024 * 1024

const VersionFile =z.object({ name: z.string().optional(), id: z.string().optional() })
const VERSION_LABEL = /^[\w .+-]{1,64}$/

/**
 * Imports the Minecraft client jar [file] chosen by the user: extracts the whitelisted entries, checks each image,
 * stores them and starts painting from them. The file is only read; no request is made.
 *
 * Nothing is stored unless every bound holds. Images are decoded one at a time, after ALL headers are known to be
 * small: a decoder never sees an oversized image and never holds more than one bitmap.
 *
 * @throws ClientJarError for any refusal; the previous import, if any, is then left untouched.
 */
export async function importClientJar(file: Blob, { store, decodePng = browserPngDecoder }: ImportDeps): Promise<StoredClientJar> {
  // Each image is measured the moment it is extracted: an oversized one, or one past the pixel budget, stops the sweep.
  let pixels = 0
  const extracted = await extractWhitelisted(blobZipSource(file), (name, bytes) => {
    if (!name.endsWith('.png')) return
    const { width, height } = readPngSize(bytes, name)
    pixels += width * height
    if (pixels > MAX_TOTAL_PIXELS) throw new ClientJarError('png-pixels-too-large', name)
  })
  const version = readVersion(extracted.get(VERSION_PATH))
  extracted.delete(VERSION_PATH)

  const images = [...extracted].filter(([name]) => name.endsWith('.png'))
  for (const [name, bytes] of images) {
    await decodePng(bytes).catch((cause) => {
      throw new ClientJarError('png-undecodable', name, { cause })
    })
  }

  const imported: StoredClientJar = { version, assets: extracted }
  await store.save(imported)
  setClientJar(imported)
  return imported
}

/** Puts back the jar imported on an earlier visit, if the browser still has it. */
export async function restoreClientJar(store: ClientAssetStore): Promise<void> {
  setClientJar(await store.load())
}

export async function forgetClientJar(store: ClientAssetStore): Promise<void> {
  await store.clear()
  setClientJar(null)
}

function readVersion(bytes: Uint8Array | undefined): string {
  if (!bytes) throw new ClientJarError('not-a-client-jar')
  try {
    const { name, id } = VersionFile.parse(JSON.parse(new TextDecoder().decode(bytes)))
    const label = (name ?? id ?? '').trim()
    if (VERSION_LABEL.test(label)) return label
  } catch (cause) {
    throw new ClientJarError('not-a-client-jar', undefined, { cause })
  }
  throw new ClientJarError('not-a-client-jar')
}
