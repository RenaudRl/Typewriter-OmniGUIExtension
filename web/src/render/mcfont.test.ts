import { describe, expect, test } from 'vitest'
import { charAdvance, textAdvance } from './mcfont'
import { VANILLA_ADVANCES } from './vanillaAdvances'

describe('charAdvance', () => {
  test('lit les avances extraites du client, pas une estimation', () => {
    // Les quatre caractères que l'ancienne table saisie à la main comptait 1 px de trop.
    for (const char of ['"', '(', ')', '*']) expect(charAdvance(char)).toBe(4)
    expect(charAdvance('<')).toBe(5)
    expect(charAdvance('A')).toBe(6)
    expect(charAdvance(' ')).toBe(4)
    expect(charAdvance('i')).toBe(2)
  })

  test('retombe sur l’avance par défaut hors table, sans canvas', () => {
    // Un caractère de la zone privée n'est pas dans la table extraite du client.
    expect(VANILLA_ADVANCES[0xe013]).toBeUndefined()
    expect(charAdvance('')).toBe(6)
  })

  test('additionne les avances d’un texte', () => {
    expect(textAdvance('Ai ')).toBe(6 + 2 + 4)
  })
})

describe('VANILLA_ADVANCES', () => {
  /**
   * La table TS est générée depuis celle du serveur. Si l'une est régénérée sans l'autre, un titre
   * compilé par l'éditeur ne tombe plus au pixel près en jeu : ce test le voit avant le joueur.
   */
  test('reste identique à VanillaFontWidths.kt', async (context) => {
    // Lu par Node et non importé : Vite refuse de servir un fichier hors de sa racine, et l'app n'a pas
    // les types Node — le nom composé garde ce module hors de l'analyse statique.
    const fs = await import(/* @vite-ignore */ ['node', 'fs'].join(':'))
    const kotlinFile = new URL('../../../extensions/TypeWriter-HudExtension/src/main/kotlin/btc/renaud/hudextension/gui/VanillaFontWidths.kt', import.meta.url)
    // Le miroir public du front (OmniGUI, web/) n'embarque pas le dépôt BTC : la source du serveur y est absente.
    if (!fs.existsSync(kotlinFile)) context.skip('VanillaFontWidths.kt absent : front exporté hors du dépôt BTC')
    const kotlinSource: string = fs.readFileSync(kotlinFile, 'utf8')
    const server: Record<number, number> = {}
    for (const match of kotlinSource.matchAll(/^\s+(\d+) to (\d+),/gm)) server[Number(match[1])] = Number(match[2])
    expect(Object.keys(server).length).toBeGreaterThan(90)
    expect(VANILLA_ADVANCES).toEqual(server)
  })
})
