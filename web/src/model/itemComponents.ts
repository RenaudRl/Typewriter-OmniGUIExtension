import { plainText } from '../render/minimessage'

/**
 * Reads the serialized `Var<Item>` of a pool slot.
 *
 * An item is an algebraic value — `custom_item` carries a `components` list, `btc_item` names a
 * CraftEngine or BTC catalog item, `serialized_item` freezes one. Each component is itself algebraic: `{case, value}`, where `value` holds one
 * or two `Var<>` fields whose names come from the component class.
 *
 * Written as a table over those case names so it stays a pure function, and so a component added
 * upstream shows up here as a missing row rather than as a silently ignored field.
 */

export interface ItemSummary {
  /** Vanilla material, uppercase. Empty when the item names no material. */
  material: string
  /** Display name, MiniMessage tags stripped. */
  displayName: string
  /** Lore lines, MiniMessage tags stripped. */
  lore: string[]
  amount: number
  /** Model key of a custom item (`item_model` or `btc_item`), when it names one. */
  modelKey: string
  /**
   * Custom model data en jeu, jamais résolu par l'aperçu (aucune table CMD → modèle côté éditeur) :
   * le nombre pour un entier non nul, le nom du type pour les autres formes, vide sinon.
   */
  customModelData: string
  /** True when the item is enchanted or forces the glint. */
  glint: boolean
  /** Head owner or texture, when the item is a player head. */
  headOwner: string
}

export const EMPTY_ITEM: ItemSummary = {
  material: '',
  displayName: '',
  lore: [],
  amount: 1,
  modelKey: '',
  customModelData: '',
  glint: false,
  headOwner: '',
}

/** Algebraic node: `{case, value}`. Anything else is not one. */
function algebraic(raw: unknown): { case: string; value: Record<string, unknown> } | null {
  if (typeof raw !== 'object' || raw === null) return null
  const node = raw as Record<string, unknown>
  if (typeof node.case !== 'string') return null
  const value = typeof node.value === 'object' && node.value !== null ? node.value : {}
  return { case: node.case, value: value as Record<string, unknown> }
}

/**
 * A `Var<T>` serializes to the literal when it is constant, and to an object describing the
 * placeholder when it is dynamic. Only the literal can be shown; a dynamic one has no value until
 * a player opens the menu.
 */
function readVar(value: unknown): string {
  if (typeof value === 'string') return value
  if (typeof value === 'number' || typeof value === 'boolean') return String(value)
  return ''
}

function readVarNumber(value: unknown, fallback: number): number {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  const parsed = Number.parseInt(readVar(value), 10)
  return Number.isFinite(parsed) ? parsed : fallback
}


/**
 * Ce qu'un emplacement de stockage vide montre au joueur.
 *
 * `StorageSlotConfig.placeholder` est l'item que le moteur peint tant que la case est vide — le
 * plus souvent une vitre. À défaut, le moteur ne peint **rien** (`ItemStack(Material.AIR)`,
 * `StorageLayout`) : l'aperçu non plus. L'ancien repli sur un coffre montrait un item que le joueur
 * ne voit pas ; la case reste repérable et sélectionnable par son contour (`.pool-slot`).
 */
export function storagePlaceholderMaterial(slot: Record<string, unknown>): string {
  return readItem(slot.placeholder).material || 'AIR'
}

export function readItem(raw: unknown): ItemSummary {
  const item = algebraic(raw)
  if (!item) return EMPTY_ITEM

  // `btc_item` désigne un item CraftEngine (`ns:id`) ou du catalogue BTC : seule sa clé est connue.
  if (item.case === 'btc_item') {
    const modelKey = readVar(item.value.itemId)
    return { ...EMPTY_ITEM, modelKey, displayName: modelKey }
  }
  // `serialized_item` fige un item ; ses octets restent illisibles ici, son matériau ne l'est pas.
  if (item.case === 'serialized_item') {
    return { ...EMPTY_ITEM, material: readVar(item.value.material).toUpperCase() }
  }

  const components = Array.isArray(item.value.components) ? item.value.components : []
  let summary: ItemSummary = { ...EMPTY_ITEM }
  for (const rawComponent of components) {
    const component = algebraic(rawComponent)
    if (component) summary = applyComponent(summary, component.case, component.value)
  }
  return summary
}

function applyComponent(
  summary: ItemSummary,
  componentCase: string,
  value: Record<string, unknown>,
): ItemSummary {
  switch (componentCase) {
    case 'material':
      return { ...summary, material: readVar(value.material).toUpperCase() }
    case 'item_name':
      return { ...summary, displayName: plainText(readVar(value.name)) }
    case 'lore':
      return { ...summary, lore: readLoreLines(value.lore) }
    case 'amount':
      return { ...summary, amount: readVarNumber(value.amount, summary.amount) }
    case 'item_model':
      return { ...summary, modelKey: readVar(value.modelKey) }
    case 'custom_model_data':
      return { ...summary, customModelData: readCustomModelData(value.customModelData) }
    case 'glint_override':
      return { ...summary, glint: value.hasGlint === true || readVar(value.hasGlint) === 'true' }
    case 'enchantment':
      return { ...summary, glint: hasAny(value.enchantments) || summary.glint }
    case 'player_head':
      return { ...summary, headOwner: readVar(value.owner) }
    case 'textured_skull':
      return { ...summary, headOwner: readVar(value.texture) }
    default:
      return summary
  }
}

/** `Var<CustomModelDataType>` : `legacy_int` porte l'entier, `string_array` et consorts n'ont pas de nombre. */
function readCustomModelData(raw: unknown): string {
  const data = algebraic(raw)
  if (!data) return ''
  if (data.case !== 'legacy_int') return data.case
  const value = readVarNumber(data.value.value, 0)
  return value === 0 ? '' : String(value)
}

/** Lore is one `Var<String>` whose newlines separate the lines, as the item builder splits it. */
function readLoreLines(raw: unknown): string[] {
  const source = Array.isArray(raw) ? raw.map(readVar).join('\n') : readVar(raw)
  return source
    .split('\n')
    .map((line) => plainText(line))
    .filter((line) => line.length > 0)
}

function hasAny(raw: unknown): boolean {
  if (Array.isArray(raw)) return raw.length > 0
  if (typeof raw === 'object' && raw !== null) return Object.keys(raw).length > 0
  return false
}
