/**
 * Calcul du patch d'une sauvegarde : ce qui a changé depuis la dernière réponse du serveur.
 *
 * L'éditeur sauvegarde en delta plutôt qu'en réécrivant l'entrée : c'est ce qui permet à deux
 * sessions de travailler sur des menus différents de la même page sans s'écraser, et ce qui rend un
 * conflit visible au lieu de silencieux.
 *
 * Le calcul est pur — aucun réseau, aucun store. L'envoi, le repli en sauvegarde complète et la
 * remontée d'erreur restent au store, seul propriétaire de ces effets.
 */

import { compilationOwnsTitle, storedTitle } from '../model/menuTitle'
import { readViews } from '../model/menuViews'
import { ui } from '../net/text'
import { deepEqual, diffField, type PatchOp } from '../model/jsonPatch'
import { serializePool, type PoolElement } from '../model/pool'
import type { CompileResult } from '../compiler/titleCompiler'
import { diffUnmanagedEntryFields, type StatesLoadStatus } from './entrySerialization'

/** Réglages de menu portés par les panneaux typés, dans l'ordre d'émission des opérations. */
export const SETTINGS_FIELDS = [
  'guiType',
  'containerType',
  'size',
  'autoRefreshTicks',
  'baseMenuId',
] as const

export type SettingsField = (typeof SETTINGS_FIELDS)[number]
export type MenuSettingsShape = Record<SettingsField, string | number | null>

/** Ce dont le calcul du patch a besoin : l'état édité et la ligne de base du serveur. */
export interface SavableDoc {
  rawEntry: Record<string, unknown>
  baselineRawEntry: Record<string, unknown>
  layers: unknown[]
  baselineLayers: unknown[]
  pool: PoolElement[]
  baselinePool: PoolElement[]
  mainLayoutId: string | null
  baselineMainLayoutId: string | null
  settings: MenuSettingsShape
  baselineSettings: MenuSettingsShape
  states: Record<string, unknown>
  baselineStates: Record<string, unknown>
  statesStatus: StatesLoadStatus
  /** Faux quand le serveur n'a jamais renvoyé d'états : la ligne de base est alors *absente*, pas vide. */
  hadServerStates: boolean
}

/**
 * Opérations du titre compilé en continu, ou aucune.
 *
 * Le titre n'est repris que si la compilation le **possède** : un titre écrit à la main dans
 * l'entrée ne doit pas être remplacé par le rendu des calques.
 *
 * Quand le dernier calque compilable disparaît (BD-04), le titre est vidé et le reçu retiré : le titre
 * ne vient plus des calques, un titre saisi ensuite à la main ne sera pas écrasé par la compilation vide.
 *
 * @param viewTitles titres de vue de la sauvegarde : le reçu ne porte les glyphes que d'eux en plus du
 *        titre du menu, donc sans eux un titre inchangé suffit à ne rien écrire.
 */
export function compiledTitleOps(
  doc: Pick<SavableDoc, 'rawEntry' | 'baselineRawEntry'>,
  compile: CompileResult | null,
  currentTitle: unknown,
  viewTitles: ViewTitleEdits = {},
): PatchOp[] {
  if (!compile) return []
  // Les viewports ne dépendent pas du titre du menu : un viewport rattaché à une vue doit être cuit
  // même quand le titre du menu est écrit à la main. Sans viewport, ces opérations sont vides.
  const viewports = viewportOps(doc.baselineRawEntry, compile)
  if (!compilationOwnsTitle(doc.rawEntry, compile)) return viewports
  if (compile.elementCount === 0) return [...releaseTitleOps(doc.baselineRawEntry, currentTitle, compile), ...viewports]
  const receipt = serializeProviders(compile)
  // Le reçu porte aussi les glyphes des titres de vue : il peut changer sans que le titre du menu bouge.
  const receiptStale = Object.keys(viewTitles).length > 0 && !deepEqual(doc.baselineRawEntry[RECEIPT_FIELD] ?? [], receipt)
  if (compile.title === currentTitle && !receiptStale) return viewports
  return [
    { op: 'add', path: '/title', value: compile.title },
    { op: 'add', path: `/${RECEIPT_FIELD}`, value: receipt },
    ...viewports,
  ]
}

const RECEIPT_FIELD = '_compiled_font_providers'

const VIEWPORT_TAG = /<gui_viewport:([0-9a-f]{8})>/g

/** Clés des viewports qu'un titre affiche (`<gui_viewport:KEY>`). */
function viewportKeysIn(title: string | null | undefined): string[] {
  return title ? Array.from(title.matchAll(VIEWPORT_TAG), (match) => match[1]) : []
}

/**
 * Clés des viewports qu'un titre de l'entrée affiche, une fois les titres de vue de [viewTitles] posés :
 * le titre du menu tel qu'il est stocké, et celui de chaque vue.
 */
function shownViewportKeys(rawEntry: Record<string, unknown>, viewTitles: ViewTitleEdits): Set<string> {
  const titles = [storedTitle(rawEntry), ...readViews(withViewTitles(rawEntry, viewTitles)).map((view) => view.title)]
  return new Set(titles.flatMap(viewportKeysIn))
}

/**
 * Les viewports de [compile] que la sauvegarde doit cuire. Quand la compilation possède le titre du
 * menu, tous : leur balise y est. Quand le titre est écrit à la main, seuls ceux que ce titre (ou un
 * titre de vue) affiche : un viewport qu'aucun titre n'affiche gaspillerait du budget d'atlas pour rien.
 * Rend [compile] lui-même quand rien ne change, pour que la page sans viewport garde le même patch.
 */
export function referencedViewports(
  doc: Pick<SavableDoc, 'rawEntry'>,
  compile: CompileResult | null,
  viewTitles: ViewTitleEdits = {},
): CompileResult | null {
  if (!compile?.viewports?.length || compilationOwnsTitle(doc.rawEntry, compile)) return compile
  const shown = shownViewportKeys(doc.rawEntry, viewTitles)
  const kept = compile.viewports.filter((viewport) => shown.has(viewport.key))
  if (kept.length === compile.viewports.length) return compile
  const next = { ...compile }
  if (kept.length > 0) next.viewports = kept
  else delete next.viewports
  return next
}

/** Avertissements de l'éditeur : un viewport que le titre écrit à la main n'affiche pas n'est pas cuit. */
export function unreferencedViewportWarnings(
  doc: Pick<SavableDoc, 'rawEntry'>,
  compile: CompileResult | null,
  viewTitles: ViewTitleEdits = {},
): string[] {
  const baked = new Set(referencedViewports(doc, compile, viewTitles)?.viewports?.map((viewport) => viewport.key))
  return (compile?.viewports ?? [])
    .filter((viewport) => !baked.has(viewport.key))
    .map((viewport) =>
      ui(
        `Viewport "${viewport.name}" : aucun titre n'affiche sa balise <gui_viewport:${viewport.key}> (le titre du menu est écrit à la main) — il n'est pas cuit, absent en jeu. Ajouter la balise au titre, ou laisser les calques écrire le titre.`,
        `Viewport "${viewport.name}": no title shows its <gui_viewport:${viewport.key}> tag (the menu title is written by hand) — it is not baked, absent in game. Add the tag to the title, or let the layers write the title.`,
      ))
}

/** Spécifications des viewports défilants que le serveur cuit en planches (`ViewportPack.kt`). */
export const VIEWPORTS_FIELD = '_compiled_viewports'

/** Le champ suit la compilation : écrit s'il change, retiré quand plus aucun viewport n'est compilé. */
function viewportOps(baselineRawEntry: Record<string, unknown>, compile: CompileResult): PatchOp[] {
  const next = compile.viewports ?? []
  if (next.length === 0) {
    // `!== undefined` et non `in` : la recopie après sauvegarde pose la clé à `undefined` (compiledEntryOverride).
    return baselineRawEntry[VIEWPORTS_FIELD] !== undefined ? [{ op: 'remove', path: `/${VIEWPORTS_FIELD}` }] : []
  }
  return deepEqual(baselineRawEntry[VIEWPORTS_FIELD], next) ? [] : [{ op: 'add', path: `/${VIEWPORTS_FIELD}`, value: next }]
}

function serializeProviders(compile: CompileResult) {
  return compile.fontProviders.map((provider) => ({
    assetId: provider.assetId,
    file: provider.file,
    char: provider.charEscaped,
    height: provider.height,
    ascent: provider.ascent,
  }))
}

/**
 * Titre à écrire sur chaque vue de l'entrée, par identifiant de vue : le titre compilé, ou `null`
 * pour retirer celui qui n'a plus de source. Une vue absente n'est pas touchée — un titre écrit à la
 * main sur une vue sans calque rattaché reste.
 */
export type ViewTitleEdits = Readonly<Record<string, string | null>>

/**
 * @param compiles compilation de chaque vue qui a des calques rattachés ; sans élément compilable, le
 *        titre est retiré comme celui du menu (BD-04), mais seulement s'il vient du compilateur.
 * @param released vues qui ont perdu tous leurs calques depuis la base : retirées, et plus fortes
 *        qu'une compilation périmée.
 * @param rawEntry l'entrée telle qu'éditée, pour savoir qui a écrit le titre actuel de chaque vue.
 */
export function viewTitleEdits(
  compiles: Readonly<Record<string, CompileResult>>,
  released: readonly string[],
  rawEntry: Record<string, unknown>,
): ViewTitleEdits {
  const edits: Record<string, string | null> = {}
  const storedTitles = new Map(readViews(rawEntry).map((view) => [view.id, view.title]))
  for (const [viewId, compile] of Object.entries(compiles)) {
    if (compile.elementCount > 0) edits[viewId] = compile.title
    else if (isCompiledGlyphTitle(storedTitles.get(viewId))) edits[viewId] = null
  }
  for (const viewId of released) edits[viewId] = null
  return edits
}

// Seul le compilateur écrit un glyphe privé ou une balise `<gui_viewport:…>` dans un titre : leur
// présence prouve qu'il le possédait.
// shortcut: un titre compilé fait de texte seul n'est pas reconnu, il reste ; à revoir si le cas se présente.
function isCompiledGlyphTitle(title: string | null | undefined): boolean {
  return title !== null && title !== undefined && (/\p{Co}/u.test(title) || title.includes('<gui_viewport:'))
}

/**
 * L'entrée avec les titres de vue de [edits] posés sur ses `views[]`. Retourne [rawEntry] lui-même
 * quand rien ne change — l'identité sert au calcul des modifications. Une vue héritée, qui n'est pas
 * dans `views[]`, n'est pas touchée : l'éditeur ne peut pas la redéclarer sans perdre ses cadres.
 */
export function withViewTitles(rawEntry: Record<string, unknown>, edits: ViewTitleEdits): Record<string, unknown> {
  const views = rawEntry.views
  if (!Array.isArray(views) || Object.keys(edits).length === 0) return rawEntry
  let changed = false
  const next = views.map((view: unknown) => {
    if (typeof view !== 'object' || view === null) return view
    const { id, title } = view as { id?: unknown; title?: unknown }
    if (typeof id !== 'string' || !Object.hasOwn(edits, id)) return view
    const edit = edits[id]
    if (edit === null) {
      if (!('title' in view)) return view
      changed = true
      const without = { ...view } as Record<string, unknown>
      delete without.title
      return without
    }
    if (title === edit) return view
    changed = true
    return { ...view, title: edit }
  })
  return changed ? { ...rawEntry, views: next } : rawEntry
}

/**
 * Le périmètre du menu est vide : son titre est vidé. Le reçu n'est retiré que si plus aucune vue
 * n'y a de glyphe à hauteur propre — sinon le serveur ne retrouverait plus le glyphe de leur titre.
 */
function releaseTitleOps(baselineRawEntry: Record<string, unknown>, currentTitle: unknown, compile: CompileResult): PatchOp[] {
  const viewReceipt = serializeProviders(compile)
  const keepsReceipt = viewReceipt.length > 0
  return [
    ...(currentTitle ? [{ op: 'add', path: '/title', value: '' } as PatchOp] : []),
    ...(keepsReceipt && !deepEqual(baselineRawEntry[RECEIPT_FIELD], viewReceipt)
      ? [{ op: 'add', path: `/${RECEIPT_FIELD}`, value: viewReceipt } as PatchOp]
      : []),
    ...(!keepsReceipt && RECEIPT_FIELD in baselineRawEntry ? [{ op: 'remove', path: `/${RECEIPT_FIELD}` } as PatchOp] : []),
  ]
}

/**
 * Champs à recopier dans la ligne de base locale après une sauvegarde acceptée.
 *
 * Le serveur applique le patch mais ne renvoie pas l'entrée : sans cette recopie, la ligne de base
 * ignorerait le titre compilé et la sauvegarde suivante le réémettrait indéfiniment.
 */
export function compiledEntryOverride(
  doc: Pick<SavableDoc, 'rawEntry'>,
  compile: CompileResult | null,
): Record<string, unknown> {
  if (!compile) return {}
  const viewports = { [VIEWPORTS_FIELD]: compile.viewports?.length ? compile.viewports : undefined }
  if (!compilationOwnsTitle(doc.rawEntry, compile)) return viewports
  if (compile.elementCount === 0) {
    const viewReceipt = serializeProviders(compile)
    return { title: '', [RECEIPT_FIELD]: viewReceipt.length > 0 ? viewReceipt : undefined, ...viewports }
  }
  return { title: compile.title, [RECEIPT_FIELD]: serializeProviders(compile), ...viewports }
}

/** Une opération par réglage modifié ; un réglage vidé est retiré, pas mis à `null`. */
export function settingsOps(doc: Pick<SavableDoc, 'settings' | 'baselineSettings'>): PatchOp[] {
  return SETTINGS_FIELDS.flatMap((field) => {
    const next = doc.settings[field]
    if (next === doc.baselineSettings[field]) return []
    if (next === null) {
      return doc.baselineSettings[field] === null ? [] : [{ op: 'remove', path: `/${field}` } as PatchOp]
    }
    return [{ op: 'add', path: `/${field}`, value: next } as PatchOp]
  })
}

/**
 * Vrai si le document courant a été modifié depuis l'instantané `sent` dont le patch est parti.
 *
 * Une sauvegarde est asynchrone : l'auteur peut éditer pendant l'aller-retour. Les modifications sont
 * toujours des copies (jamais une mutation en place), donc l'identité des champs suffit ; une égalité
 * de valeur rendue par une nouvelle copie compte comme modifiée, au pire un enregistrement à vide.
 */
export function editedSince(sent: SavableDoc, current: SavableDoc): boolean {
  return (
    sent.layers !== current.layers ||
    sent.pool !== current.pool ||
    sent.mainLayoutId !== current.mainLayoutId ||
    sent.settings !== current.settings ||
    // États arrivés pendant l'envoi : un chargement, pas une édition.
    (sent.statesStatus === 'loaded' && sent.states !== current.states) ||
    sent.rawEntry !== current.rawEntry
  )
}

/**
 * Opérations de `_visual_layers`.
 *
 * `baselineLayers` est le tableau passé par `parseLayers`, qui écarte les slots fantômes et les
 * calques invalides : ses index ne sont plus ceux du tableau du serveur. Dès qu'il est plus court que
 * le tableau brut, une opération par index modifierait un autre élément ; le champ est alors réécrit
 * en entier — ce qui retire aussi ces slots fantômes et calques invalides, comme toute écriture complète.
 */
export function visualLayersOps(
  doc: Pick<SavableDoc, 'baselineRawEntry' | 'baselineLayers' | 'layers'>,
): PatchOp[] {
  const ops = diffField('_visual_layers', doc.baselineLayers, doc.layers)
  const rawBaseline = doc.baselineRawEntry._visual_layers
  const wasFiltered = Array.isArray(rawBaseline) && rawBaseline.length !== doc.baselineLayers.length
  return ops.length > 0 && wasFiltered
    ? [{ op: 'replace', path: '/_visual_layers', value: doc.layers }]
    : ops
}

/**
 * Patch complet d'une sauvegarde. Une liste vide signifie « rien n'a changé » — le document est
 * alors propre, sans aller-retour réseau.
 */
export function buildSavePatch(
  doc: SavableDoc,
  compile: CompileResult | null,
  currentTitle: unknown,
  viewTitles: ViewTitleEdits = {},
): PatchOp[] {
  return [
    ...diffUnmanagedEntryFields(doc.baselineRawEntry, withViewTitles(doc.rawEntry, viewTitles)),
    ...visualLayersOps(doc),
    ...diffField('layoutPool', serializePool(doc.baselinePool), serializePool(doc.pool)),
    ...(doc.mainLayoutId !== doc.baselineMainLayoutId
      ? [{ op: 'add', path: '/mainLayoutId', value: doc.mainLayoutId } as PatchOp]
      : []),
    ...settingsOps(doc),
    ...compiledTitleOps(doc, referencedViewports(doc, compile, viewTitles), currentTitle, viewTitles),
    // Jamais hors `loaded` : sans les états du serveur, le champ entier serait écrasé par `{}`.
    ...(doc.statesStatus === 'loaded'
      ? diffField('_gui_states', doc.hadServerStates ? doc.baselineStates : undefined, doc.states)
      : []),
  ]
}
