import { describe, expect, it } from 'vitest'
import { ClientJarError, type ClientJarErrorCode } from './clientJarError'
import { buildZip, type ZipEntrySpec, type ZipOptions } from './syntheticZip'
import { EOCD_SEARCH_BYTES, blobZipSource, isSafeEntryName, readCentralDirectory, type ZipSource } from './zipCentralDirectory'

const ITEM = 'assets/minecraft/textures/item/apple.png'

async function directoryOf(entries: ZipEntrySpec[], options?: ZipOptions) {
  return readCentralDirectory(blobZipSource(new Blob([await buildZip(entries, options)])))
}

async function refusalOf(attempt: Promise<unknown>): Promise<ClientJarErrorCode> {
  const error = await attempt.then(
    () => null,
    (failure: unknown) => failure,
  )
  expect(error).toBeInstanceOf(ClientJarError)
  return (error as ClientJarError).code
}

describe('readCentralDirectory', () => {
  it('lists the entries of a plain archive, stored or deflated', async () => {
    const entries = await directoryOf([{ name: ITEM, data: new Uint8Array(10) }, { name: 'version.json', method: 0, data: new Uint8Array(3) }])
    expect(entries.map((entry) => [entry.name, entry.method, entry.declaredSize])).toEqual([
      [ITEM, 8, 10],
      ['version.json', 0, 3],
    ])
  })

  it('finds the end record behind a comment', async () => {
    const entries = await directoryOf([{ name: ITEM }], { comment: new TextEncoder().encode('made by a test') })
    expect(entries).toHaveLength(1)
  })

  it('reports a file without an end record', async () => {
    expect(await refusalOf(readCentralDirectory(blobZipSource(new Blob([new Uint8Array(1000)]))))).toBe('eocd-not-found')
    expect(await refusalOf(readCentralDirectory(blobZipSource(new Blob([]))))).toBe('eocd-not-found')
  })

  it('refuses an archive that announces ZIP64, by locator or by saturated fields', async () => {
    expect(await refusalOf(directoryOf([{ name: ITEM }], { zip64Locator: true }))).toBe('zip64')
    expect(await refusalOf(directoryOf([{ name: ITEM }], { totalEntries: 0xffff, entriesOnDisk: 0xffff }))).toBe('zip64')
  })

  it('refuses a multi-disk archive', async () => {
    expect(await refusalOf(directoryOf([{ name: ITEM }], { disk: 1 }))).toBe('multi-disk')
    expect(await refusalOf(directoryOf([{ name: ITEM }], { directoryDisk: 2 }))).toBe('multi-disk')
    expect(await refusalOf(directoryOf([{ name: ITEM }], { entriesOnDisk: 0 }))).toBe('multi-disk')
  })

  it('refuses an encrypted entry', async () => {
    expect(await refusalOf(directoryOf([{ name: ITEM, flags: 0x1 }]))).toBe('encrypted')
    expect(await refusalOf(directoryOf([{ name: ITEM, flags: 0x41 }]))).toBe('encrypted')
  })

  it('refuses a compression method other than stored or deflate', async () => {
    expect(await refusalOf(directoryOf([{ name: ITEM, method: 99 }]))).toBe('unsupported-method')
    expect(await refusalOf(directoryOf([{ name: ITEM, method: 12 }]))).toBe('unsupported-method')
  })

  it.each([
    ['a parent segment', 'assets/minecraft/textures/item/../../../etc/passwd'],
    ['a parent segment inside a name', 'assets/minecraft/textures/item/a..png'],
    ['a backslash', 'assets\\minecraft\\textures\\item\\apple.png'],
    ['an absolute path', '/assets/minecraft/textures/item/apple.png'],
    ['a drive letter', 'C:/assets/minecraft/textures/item/apple.png'],
  ])('refuses %s in an entry name, even outside the whitelist', async (_label, name) => {
    expect(await refusalOf(directoryOf([{ name }]))).toBe('unsafe-name')
  })

  it('refuses the same name twice', async () => {
    expect(await refusalOf(directoryOf([{ name: ITEM }, { name: ITEM }]))).toBe('duplicate-name')
  })

  it('refuses 70 001 entries but accepts 70 000', async () => {
    const entriesOf = (count: number): ZipEntrySpec[] => Array.from({ length: count }, (_, i) => ({ name: `a/${i}`, method: 0 }))
    expect(await refusalOf(directoryOf(entriesOf(70_001)))).toBe('too-many-entries')
    expect(await directoryOf(entriesOf(70_000))).toHaveLength(70_000)
  })

  it('refuses a directory larger than 8 MiB before reading it', async () => {
    expect(await refusalOf(directoryOf([{ name: ITEM }], { directorySize: 8 * 1024 * 1024 + 1 }))).toBe('directory-too-large')
  })

  it('refuses a directory that does not reach its entries', async () => {
    expect(await refusalOf(directoryOf([{ name: ITEM }, { name: 'version.json' }], { totalEntries: 3, entriesOnDisk: 3 }))).toBe('bad-directory')
  })

  it('reads by range: the end record from the last 65 557 bytes, never the whole archive', async () => {
    const filler = new Uint8Array(3 * 1024 * 1024)
    const zip = await buildZip([{ name: 'junk/blob.bin', method: 0, data: filler }, { name: ITEM }])
    const reads: Array<[number, number]> = []
    const inner = blobZipSource(new Blob([zip]))
    const recording: ZipSource = {
      size: inner.size,
      read: (start, end) => {
        reads.push([start, end])
        return inner.read(start, end)
      },
    }

    await readCentralDirectory(recording)

    expect(reads[0]).toEqual([zip.length - EOCD_SEARCH_BYTES, zip.length])
    expect(Math.max(...reads.map(([start, end]) => end - start))).toBeLessThan(zip.length / 10)
  })
})

describe('isSafeEntryName', () => {
  it('accepts the whitelisted layout', () => {
    expect(isSafeEntryName('assets/minecraft/textures/gui/container/generic_54.png')).toBe(true)
    expect(isSafeEntryName('version.json')).toBe(true)
  })
})
