import { ClientJarError } from './clientJarError'

/** A zip whose bytes are read by range, so a multi-hundred-megabyte jar is never loaded whole. */
export interface ZipSource {
  readonly size: number
  /** The bytes `[start, end)`; `end` never exceeds [size]. */
  read(start: number, end: number): Promise<Uint8Array>
}

export function blobZipSource(blob: Blob): ZipSource {
  return {
    size: blob.size,
    read: async (start, end) => new Uint8Array(await blob.slice(start, end).arrayBuffer()),
  }
}

export interface CentralEntry {
  /** Name as written in the directory; already checked by [isSafeEntryName]. */
  readonly name: string
  readonly method: typeof METHOD_STORED | typeof METHOD_DEFLATE
  readonly compressedSize: number
  /** Only a hint for a size check after reading: the extractor counts the real bytes itself. */
  readonly declaredSize: number
  readonly localHeaderOffset: number
}

export const METHOD_STORED = 0
export const METHOD_DEFLATE = 8

export const MAX_DIRECTORY_BYTES = 8 * 1024 * 1024
export const MAX_ENTRIES = 70_000
/** The end record sits in the last 22 bytes plus a comment of at most 65 535 bytes. */
export const EOCD_SEARCH_BYTES = 65_557

const EOCD_SIGNATURE = 0x06054b50
const ZIP64_LOCATOR_SIGNATURE = 0x07064b50
const CENTRAL_SIGNATURE = 0x02014b50
const EOCD_LENGTH = 22
const CENTRAL_HEADER_LENGTH = 46
const FLAG_ENCRYPTED = 0x1
const FLAG_STRONG_ENCRYPTION = 0x40
const MAX_16 = 0xffff
const MAX_32 = 0xffffffff

/** Refuses `..` anywhere, a backslash, a NUL, an absolute path or a drive letter: none occurs in a client jar. */
export function isSafeEntryName(name: string): boolean {
  if (name.length === 0 || name.includes('..') || name.includes('\\') || name.includes('\0')) return false
  return !name.startsWith('/') && !/^[A-Za-z]:/.test(name)
}

/** Reads and checks the central directory of [source]: every bound of the import that depends on the directory alone. */
export async function readCentralDirectory(source: ZipSource): Promise<CentralEntry[]> {
  const eocd = await findEndRecord(source)
  const bytes = await source.read(eocd.directoryOffset, eocd.directoryOffset + eocd.directorySize)
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  const decoder = new TextDecoder('utf-8')
  const entries: CentralEntry[] = []
  const seen = new Set<string>()

  // The end record counts on 16 bits, so a directory of 70 001 entries announces 4 465: the walk follows the
  // directory itself and the announced count is only checked against it afterwards.
  let position = 0
  while (position < bytes.length) {
    if (entries.length === MAX_ENTRIES) throw new ClientJarError('too-many-entries', String(MAX_ENTRIES + 1))
    if (position + CENTRAL_HEADER_LENGTH > bytes.length || view.getUint32(position, true) !== CENTRAL_SIGNATURE) {
      throw new ClientJarError('bad-directory')
    }
    const flags = view.getUint16(position + 8, true)
    const method = view.getUint16(position + 10, true)
    const compressedSize = view.getUint32(position + 20, true)
    const declaredSize = view.getUint32(position + 24, true)
    const nameLength = view.getUint16(position + 28, true)
    const extraLength = view.getUint16(position + 30, true)
    const commentLength = view.getUint16(position + 32, true)
    const localHeaderOffset = view.getUint32(position + 42, true)
    const next = position + CENTRAL_HEADER_LENGTH + nameLength + extraLength + commentLength
    if (next > bytes.length) throw new ClientJarError('bad-directory')

    const name = decoder.decode(bytes.subarray(position + CENTRAL_HEADER_LENGTH, position + CENTRAL_HEADER_LENGTH + nameLength))
    if (!isSafeEntryName(name)) throw new ClientJarError('unsafe-name', JSON.stringify(name.slice(0, 80)))
    if (seen.has(name)) throw new ClientJarError('duplicate-name', name)
    seen.add(name)
    if (compressedSize === MAX_32 || declaredSize === MAX_32 || localHeaderOffset === MAX_32) throw new ClientJarError('zip64', name)
    if ((flags & (FLAG_ENCRYPTED | FLAG_STRONG_ENCRYPTION)) !== 0) throw new ClientJarError('encrypted', name)
    if (method !== METHOD_STORED && method !== METHOD_DEFLATE) throw new ClientJarError('unsupported-method', `${name}: ${method}`)

    entries.push({ name, method, compressedSize, declaredSize, localHeaderOffset })
    position = next
  }
  if (entries.length % (MAX_16 + 1) !== eocd.announcedEntries) throw new ClientJarError('bad-directory')
  return entries
}

interface EndRecord {
  announcedEntries: number
  directorySize: number
  directoryOffset: number
}

async function findEndRecord(source: ZipSource): Promise<EndRecord> {
  const tailStart = Math.max(0, source.size - EOCD_SEARCH_BYTES)
  const tail = await source.read(tailStart, source.size)
  const view = new DataView(tail.buffer, tail.byteOffset, tail.byteLength)

  let at = tail.length - EOCD_LENGTH
  while (at >= 0 && !isEndRecordAt(view, at)) at--
  if (at < 0) throw new ClientJarError('eocd-not-found')

  const disk = view.getUint16(at + 4, true)
  const directoryDisk = view.getUint16(at + 6, true)
  const entriesOnDisk = view.getUint16(at + 8, true)
  const entryCount = view.getUint16(at + 10, true)
  const directorySize = view.getUint32(at + 12, true)
  const directoryOffset = view.getUint32(at + 16, true)

  // Locator first: a ZIP64 archive also carries 0xFFFF / 0xFFFFFFFF here, and "zip64" tells the author more than "bad".
  const hasLocator = at >= 20 && view.getUint32(at - 20, true) === ZIP64_LOCATOR_SIGNATURE
  if (hasLocator || entryCount === MAX_16 || directorySize === MAX_32 || directoryOffset === MAX_32) throw new ClientJarError('zip64')
  if (disk !== 0 || directoryDisk !== 0 || entriesOnDisk !== entryCount) throw new ClientJarError('multi-disk')
  if (directorySize > MAX_DIRECTORY_BYTES) throw new ClientJarError('directory-too-large', String(directorySize))
  if (directoryOffset + directorySize > tailStart + at) throw new ClientJarError('bad-directory')
  return { announcedEntries: entryCount, directorySize, directoryOffset }
}

/** An end record is only believed when its comment length reaches exactly the end of the file. */
function isEndRecordAt(view: DataView, at: number): boolean {
  return view.getUint32(at, true) === EOCD_SIGNATURE && at + EOCD_LENGTH + view.getUint16(at + 20, true) === view.byteLength
}
