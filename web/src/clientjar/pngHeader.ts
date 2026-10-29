import { ClientJarError } from './clientJarError'

/** Largest width or height of a texture taken from the jar (the same bound as the server's image import). */
export const MAX_PNG_SIDE = 1024

const SIGNATURE = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]
const IHDR = [0x49, 0x48, 0x44, 0x52]

/**
 * Reads the size from the first bytes of a PNG by hand and refuses anything but a 1..[MAX_PNG_SIDE] square-or-not
 * image. It runs BEFORE any decoder: a 1 x 100000 image is small on disk and enormous once decoded, and decoding
 * is exactly what must never be asked of it.
 */
export function readPngSize(bytes: Uint8Array, name: string): { width: number; height: number } {
  const startsWith = (offset: number, expected: readonly number[]) => expected.every((byte, i) => bytes[offset + i] === byte)
  if (bytes.length < 24 || !startsWith(0, SIGNATURE) || !startsWith(12, IHDR)) throw new ClientJarError('bad-png', name)

  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  if (view.getUint32(8) !== 13) throw new ClientJarError('bad-png', name)

  const width = view.getUint32(16)
  const height = view.getUint32(20)
  if (width < 1 || height < 1 || width > MAX_PNG_SIDE || height > MAX_PNG_SIDE) {
    throw new ClientJarError('png-too-large', `${name}: ${width}x${height}`)
  }
  return { width, height }
}
