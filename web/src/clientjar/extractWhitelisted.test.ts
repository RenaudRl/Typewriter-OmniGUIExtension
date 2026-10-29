import { describe, expect, it } from 'vitest'
import { ClientJarError, type ClientJarErrorCode } from './clientJarError'
import { MAX_ENTRY_BYTES, MAX_TOTAL_BYTES, extractWhitelisted, isWhitelisted } from './extractWhitelisted'
import { buildZip, deflateRaw, type ZipEntrySpec } from './syntheticZip'
import { blobZipSource } from './zipCentralDirectory'

const ITEM = 'assets/minecraft/textures/item/apple.png'
const CONTAINER = 'assets/minecraft/textures/gui/container/furnace.png'

const extract = async (entries: ZipEntrySpec[]) => extractWhitelisted(blobZipSource(new Blob([await buildZip(entries)])))

async function refusalOf(attempt: Promise<unknown>): Promise<ClientJarErrorCode> {
  const error = await attempt.then(
    () => null,
    (failure: unknown) => failure,
  )
  expect(error).toBeInstanceOf(ClientJarError)
  return (error as ClientJarError).code
}

const bytesOf = (...values: number[]) => new Uint8Array(values)

describe('isWhitelisted', () => {
  it.each([
    [ITEM, true],
    [CONTAINER, true],
    ['assets/minecraft/textures/font/ascii.png', true],
    ['assets/minecraft/font/include/default.json', true],
    ['version.json', true],
    ['assets/minecraft/textures/item/clock.png.mcmeta', false],
    ['assets/minecraft/textures/block/stone.png', false],
    ['assets/minecraft/font/include/space.json', false],
    ['assets/minecraft/sounds/click.ogg', false],
    ['net/minecraft/client/Main.class', false],
    ['assets/minecraft/textures/itemX/apple.png', false],
  ])('%s -> %s', (name, expected) => {
    expect(isWhitelisted(name)).toBe(expected)
  })
})

describe('extractWhitelisted', () => {
  it('returns only the whitelisted entries, stored or deflated, byte for byte', async () => {
    const assets = await extract([
      { name: ITEM, data: bytesOf(1, 2, 3, 4) },
      { name: CONTAINER, method: 0, data: bytesOf(9, 8, 7) },
      { name: 'assets/minecraft/sounds/click.ogg', data: new Uint8Array(5000) },
      { name: 'net/minecraft/client/Main.class', method: 0, data: bytesOf(0xca, 0xfe) },
    ])
    expect([...assets.keys()]).toEqual([ITEM, CONTAINER])
    expect([...assets.get(ITEM)!]).toEqual([1, 2, 3, 4])
    expect([...assets.get(CONTAINER)!]).toEqual([9, 8, 7])
  })

  it('refuses a local header whose name differs from the directory', async () => {
    const code = await refusalOf(extract([{ name: ITEM, localName: 'assets/minecraft/textures/item/apply.png' }]))
    expect(code).toBe('name-mismatch')
  })

  it('refuses a local header whose method differs from the directory', async () => {
    const zip = await buildZip([{ name: ITEM, method: 0, data: bytesOf(1) }])
    // The local header sits at offset 0: method is the u16 at 8.
    new DataView(zip.buffer).setUint16(8, 8, true)
    expect(await refusalOf(extractWhitelisted(blobZipSource(new Blob([zip]))))).toBe('name-mismatch')
  })

  it('stops a deflate bomb that announces a small size, by counting the inflated bytes', async () => {
    const bomb = new Uint8Array(8 * 1024 * 1024)
    const compressed = await deflateRaw(bomb)
    expect(compressed.length).toBeLessThan(MAX_ENTRY_BYTES / 100)

    const code = await refusalOf(extract([{ name: ITEM, data: bomb, declaredSize: 100 }]))

    expect(code).toBe('entry-too-large')
  })

  it('accepts an entry of exactly 1 MiB and refuses one byte more', async () => {
    expect((await extract([{ name: ITEM, data: new Uint8Array(MAX_ENTRY_BYTES) }])).get(ITEM)).toHaveLength(MAX_ENTRY_BYTES)
    expect(await refusalOf(extract([{ name: ITEM, data: new Uint8Array(MAX_ENTRY_BYTES + 1) }]))).toBe('entry-too-large')
  })

  it('refuses a stored entry larger than 1 MiB without reading it', async () => {
    expect(await refusalOf(extract([{ name: ITEM, method: 0, data: new Uint8Array(MAX_ENTRY_BYTES + 1) }]))).toBe('entry-too-large')
  })

  it('refuses a total above 4 MiB, each entry being under 1 MiB', async () => {
    const big = new Uint8Array(900 * 1024)
    const entries = Array.from({ length: 5 }, (_, i) => ({ name: `assets/minecraft/textures/item/big${i}.png`, data: big }))
    expect(5 * big.length).toBeGreaterThan(MAX_TOTAL_BYTES)

    expect(await refusalOf(extract(entries))).toBe('total-too-large')
    expect(await extract(entries.slice(0, 4))).toHaveProperty('size', 4)
  })

  it('refuses an entry whose real size differs from the directory', async () => {
    expect(await refusalOf(extract([{ name: ITEM, data: bytesOf(1, 2, 3), declaredSize: 2 }]))).toBe('corrupt-entry')
  })

  it('refuses deflate data that is not deflate', async () => {
    const zip = await buildZip([{ name: ITEM, method: 0, data: new Uint8Array(40).fill(0xff) }])
    new DataView(zip.buffer).setUint16(8, 8, true)
    // Patch the directory too, so only the payload is wrong.
    const directory = zip.length - 22 - (46 + ITEM.length)
    new DataView(zip.buffer).setUint16(directory + 10, 8, true)

    expect(await refusalOf(extractWhitelisted(blobZipSource(new Blob([zip]))))).toBe('corrupt-entry')
  })
})
