/**
 * Why a client jar was refused. Every code is a refusal of the WHOLE import: a jar that breaks one bound is not
 * trusted for the others, and nothing is stored.
 */
export const CLIENT_JAR_ERROR_TEXT = {
  'eocd-not-found': 'This file is not a zip archive (no end-of-central-directory record).',
  'zip64': 'ZIP64 archives are not supported.',
  'multi-disk': 'Multi-disk archives are not supported.',
  'encrypted': 'Encrypted archives are not supported.',
  'directory-too-large': 'The archive directory is too large.',
  'too-many-entries': 'The archive has too many entries.',
  'bad-directory': 'The archive directory is damaged.',
  'truncated': 'The archive is truncated.',
  'unsupported-method': 'The archive uses a compression method other than stored or deflate.',
  'unsafe-name': 'The archive contains an unsafe entry name.',
  'duplicate-name': 'The archive contains the same entry name twice.',
  'name-mismatch': 'An entry header does not match the archive directory.',
  'corrupt-entry': 'An entry could not be decompressed or does not match its declared size.',
  'entry-too-large': 'An entry is larger than the allowed size.',
  'total-too-large': 'The textures to import are larger than the allowed total size.',
  'bad-png': 'A texture is not a valid PNG image.',
  'png-too-large': 'A texture image is larger than the allowed dimensions.',
  'png-pixels-too-large': 'The textures to import hold more pixels than the allowed total.',
  'png-undecodable':'A texture image could not be decoded.',
  'not-a-client-jar': 'This archive is not a Minecraft client jar (no readable version.json).',
  'storage-unavailable': 'This browser could not store the textures (is private browsing on?).',
} as const

export type ClientJarErrorCode = keyof typeof CLIENT_JAR_ERROR_TEXT

export class ClientJarError extends Error {
  readonly code: ClientJarErrorCode

  /** @param detail the entry concerned, when there is one: it ends up in the message, never in a path. */
  constructor(code: ClientJarErrorCode, detail?: string, options?: ErrorOptions) {
    super(detail ? `${CLIENT_JAR_ERROR_TEXT[code]} (${detail})` : CLIENT_JAR_ERROR_TEXT[code], options)
    this.name = 'ClientJarError'
    this.code = code
  }
}
