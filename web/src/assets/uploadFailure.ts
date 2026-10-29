import { BridgeResultSchema } from '../protocol/messages'

/** Taille maximale d'un import, celle du dépôt serveur (`CustomAssetStore.MAX_ASSET_SIZE_BYTES`). */
export const MAX_UPLOAD_BYTES = 5 * 1024 * 1024

/**
 * Refus d'un fichier trop lourd, avant tout envoi : au-delà, la trame dépasse le plafond du serveur,
 * qui coupe la connexion (« Connection closed ») au lieu de répondre `TOO_LARGE`.
 */
export function uploadTooLarge(file: { name: string; size: number }): string | null {
  return file.size > MAX_UPLOAD_BYTES ? uploadFailure({ success: false, code: 'TOO_LARGE' }, file.name) : null
}

/**
 * Message français d'un import refusé, ou null quand le serveur l'a accepté.
 *
 * Le serveur répond `success:false` avec un `code` stable (l'`error` anglais sert aux journaux) :
 * l'ignorer laissait l'auteur devant un import « réussi » dont l'image n'apparaissait jamais.
 */
export function uploadFailure(raw: unknown, fileName: string): string | null {
  const parsed = BridgeResultSchema.safeParse(raw)
  if (parsed.success && parsed.data.success) return null

  const code = parsed.success ? parsed.data.code : undefined
  const name = `« ${fileName} »`
  switch (code) {
    case 'TOO_LARGE':
      return `${name} dépasse 5 Mo : import refusé.`
    case 'NOT_PNG':
      return `${name} n’est pas un PNG valide : import refusé.`
    case 'INVALID_NAME':
      return `Le nom ${name} ne donne pas un identifiant de texture valide : renommez le fichier.`
    case 'NAME_COLLISION':
      return `${name} donnerait le même identifiant qu’une image déjà importée sous un autre nom : renommez le fichier. L’image existante est conservée.`
    default:
      return `Import de ${name} refusé par le serveur.`
  }
}
