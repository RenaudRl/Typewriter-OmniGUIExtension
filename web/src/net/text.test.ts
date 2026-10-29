import { afterEach, describe, expect, it } from 'vitest'
import { FetchAllEntriesResponseSchema, FetchMenuResponseSchema } from '../protocol/messages'
import { LEGACY_PROFILE, setProfile } from './health'
import { ClientError, GENERIC_ERROR, ServerError, describeError, failureOf, validationText } from './text'

const PUBLIC = { kind: 'public' as const, capabilities: new Set(['auth.session']) }

afterEach(() => setProfile(LEGACY_PROFILE))

const WRITE_CODES = [
  'notFound', 'notMenu', 'typeChanged', 'idChanged', 'invalidId', 'idTaken', 'tooDeep', 'tooLarge', 'badRequest',
  'internal', 'stagingFailed', 'idNotUnique', 'ownerOffline',
]
const TEST_IN_GAME_CODES = ['missingEntry', 'invalidPlayer', 'playerOffline', 'notLoaded', 'openFailed', 'not_session_owner']

describe('describeError, public profile', () => {
  it.each([...WRITE_CODES, ...TEST_IN_GAME_CODES])('gives %s an English sentence of its own', (code) => {
    setProfile(PUBLIC)
    const text = describeError(new ServerError(code))
    expect(text).toMatch(/^[A-Z].*[.]$/)
    expect(text).not.toContain(code)
    if (code !== 'internal') expect(text).not.toBe(GENERIC_ERROR)
  })

  it('does not reuse one sentence for two different codes', () => {
    setProfile(PUBLIC)
    const texts = [...WRITE_CODES, ...TEST_IN_GAME_CODES].map((code) => describeError(new ServerError(code)))
    expect(new Set(texts).size).toBe(texts.length)
  })

  it('falls back to the generic text for an unknown code, never showing it', () => {
    setProfile(PUBLIC)
    expect(describeError(new ServerError('someFutureCode'))).toBe(GENERIC_ERROR)
    expect(describeError(new Error('Exception at Foo.kt:12'))).toBe(GENERIC_ERROR)
  })

  it('keeps the front-made messages as they are', () => {
    setProfile(PUBLIC)
    expect(describeError(new ClientError('Connection closed'))).toBe('Connection closed')
  })
})

describe('describeError, inherited profile', () => {
  it('keeps the raw message of the server', () => {
    expect(describeError(new ServerError('notFound'))).toBe('notFound')
    expect(describeError(new Error('Menu introuvable'))).toBe('Menu introuvable')
  })
})

describe('failureOf', () => {
  it('keeps the stable code of a failed bridge result on the public profile', () => {
    setProfile(PUBLIC)
    const error = failureOf({ error: 'idTaken', message: 'Entry already exists' }, 'fallback')
    expect(error).toBeInstanceOf(ServerError)
    expect(describeError(error)).toBe('Another entry already uses this id.')
  })

  it('keeps the sentence of the server on the inherited profile', () => {
    const error = failureOf({ error: 'idTaken', message: 'Entry already exists' }, 'fallback')
    expect(error).not.toBeInstanceOf(ServerError)
    expect(error.message).toBe('Entry already exists')
    expect(failureOf({}, 'fallback').message).toBe('fallback')
  })
})

describe('validationText', () => {
  it('explains slot.repetition.tooMany on the public profile only', () => {
    setProfile(PUBLIC)
    expect(validationText('slot.repetition.tooMany', 'raw server text')).toMatch(/1024/)
    expect(validationText('some.other.code', 'raw server text')).toBe('raw server text')
    setProfile(LEGACY_PROFILE)
    expect(validationText('slot.repetition.tooMany', 'raw server text')).toBe('raw server text')
  })
})

describe('fetchMenu answer', () => {
  it('accepts editorIdsWritten, and stays valid without it', () => {
    expect(FetchMenuResponseSchema.parse({ success: true, editorIdsWritten: 3 }).editorIdsWritten).toBe(3)
    expect(FetchMenuResponseSchema.parse({ success: true }).editorIdsWritten).toBeUndefined()
  })
})

describe('entry lists of the hardened server', () => {
  it('parse without pageId (only id, name and type remain)', () => {
    const parsed = FetchAllEntriesResponseSchema.parse({ success: true, data: [{ id: 'a', name: 'A', type: 'item' }] })
    expect(parsed.data).toEqual([{ id: 'a', name: 'A', type: 'item', pageId: '' }])
  })
})
