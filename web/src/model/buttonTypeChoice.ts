import type { ButtonTypeContribution, ButtonTypeInfo } from '../protocol/messages'
import { parseButtonType } from './buttonType'

/**
 * Ce que le sélecteur de type de bouton montre pour un slot, résolu contre `ButtonTypeRegistry`
 * (R4.5). Même lecture que `ButtonTypeRegistry.isKnownButtonType` côté serveur : un préfixe
 * désigne l'extension exacte ; sans préfixe, n'importe quelle contribution peut reconnaître le type.
 *
 * - `typed` : type déclaré par la contribution ;
 * - `free` : id libre sous une contribution qui DÉCLARE `freeForm` — jamais déduit d'une autre ;
 * - `unregistered` : type conservé que le registre ne décrit pas ;
 * - `none` : slot statique.
 */
export type ButtonTypeSelection =
  | { mode: 'none' }
  | { mode: 'typed'; contribution: ButtonTypeContribution; type: ButtonTypeInfo }
  | { mode: 'free'; contribution: ButtonTypeContribution }
  | { mode: 'unregistered' }

export function resolveButtonTypeSelection(
  contributions: readonly ButtonTypeContribution[],
  buttonType: string | undefined,
  buttonPrefix: string | undefined,
): ButtonTypeSelection {
  const base = parseButtonType(buttonType).base
  const owners = buttonPrefix
    ? contributions.filter((contribution) => contribution.prefix === buttonPrefix)
    : contributions
  if (base) {
    for (const contribution of owners) {
      const type = contribution.types.find((candidate) => candidate.id === base)
      if (type) return { mode: 'typed', contribution, type }
    }
  }
  // Un id libre exige le préfixe : sans lui, le slot ne se rattache à aucune extension.
  const freeOwner = buttonPrefix ? owners.find((contribution) => contribution.freeForm) : undefined
  if (freeOwner) return { mode: 'free', contribution: freeOwner }
  return base ? { mode: 'unregistered' } : { mode: 'none' }
}

/** Valeur d'option du sélecteur ; `FREE_ID` marque l'entrée « id libre » d'une contribution. */
export const FREE_ID = '\u0000free'
export const UNREGISTERED_OPTION = '__custom__'

export function optionValue(prefix: string, typeId: string): string {
  return JSON.stringify([prefix, typeId])
}

/** Inverse d'[optionValue] ; null pour « aucun » ou une valeur étrangère. */
export function parseOptionValue(value: string): { prefix: string; typeId: string } | null {
  if (!value.startsWith('[')) return null
  try {
    const parsed: unknown = JSON.parse(value)
    if (Array.isArray(parsed) && parsed.length === 2 && parsed.every((part) => typeof part === 'string')) {
      return { prefix: parsed[0] as string, typeId: parsed[1] as string }
    }
  } catch {
    // Valeur qui n'a pas été produite par optionValue : traitée comme « aucun ».
  }
  return null
}

export function selectionOptionValue(selection: ButtonTypeSelection): string {
  switch (selection.mode) {
    case 'none':
      return ''
    case 'typed':
      return optionValue(selection.contribution.prefix, selection.type.id)
    case 'free':
      return optionValue(selection.contribution.prefix, FREE_ID)
    case 'unregistered':
      return UNREGISTERED_OPTION
  }
}

/**
 * Champs du slot après un choix dans le sélecteur. Passer sur l'id libre d'une contribution garde
 * l'id courant s'il vivait déjà sous ce préfixe ; changer de type repart d'un type nu.
 */
export function applyOptionValue(
  value: string,
  current: { buttonType?: string; buttonPrefix?: string },
): { buttonType: string | undefined; buttonPrefix: string | undefined } | null {
  if (value === UNREGISTERED_OPTION) return null
  const choice = parseOptionValue(value)
  if (!choice) return { buttonType: undefined, buttonPrefix: undefined }
  if (choice.typeId === FREE_ID) {
    const keep = current.buttonPrefix === choice.prefix ? current.buttonType : undefined
    return { buttonType: keep, buttonPrefix: choice.prefix }
  }
  return { buttonType: choice.typeId, buttonPrefix: choice.prefix }
}
