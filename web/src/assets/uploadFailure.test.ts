import { describe, expect, it } from 'vitest'
import { MAX_UPLOAD_BYTES, uploadFailure, uploadTooLarge } from './uploadFailure'

describe('uploadFailure', () => {
  it('ne signale rien quand le serveur a accepté l’import', () => {
    expect(uploadFailure({ success: true, name: 'bouton', id: 'standalone:custom/bouton' }, 'bouton')).toBeNull()
  })

  it('traduit un nom qui écraserait une autre image, sans renvoyer le texte anglais du serveur', () => {
    const message = uploadFailure(
      { success: false, error: "Rejected: 'a b' and 'a_b' both give 'a_b'", code: 'NAME_COLLISION' },
      'a b',
    )

    expect(message).toContain('« a b »')
    expect(message).toContain('même identifiant')
    expect(message).not.toContain('Rejected')
  })

  it.each([
    ['TOO_LARGE', '5 Mo'],
    ['NOT_PNG', 'pas un PNG'],
    ['INVALID_NAME', 'identifiant'],
  ])('traduit le refus %s', (code, fragment) => {
    expect(uploadFailure({ success: false, error: 'Rejected', code }, 'x')).toContain(fragment)
  })

  it('refuse avant envoi un fichier plus lourd que le dépôt serveur, et laisse passer la limite exacte', () => {
    expect(uploadTooLarge({ name: 'gros.png', size: MAX_UPLOAD_BYTES + 1 })).toContain('« gros.png » dépasse 5 Mo')
    expect(uploadTooLarge({ name: 'juste.png', size: MAX_UPLOAD_BYTES })).toBeNull()
  })

  it('garde un message français même pour un refus inconnu ou une réponse illisible', () => {
    expect(uploadFailure({ success: false, error: 'Missing name' }, 'x')).toContain('« x »')
    expect(uploadFailure({ success: false }, 'x')).toContain('refusé')
    expect(uploadFailure('n’importe quoi', 'x')).toContain('refusé')
  })
})
