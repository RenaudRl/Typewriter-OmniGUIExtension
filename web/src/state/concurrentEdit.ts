/**
 * Deux clients éditeur sur la même entrée (R3.7).
 *
 * Chaque sauvegarde dit ce qu'elle croyait trouver : un `test` par champ de premier niveau touché,
 * contre la base reçue du serveur. Si un autre client a changé l'un de ces champs, le serveur
 * n'écrit RIEN et nomme les champs en conflit. Le store resynchronise alors la base sur l'entrée
 * du serveur ([rebaseOnServer]) et l'auteur choisit : réenregistrer (ses champs l'emportent, en
 * connaissance de cause) ou recharger (il les abandonne).
 *
 * Tout est pur : le réseau et la bannière restent au store.
 */

import { deepEqual, topLevelField, type PatchOp } from '../model/jsonPatch'

/** Les opérations précédées d'un `test` par champ touché ; sans valeur quand la base n'avait pas le champ. */
export function withConcurrencyGuards(baselineRawEntry: Record<string, unknown>, ops: PatchOp[]): PatchOp[] {
  const fields = [...new Set(ops.map((op) => topLevelField(op.path)))]
  const guards = fields.map((field): PatchOp => {
    const path = `/${field.replace(/~/g, '~0').replace(/\//g, '~1')}`
    return field in baselineRawEntry && baselineRawEntry[field] !== undefined
      ? { op: 'test', path, value: baselineRawEntry[field] }
      : { op: 'test', path }
  })
  return [...guards, ...ops]
}

/**
 * Bases de structure à vider pour les champs en conflit. Leurs opérations fines viseraient des index
 * calculés sur l'ancienne base, que l'autre client a pu décaler : la sauvegarde suivante réécrit
 * donc ces champs en entier (tableau de longueur différente → `replace` ; états sans base → `add`).
 */
export function fullRewriteBaselines(conflictedFields: string[]): {
  baselinePool?: []
  baselineLayers?: []
  hadServerStates?: false
} {
  const fields = new Set(conflictedFields)
  return {
    ...(fields.has('layoutPool') ? { baselinePool: [] as [] } : {}),
    ...(fields.has('_visual_layers') ? { baselineLayers: [] as [] } : {}),
    ...(fields.has('_gui_states') ? { hadServerStates: false as const } : {}),
  }
}

export interface RebasedEntry {
  baselineRawEntry: Record<string, unknown>
  rawEntry: Record<string, unknown>
}

/**
 * La base devient l'entrée du serveur. Dans la copie de travail, un champ que ce client n'a pas
 * modifié (identique à l'ancienne base) prend la valeur du serveur ; un champ qu'il a modifié — ou
 * supprimé — reste le sien.
 */
export function rebaseOnServer(
  previousBaseline: Record<string, unknown>,
  local: Record<string, unknown>,
  server: Record<string, unknown>,
): RebasedEntry {
  const rawEntry: Record<string, unknown> = {}
  const keys = new Set([...Object.keys(previousBaseline), ...Object.keys(local), ...Object.keys(server)])
  for (const key of keys) {
    const untouched = deepEqual(previousBaseline[key], local[key])
    const value = untouched ? server[key] : local[key]
    if (value !== undefined) rawEntry[key] = structuredClone(value)
  }
  return { baselineRawEntry: structuredClone(server), rawEntry }
}
