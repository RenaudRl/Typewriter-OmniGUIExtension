import { describe, expect, it } from 'vitest'
import { vocabularyNotice } from './vocabularyStatus'

describe('vocabularyNotice', () => {
  it("annonce une attente, pas un défaut, tant que le premier chargement n'est pas fini", () => {
    expect(vocabularyNotice('idle', undefined)).toContain('Chargement')
    expect(vocabularyNotice('loading', undefined)).toContain('Chargement')
  })

  it('distingue un échec de connexion d’une liste vide', () => {
    expect(vocabularyNotice('failed', undefined)).toContain('injoignables')
    expect(vocabularyNotice('ready', [])).toContain('indisponible sur ce serveur')
  })

  it('se tait quand la liste est là', () => {
    expect(vocabularyNotice('ready', ['STONE'])).toBeNull()
  })
})