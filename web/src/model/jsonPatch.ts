/**
 * JSON Patch (RFC-6902) diff generator — the delta-encoding half.
 * The Kotlin side (JsonPatch.kt) applies the emitted ops.
 *
 * Array strategy: when both arrays have the same length and matching `id`
 * fields index-by-index (the common case: property edits, drags), we recurse
 * per index and emit tiny ops like `replace /_visual_layers/3/x`. On any
 * structural change (insert/delete/reorder) the whole array is replaced —
 * correct, and still far smaller than resending the entire entry.
 */

export interface PatchOp {
  /** `test` sans `value` exige l'absence du chemin (extension partagée avec JsonPatch.kt). */
  op: 'add' | 'replace' | 'remove' | 'test'
  path: string
  value?: unknown
}

function escapeToken(token: string): string {
  return token.replace(/~/g, '~0').replace(/\//g, '~1')
}

function parsePointer(path: string): string[] {
  if (!path.startsWith('/')) throw new Error(`Pointeur invalide : ${path}`)
  return path.substring(1).split('/').map((token) => token.replace(/~1/g, '/').replace(/~0/g, '~'))
}

/** Le champ de premier niveau qu'un chemin désigne, déséchappé. */
export function topLevelField(path: string): string {
  return parsePointer(path)[0]
}

/** Égalité structurelle JSON : l'ordre des clés ne compte pas, celui des tableaux si. */
export function deepEqual(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true
  if (Array.isArray(a) || Array.isArray(b)) {
    return Array.isArray(a) && Array.isArray(b) && a.length === b.length && a.every((item, i) => deepEqual(item, b[i]))
  }
  if (isPlainObject(a) && isPlainObject(b)) {
    const keys = Object.keys(a).filter((key) => a[key] !== undefined)
    const otherKeys = Object.keys(b).filter((key) => b[key] !== undefined)
    return keys.length === otherKeys.length && keys.every((key) => deepEqual(a[key], b[key]))
  }
  return false
}

/**
 * Rejoue [ops] sur une copie de [target], avec la sémantique de JsonPatch.kt : `replace` sur une
 * clé absente ajoute, `remove` d'une clé absente ne fait rien, `test` n'est pas vérifié ici (le
 * serveur l'a fait). Sert à connaître EXACTEMENT ce que le serveur a écrit après une sauvegarde.
 */
export function applyPatch(target: Record<string, unknown>, ops: PatchOp[]): Record<string, unknown> {
  const result = structuredClone(target)
  for (const op of ops) {
    if (op.op === 'test') continue
    const tokens = parsePointer(op.path)
    const key = tokens[tokens.length - 1]
    let parent: unknown = result
    for (const token of tokens.slice(0, -1)) {
      parent = Array.isArray(parent) ? parent[Number(token)] : isPlainObject(parent) ? parent[token] : undefined
      if (parent === undefined) break
    }
    if (op.op === 'remove') {
      if (Array.isArray(parent)) parent.splice(Number(key), 1)
      else if (isPlainObject(parent)) delete parent[key]
      continue
    }
    if (Array.isArray(parent)) {
      const index = key === '-' ? parent.length : Number(key)
      if (!Number.isInteger(index) || index < 0 || index > parent.length) throw new Error(`Index hors bornes : ${op.path}`)
      if (op.op === 'add') parent.splice(index, 0, structuredClone(op.value))
      else parent[index] = structuredClone(op.value)
    } else if (isPlainObject(parent)) {
      parent[key] = structuredClone(op.value)
    } else {
      throw new Error(`Chemin introuvable : ${op.path}`)
    }
  }
  return result
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

export function diff(before: unknown, after: unknown, path = ''): PatchOp[] {
  if (Object.is(before, after)) return []

  if (Array.isArray(before) && Array.isArray(after)) {
    if (before.length === after.length) {
      const idsMatch = before.every((item, index) => {
        const a = item as Record<string, unknown> | null
        const b = after[index] as Record<string, unknown> | null
        if (!isPlainObject(a) || !('id' in a)) return true
        return isPlainObject(b) && a.id === b.id
      })
      if (idsMatch) {
        const ops: PatchOp[] = []
        for (let i = 0; i < before.length; i++) {
          ops.push(...diff(before[i], after[i], `${path}/${i}`))
        }
        return ops
      }
    }
    return [{ op: 'replace', path, value: after }]
  }

  if (isPlainObject(before) && isPlainObject(after)) {
    const ops: PatchOp[] = []
    for (const key of Object.keys(before)) {
      const childPath = `${path}/${escapeToken(key)}`
      if (!(key in after) || after[key] === undefined) {
        ops.push({ op: 'remove', path: childPath })
      } else {
        ops.push(...diff(before[key], after[key], childPath))
      }
    }
    for (const key of Object.keys(after)) {
      if (!(key in before) && after[key] !== undefined) {
        ops.push({ op: 'add', path: `${path}/${escapeToken(key)}`, value: after[key] })
      }
    }
    return ops
  }

  return [{ op: 'replace', path, value: after }]
}

/**
 * Diff of a single entry field (e.g. `_visual_layers`). When the field
 * didn't exist before, emits a single `add`.
 */
export function diffField(
  fieldName: string,
  before: unknown | undefined,
  after: unknown,
): PatchOp[] {
  const path = `/${escapeToken(fieldName)}`
  if (before === undefined) {
    return [{ op: 'add', path, value: after }]
  }
  return diff(before, after, path)
}
