import { BridgeResultSchema } from '../protocol/messages'
import { OWNER_OFFLINE_TEXT, ui } from '../net/text'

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
 * Message d'un import refusé (français pour l'éditeur BTC, anglais pour le public), ou null quand le serveur l'a accepté.
 *
 * Le serveur répond `success:false` avec un `code` stable (l'`error` anglais sert aux journaux) :
 * l'ignorer laissait l'auteur devant un import « réussi » dont l'image n'apparaissait jamais.
 */
export function uploadFailure(raw: unknown, fileName: string): string | null {
  const parsed = BridgeResultSchema.safeParse(raw)
  if (parsed.success && parsed.data.success) return null

  const code = parsed.success ? parsed.data.code : undefined
  const name = ui(`« ${fileName} »`, `"${fileName}"`)
  switch (code) {
    case 'TOO_LARGE':
      return ui(`${name} dépasse 5 Mo : import refusé.`, `${name} is over 5 MB: import refused.`)
    case 'NOT_PNG':
      return ui(`${name} n’est pas un PNG valide : import refusé.`, `${name} is not a valid PNG: import refused.`)
    case 'BAD_DIMENSIONS':
      return ui(`${name} dépasse 1024 × 1024 pixels : import refusé.`, `${name} is larger than 1024 x 1024 pixels: import refused.`)
    case 'INVALID_NAME':
      return ui(
        `Le nom ${name} ne donne pas un identifiant de texture valide : renommez le fichier.`,
        `The name ${name} does not give a valid texture id: rename the file (letters, digits and underscores).`,
      )
    case 'NAME_COLLISION':
      return ui(
        `${name} donnerait le même identifiant qu’une image déjà importée sous un autre nom : renommez le fichier. L’image existante est conservée.`,
        `${name} would get the same id as an image already imported under another name: rename the file. The existing image was kept.`,
      )
    case 'UNAUTHORIZED':
      return ui(`Session expirée : reconnectez-vous.`, `Your session has expired: sign in again.`)
    case 'FORBIDDEN':
      return ui(`Import refusé par le serveur.`, `The server refused this page's request. Open the editor from the link shown in game.`)
    case 'TIMEOUT':
      return ui(`Import de ${name} trop lent : réessayez.`, `Importing ${name} took too long: try again.`)
    case 'UNAVAILABLE':
      return ui(
        `Serveur occupé pendant l'import de ${name} : réessayez.`,
        `The server is busy or could not check your permission while importing ${name}: try again shortly.`,
      )
    case 'ownerOffline':
      return ui(`Import de ${name} impossible : le joueur est hors ligne.`, OWNER_OFFLINE_TEXT)
    case 'NETWORK':
      return ui(`Serveur injoignable pendant l'import de ${name}.`, `The server could not be reached while importing ${name}.`)
    default:
      return ui(`Import de ${name} refusé par le serveur.`, `The server refused to import ${name}.`)
  }
}
