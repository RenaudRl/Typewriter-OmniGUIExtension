import { describe, expect, it } from 'vitest'
import { projectForGame, type MenuPayload } from '../render/gameProjection'
import { compareWithGame, textMatches, type GameSlot } from '../render/gameComparison'

/**
 * R2.4 — l'éditeur contre le JEU, hors ligne.
 *
 * Chaque fichier de `game/` fige un menu du parc tel que le client l'a reçu lors d'une campagne à
 * zéro écart (`tools/h-capture-goldens.mts`). Le test rejoue la projection du canevas sur l'entrée :
 * une modification de l'éditeur qui change ce qu'il dessine, sans que le jeu ait changé, fait rougir
 * le menu concerné — sans que personne ait eu à écrire la règle qui dérive.
 *
 * Quand le MOTEUR change, la référence est à reprendre par une nouvelle campagne, pas à retoucher.
 */
interface Golden {
  entryId: string
  payload: MenuPayload
  game: { title: string; containerType: string; slots: GameSlot[] }
}

const goldens: Golden[] = Object.values(
  import.meta.glob<Golden>('./game/*.json', { eager: true, import: 'default' }),
)

describe('références figées depuis le jeu', () => {
  it('couvrent le parc mesuré', () => {
    expect(goldens.length).toBeGreaterThanOrEqual(36)
  })

  it.each(goldens.map((golden) => [golden.entryId, golden] as const))('%s : l’éditeur dessine ce que le client a reçu', (_, golden) => {
    const projection = projectForGame(golden.payload, true)
    expect(compareWithGame(projection.slots, golden.game.slots)).toEqual([])
  })
})

describe('textMatches', () => {
  it('traite un placeholder, avec ou sans argument, comme un joker', () => {
    expect(textMatches('Guilde : <guild_name>', 'Guilde : Les Aigles')).toBe(true)
    expect(textMatches('Progression : <questcodex_category_progress:main_quests>', 'Progression : 1/2')).toBe(true)
  })

  it('tolère l’espace laissé par une valeur vide', () => {
    expect(textMatches('Guilde : <guild_name>', 'Guilde :')).toBe(true)
  })

  it('refuse un texte différent hors placeholder', () => {
    expect(textMatches('Accueil', 'Profil')).toBe(false)
    expect(textMatches('Guilde : <guild_name>', 'Clan : X')).toBe(false)
  })
})

describe('compareWithGame', () => {
  const editorSlot = {
    slot: 0, x: 0, y: 0, left: 8, top: 18, material: 'PAPER', name: 'Nom', lore: ['a'], amount: 1,
    buttonType: '', inherited: false, nav: null, bearing: false,
  }
  const gameSlot = { slot: 0, material: 'minecraft:paper', count: 1, name: 'Nom', lore: ['a'] }

  it('signale matériau, nom, lore, quantité et cases orphelines', () => {
    const gaps = compareWithGame(
      [editorSlot, { ...editorSlot, slot: 5 }],
      [{ ...gameSlot, material: 'minecraft:stone', name: 'Autre', lore: [], count: 2 }, { ...gameSlot, slot: 7 }],
    )
    expect(gaps.map((gap) => `${gap.slot}:${gap.kind}`)).toEqual([
      '0:materiau', '0:nom', '0:lore', '0:quantite', '5:editeur seul', '7:jeu seul',
    ])
  })

  it('ne compare que la présence d’un bouton typé', () => {
    const gaps = compareWithGame([{ ...editorSlot, buttonType: 'LANGUAGE#0' }], [{ ...gameSlot, name: 'English' }])
    expect(gaps).toEqual([])
  })
})
