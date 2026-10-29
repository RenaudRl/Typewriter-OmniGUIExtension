import { describe, expect, it } from 'vitest'
import { ClientJarError } from './clientJarError'
import { MAX_PNG_SIDE, readPngSize } from './pngHeader'
import { pngHeader } from './syntheticZip'

const codeOf = (bytes: Uint8Array): string | null => {
  try {
    readPngSize(bytes, 'x.png')
    return null
  } catch (error) {
    return error instanceof ClientJarError ? error.code : 'unexpected'
  }
}

describe('readPngSize', () => {
  it('reads width and height from the IHDR', () => {
    expect(readPngSize(pngHeader(16, 32), 'x.png')).toEqual({ width: 16, height: 32 })
  })

  it('accepts the largest allowed side', () => {
    expect(readPngSize(pngHeader(MAX_PNG_SIDE, MAX_PNG_SIDE), 'x.png')).toEqual({ width: 1024, height: 1024 })
  })

  it('refuses a 1 x 100000 image, small on disk and huge once decoded', () => {
    expect(codeOf(pngHeader(1, 100_000))).toBe('png-too-large')
    expect(codeOf(pngHeader(1025, 1))).toBe('png-too-large')
    expect(codeOf(pngHeader(0, 16))).toBe('png-too-large')
  })

  it('refuses what is not a PNG, or is cut short', () => {
    const wrongSignature = pngHeader(16, 16)
    wrongSignature[1] = 0x51
    const wrongChunk = pngHeader(16, 16)
    wrongChunk[12] = 0x00
    expect(codeOf(wrongSignature)).toBe('bad-png')
    expect(codeOf(wrongChunk)).toBe('bad-png')
    expect(codeOf(pngHeader(16, 16).slice(0, 20))).toBe('bad-png')
    expect(codeOf(new Uint8Array(0))).toBe('bad-png')
  })
})
