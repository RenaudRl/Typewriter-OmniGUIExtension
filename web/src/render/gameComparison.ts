import type { ProjectedSlot } from './gameProjection'

/** Une case telle que le client l'a reçue (photo SoulFire). */
export interface GameSlot {
  slot: number
  /** `minecraft:paper` */
  material: string
  count: number
  name: string
  lore: string[]
}

export interface SlotGap {
  slot: number
  kind: 'editeur seul' | 'jeu seul' | 'materiau' | 'nom' | 'lore' | 'quantite'
  editor: string | number | null
  game: string | number | null
}

/** Un placeholder, avec ou sans argument : `<guild_name>`, `<questcodex_category_progress:main_quests>`. */
const PLACEHOLDER = /<[a-z][a-z0-9_]*(?::[^<>]*)?>/g

const escapeRegex = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

/**
 * Le texte de l'éditeur correspond-il à celui du jeu ?
 *
 * Un placeholder reste LITTÉRAL dans la projection (`<guild_name>`) et arrive résolu en jeu : il vaut
 * joker. Une valeur vide laisse en fin de ligne l'espace qui la précédait : les blancs du modèle sont
 * donc tolérants.
 */
export function textMatches(editor: string, game: string): boolean {
  const expected = editor.trim()
  const actual = game.trim()
  if (expected === actual) return true
  if (!new RegExp(PLACEHOLDER.source).test(expected)) return false
  const pattern = expected
    .split(PLACEHOLDER)
    .map((segment) => escapeRegex(segment).replace(/ +/g, '\\s*'))
    .join('.*?')
  return new RegExp(`^${pattern}$`, 's').test(actual)
}

/**
 * Écarts entre ce que l'éditeur dessine et ce que le client a reçu.
 *
 * Un bouton typé (`LANGUAGE#0`, `TOGGLE_CHAT`) est peint par son extension à partir des données du
 * joueur : l'éditeur n'en montre qu'un aperçu, seule sa présence se compare.
 */
export function compareWithGame(editorSlots: readonly ProjectedSlot[], gameSlots: readonly GameSlot[]): SlotGap[] {
  const editorBySlot = new Map(editorSlots.map((slot) => [slot.slot, slot]))
  const gameBySlot = new Map(gameSlots.map((slot) => [slot.slot, slot]))
  const indexes = [...new Set([...editorBySlot.keys(), ...gameBySlot.keys()])].sort((a, b) => a - b)
  const gaps: SlotGap[] = []
  for (const index of indexes) {
    const editor = editorBySlot.get(index)
    const game = gameBySlot.get(index)
    if (!game) { gaps.push({ slot: index, kind: 'editeur seul', editor: editor?.material ?? null, game: null }); continue }
    if (!editor) { gaps.push({ slot: index, kind: 'jeu seul', editor: null, game: game.material }); continue }
    if (editor.buttonType) continue
    const gameMaterial = game.material.replace(/^minecraft:/, '').toUpperCase()
    if (editor.material && gameMaterial !== editor.material.toUpperCase()) {
      gaps.push({ slot: index, kind: 'materiau', editor: editor.material, game: gameMaterial })
    }
    if (!textMatches(editor.name, game.name)) {
      gaps.push({ slot: index, kind: 'nom', editor: editor.name, game: game.name })
    }
    const loreDiffers = editor.lore.length !== game.lore.length ||
      editor.lore.some((line, lineIndex) => !textMatches(line, game.lore[lineIndex] ?? ''))
    if (loreDiffers) {
      gaps.push({ slot: index, kind: 'lore', editor: editor.lore.join(' / '), game: game.lore.join(' / ') })
    }
    if (editor.amount !== game.count) {
      gaps.push({ slot: index, kind: 'quantite', editor: editor.amount, game: game.count })
    }
  }
  return gaps
}
