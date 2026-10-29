import { describe, expect, it } from 'vitest'
import { commandIssue, permissionIssue, textIssues, titlePlaceholderIssue } from './inputRules'

// Mêmes cas que InvalidInputsTest.kt côté serveur : les deux doivent dire la même chose.
describe('permissionIssue', () => {
  it('refuse espace et ponctuation, accepte un nœud et le vide', () => {
    expect(permissionIssue('btc.menu admin')).not.toBeNull()
    expect(permissionIssue('btc.menu;op')).not.toBeNull()
    expect(permissionIssue('btc.menu.voir-tout.*')).toBeNull()
    expect(permissionIssue('')).toBeNull()
    expect(permissionIssue(undefined)).toBeNull()
  })
})

describe('commandIssue', () => {
  it('refuse une commande vide ou blanche', () => {
    expect(commandIssue('  ')).not.toBeNull()
    expect(commandIssue('say ok')).toBeNull()
  })
})

describe('textIssues', () => {
  it('signale un décalage non entier', () => {
    expect(textIssues('A<shift:abc>B')).toHaveLength(1)
    expect(textIssues('<shift:4.5>')).toHaveLength(1)
    expect(textIssues('A<shift:-12>B<shift:4>')).toEqual([])
  })

  it('signale une clé de police invalide', () => {
    expect(textIssues('<font:Ma Police>X</font>')).toHaveLength(1)
    expect(textIssues('<font:GUI:Ascent>X')).toHaveLength(1)
    expect(textIssues('<font:gui:ascent_5>X</font><font:uniform>Y')).toEqual([])
  })

  it('laisse passer couleurs, placeholders et balises fermantes', () => {
    expect(textIssues('<red>Salut <player_name></red> <!italic><#33CCFF>ok')).toEqual([])
  })
})

describe('titlePlaceholderIssue', () => {
  it('signale un élément positionné après un placeholder', () => {
    expect(titlePlaceholderIssue('Salut <player_name><shift:20><image:skills:woodcutting>')).not.toBeNull()
    expect(titlePlaceholderIssue('<guild_name> \uE013')).not.toBeNull()
    expect(titlePlaceholderIssue('<party_size><font:gui:ascent_5>X</font>')).not.toBeNull()
  })

  it('laisse passer un placeholder en fin de titre et les balises standard', () => {
    expect(titlePlaceholderIssue('<shift:-8><image:skills:woodcutting><shift:4>Salut <player_name>')).toBeNull()
    expect(titlePlaceholderIssue('<red><bold>Titre</bold></red><shift:4>X')).toBeNull()
    expect(titlePlaceholderIssue('<#33CCFF>Hex <shift:2>')).toBeNull()
  })
})