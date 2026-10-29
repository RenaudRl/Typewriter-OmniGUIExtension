import { ClientJarError } from './clientJarError'
import { METHOD_DEFLATE, readCentralDirectory, type CentralEntry, type ZipSource } from './zipCentralDirectory'

export const MAX_ENTRY_BYTES = 1024 * 1024
export const MAX_TOTAL_BYTES = 4 * 1024 * 1024
/** A vanilla jar holds about a thousand whitelisted entries; this leaves room for a few versions' growth. */
export const MAX_WHITELISTED_ENTRIES = 4096
/** The decompressor is fed this much at a time: one slice can inflate to ~1000x its size, so the slice bounds the peak. */
export const INFLATE_SLICE_BYTES = 16 * 1024

export const CONTAINER_PREFIX = 'assets/minecraft/textures/gui/container/'
export const FONT_PREFIX = 'assets/minecraft/textures/font/'
export const ITEM_PREFIX = 'assets/minecraft/textures/item/'
export const FONT_PROVIDERS_PATH = 'assets/minecraft/font/include/default.json'
export const VERSION_PATH = 'version.json'

const IMAGE_PREFIXES = [CONTAINER_PREFIX, FONT_PREFIX, ITEM_PREFIX]
const LOCAL_HEADER_SIGNATURE = 0x04034b50
const LOCAL_HEADER_LENGTH = 30
const LOCAL_EXTRA_SLACK = 256
const READ_WINDOW_BYTES = 256 * 1024

/**
 * What the editor can use from a client jar: the PNG textures under the three image prefixes, the font provider list
 * and `version.json`. Everything else (`.mcmeta`, sounds, classes) is skipped without being read.
 */
export function isWhitelisted(name: string): boolean {
  if (name === FONT_PROVIDERS_PATH || name === VERSION_PATH) return true
  return name.endsWith('.png') && IMAGE_PREFIXES.some((prefix) => name.startsWith(prefix))
}

/**
 * The bytes of every whitelisted entry of [source], by entry name.
 *
 * The central directory is trusted for WHERE an entry is, never for how big it is: a deflated entry is counted while
 * it is inflated (fed in [INFLATE_SLICE_BYTES] slices) and the stream is cancelled the moment it passes
 * [MAX_ENTRY_BYTES] or the running total passes [MAX_TOTAL_BYTES]. More than [MAX_WHITELISTED_ENTRIES] whitelisted
 * entries is refused before any is read. The local header must agree with the directory (same method, same name), which closes the
 * "two readers see two archives" trick.
 *
 * @throws ClientJarError for the first bound that breaks; nothing partial is returned.
 */
export async function extractWhitelisted(
  source: ZipSource,
  /** Called with each entry the moment it is extracted; throwing refuses the jar before the next entry is read. */
  onEntry?: (name: string, data: Uint8Array) => void,
): Promise<Map<string, Uint8Array>> {
  const wanted = (await readCentralDirectory(source))
    .filter((entry) => isWhitelisted(entry.name))
    .sort((a, b) => a.localHeaderOffset - b.localHeaderOffset)
  if (wanted.length > MAX_WHITELISTED_ENTRIES) throw new ClientJarError('too-many-entries', String(wanted.length))
  const nearby = windowed(source)
  const assets = new Map<string, Uint8Array>()
  let total = 0

  for (const entry of wanted) {
    const data = await readEntry(nearby, entry, MAX_TOTAL_BYTES - total)
    if (data.length !== entry.declaredSize) throw new ClientJarError('corrupt-entry', entry.name)
    total += data.length
    assets.set(entry.name, data)
    onEntry?.(entry.name, data)
  }
  return assets
}

/** Serves reads that fall in the last window from memory: a sweep over a jar's entries costs a few reads, not one per entry. */
function windowed(source: ZipSource): ZipSource {
  let window: { start: number; bytes: Uint8Array } | null = null
  return {
    size: source.size,
    read: async (start, end) => {
      if (!window || start < window.start || end > window.start + window.bytes.length) {
        window = { start, bytes: await source.read(start, Math.min(source.size, Math.max(end, start + READ_WINDOW_BYTES))) }
      }
      return window.bytes.subarray(start - window.start, end - window.start)
    },
  }
}

async function readEntry(source: ZipSource, entry: CentralEntry, totalBudget: number): Promise<Uint8Array> {
  if (entry.compressedSize > MAX_ENTRY_BYTES) throw new ClientJarError('entry-too-large', entry.name)
  const nameBytes = new TextEncoder().encode(entry.name)
  const headerLength = LOCAL_HEADER_LENGTH + nameBytes.length
  const start = entry.localHeaderOffset
  if (start + headerLength + entry.compressedSize > source.size) throw new ClientJarError('truncated', entry.name)

  // One read covers header and data in the usual case; a longer extra field costs a second read.
  const block = await source.read(start, Math.min(source.size, start + headerLength + LOCAL_EXTRA_SLACK + entry.compressedSize))
  const view = new DataView(block.buffer, block.byteOffset, block.byteLength)
  const sameName = nameBytes.every((byte, i) => block[LOCAL_HEADER_LENGTH + i] === byte)
  if (view.getUint32(0, true) !== LOCAL_HEADER_SIGNATURE || view.getUint16(8, true) !== entry.method || view.getUint16(26, true) !== nameBytes.length || !sameName) {
    throw new ClientJarError('name-mismatch', entry.name)
  }

  const dataStart = headerLength + view.getUint16(28, true)
  const dataEnd = dataStart + entry.compressedSize
  if (start + dataEnd > source.size) throw new ClientJarError('truncated', entry.name)
  const data = dataEnd <= block.length ? block.subarray(dataStart, dataEnd) : await source.read(start + dataStart, start + dataEnd)

  if (entry.method !== METHOD_DEFLATE) {
    if (data.length > totalBudget) throw new ClientJarError('total-too-large', entry.name)
    return data.slice() // detach from the over-read block
  }
  return inflateBounded(data, entry.name, totalBudget)
}

async function inflateBounded(compressed: Uint8Array, name: string, totalBudget: number): Promise<Uint8Array> {
  const limit = Math.min(MAX_ENTRY_BYTES, totalBudget)
  const stream = new DecompressionStream('deflate-raw')
  const writer = stream.writable.getWriter()
  const reader = stream.readable.getReader()
  const chunks: Uint8Array[] = []
  let length = 0

  // Fed by hand, slice by slice: a piped Blob hands over up to 1 MiB at once and the decompressor queues all of its
  // output before the loop below gets to look at it. A failure here also fails the read, which is where it is reported.
  const feeding = (async () => {
    for (let at = 0; at < compressed.length; at += INFLATE_SLICE_BYTES) {
      await writer.ready
      await writer.write(compressed.subarray(at, at + INFLATE_SLICE_BYTES))
    }
    await writer.close()
  })().catch(() => {})

  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      length += value.length
      if (length > limit) throw new ClientJarError(length > MAX_ENTRY_BYTES ? 'entry-too-large' : 'total-too-large', name)
      chunks.push(value)
    }
  } catch (error) {
    await Promise.allSettled([writer.abort(), reader.cancel()])
    await feeding
    if (error instanceof ClientJarError) throw error
    throw new ClientJarError('corrupt-entry', name, { cause: error })
  }
  await feeding

  const data = new Uint8Array(length)
  let at = 0
  for (const chunk of chunks) {
    data.set(chunk, at)
    at += chunk.length
  }
  return data
}
