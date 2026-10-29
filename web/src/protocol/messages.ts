import { z } from 'zod'

/**
 * Typed protocol shared with the Kotlin backend (EditorRequestDispatcher).
 *
 * Request:  {"id":"<uuid>","type":"<request-type>","payload":{...}}
 * Response: {"id":"<uuid>","ok":true,"data":{...}} | {"id":"<uuid>","ok":false,"error":"..."}
 * Push:     {"event":"<name>","data":{...}}
 */

// ─── Envelopes ──────────────────────────────────────────────────────────────

export const ResponseEnvelopeSchema = z.object({
  id: z.string(),
  ok: z.boolean(),
  data: z.unknown().optional(),
  error: z.string().optional(),
})
export type ResponseEnvelope = z.infer<typeof ResponseEnvelopeSchema>

export const EventEnvelopeSchema = z.object({
  event: z.string(),
  data: z.unknown(),
})
export type EventEnvelope = z.infer<typeof EventEnvelopeSchema>

/** Request types understood by the backend dispatcher. */
export type RequestType =
  | 'fetchGuiAssets'
  | 'fetchGlyphWidths'
  | 'fetchStatus'
  | 'fetchMenuList'
  | 'createMenu'
  | 'updateMenu'
  | 'patchMenu'
  | 'deleteMenu'
  | 'publish'
  | 'fetchEntryTypes'
  | 'fetchEntrySchemas'
  | 'fetchEntriesByType'
  | 'fetchVocabulary'
  | 'fetchVanillaOverrides'
  | 'exportPack'
  | 'fetchMenuStates'
  | 'fetchMenu'
  | 'migrateMenu'
  | 'fetchButtonTypes'
  | 'fetchAllEntries'
  | 'uploadAsset'
  | 'deleteAsset'
  | 'fetchPerfStats'
  | 'fetchOnlinePlayers'
  | 'testMenuInGame'

// ─── Entry references (trigger/fact pickers) ───────────────────────────────

export const EntryRefSchema = z.object({
  id: z.string(),
  name: z.string().default('Unnamed'),
  type: z.string().default(''),
  pageId: z.string().default(''),
})
export type EntryRef = z.infer<typeof EntryRefSchema>

export const FetchAllEntriesResponseSchema = z.object({
  success: z.boolean(),
  data: z.array(EntryRefSchema).default([]),
  error: z.string().optional(),
})
export type FetchAllEntriesResponse = z.infer<typeof FetchAllEntriesResponseSchema>

// ─── Typewriter generated entry blueprints ─────────────────────────────────

export const EntrySchemaSchema = z.object({
  id: z.string(),
  name: z.string().default(''),
  description: z.string().default(''),
  className: z.string().default(''),
  extension: z.string().default(''),
  tags: z.array(z.string()).default([]),
  dataBlueprint: z.unknown().optional(),
  variableDataBlueprint: z.unknown().optional(),
})
export type EntrySchema = z.infer<typeof EntrySchemaSchema>

export const FetchEntrySchemasResponseSchema = z.object({
  success: z.boolean(),
  schemas: z.array(EntrySchemaSchema).default([]),
  message: z.string().optional(),
})
export type FetchEntrySchemasResponse = z.infer<typeof FetchEntrySchemasResponseSchema>

// ─── Vocabulaire serveur (ensembles fermés) ────────────────────────────────

/**
 * Listes servies par le serveur qui exécutera le menu. Une liste vide signifie « indisponible sur
 * cette plateforme » : le champ correspondant est désactivé, jamais rendu en saisie libre.
 */
export const FetchVocabularyResponseSchema = z.object({
  success: z.boolean(),
  materials: z.array(z.string()).default([]),
  sounds: z.array(z.string()).default([]),
  worlds: z.array(z.string()).default([]),
  potionEffects: z.array(z.string()).default([]),
  permissions: z.array(z.string()).default([]),
  craftEngineItems: z.array(z.string()).default([]),
  contextKeys: z.array(z.string()).default([]),
  error: z.string().optional(),
})
export type Vocabulary = z.infer<typeof FetchVocabularyResponseSchema>

/**
 * Textures vanilla que le resource pack du serveur redéfinit : clé de l'éditeur → chemin retenu.
 *
 * Un objet vide veut dire « ce serveur ne repeint rien », pas « la requête a échoué » : l'aperçu
 * reste alors sur les copies embarquées, ce qui est le bon rendu.
 */
export const FetchVanillaOverridesResponseSchema = z.object({
  success: z.boolean(),
  overrides: z.record(z.string()).default({}),
  error: z.string().optional(),
})

// ─── Button types (ButtonTypeRegistry) ─────────────────────────────────────

export const ButtonTypeInfoSchema = z.object({
  id: z.string(),
  label: z.string(),
  description: z.string().default(''),
  icon: z.string().optional(),
  repeatable: z.boolean().default(false),
  indexed: z.boolean().default(false),
  /** Type carrying an argument after a colon ("DIMENSION:skills"). */
  parameterized: z.boolean().default(false),
  category: z.string().default('general'),
})
export type ButtonTypeInfo = z.infer<typeof ButtonTypeInfoSchema>

export const ButtonTypeContributionSchema = z.object({
  extensionId: z.string(),
  displayName: z.string(),
  prefix: z.string(),
  /** Prefix accepting arbitrary ids (config-driven); types are only suggestions. */
  freeForm: z.boolean().default(false),
  types: z.array(ButtonTypeInfoSchema).default([]),
})
export type ButtonTypeContribution = z.infer<typeof ButtonTypeContributionSchema>

export const FetchButtonTypesResponseSchema = z.object({
  success: z.boolean(),
  contributions: z.array(ButtonTypeContributionSchema).default([]),
  message: z.string().optional(),
})
export type FetchButtonTypesResponse = z.infer<typeof FetchButtonTypesResponseSchema>

// ─── Server-side validation (MenuValidationService) ────────────────────────

export const ValidationIssueSchema = z.object({
  code: z.string(),
  message: z.string(),
  editorId: z.string().optional(),
  path: z.string().default(''),
})
export type ValidationIssue = z.infer<typeof ValidationIssueSchema>

export const ValidationResultSchema = z.object({
  errors: z.array(ValidationIssueSchema).default([]),
  warnings: z.array(ValidationIssueSchema).default([]),
})
export type ValidationResult = z.infer<typeof ValidationResultSchema>

export const EMPTY_VALIDATION: ValidationResult = { errors: [], warnings: [] }

/** Response of `fetchMenu`: raw entry + resolved template chain + validation. */
export const FetchMenuResponseSchema = z.object({
  success: z.boolean(),
  entry: z.record(z.unknown()).optional(),
  pageId: z.string().optional(),
  templates: z
    .array(
      z.object({
        entryId: z.string(),
        name: z.string().default('Unnamed'),
        layoutPool: z.array(z.unknown()).default([]),
        mainLayoutId: z.string().optional(),
        size: z.unknown().optional(),
        views: z.array(z.unknown()).optional(),
        defaultViewId: z.string().nullable().optional(),
      }),
    )
    .default([]),
  validation: ValidationResultSchema.optional(),
  needsMigration: z.boolean().default(false),
  /** 'ghostSlots' = menu réellement en ancien format ; 'missingIds' = menu correct jamais ouvert ici. */
  migrationReason: z.enum(['ghostSlots', 'missingIds']).optional(),
  /** Public host: how many missing editor ids the read wrote back; informational, no interface needs it. */
  editorIdsWritten: z.number().optional(),
  message: z.string().optional(),
})
export type FetchMenuResponse = z.infer<typeof FetchMenuResponseSchema>

/** Response of `migrateMenu`. */
export const MigrateResultSchema = z.object({
  success: z.boolean(),
  backfilled: z.number().default(0),
  removed: z.number().default(0),
  orphans: z
    .array(
      z.object({
        layerId: z.string().default(''),
        name: z.string().default('Slot'),
        slot: z.number().default(0),
        x: z.number().default(0),
        y: z.number().default(0),
        material: z.string().optional(),
      }),
    )
    .default([]),
  validation: ValidationResultSchema.optional(),
  message: z.string().optional(),
  error: z.string().optional(),
})
export type MigrateResult = z.infer<typeof MigrateResultSchema>

// ─── Domain payloads ────────────────────────────────────────────────────────

/** A GUI menu entry as exposed by EntryBridgeService.transformEntryToGuiMenuInfo. */
export const GuiMenuInfoSchema = z.object({
  entryId: z.string(),
  name: z.string().default('Unnamed'),
  pageId: z.string(),
  type: z.string().default('open_gui'),
  containerType: z.string().default('CHEST_6_ROW'),
  layers: z.array(z.unknown()).default([]),
  layoutPool: z.array(z.unknown()).default([]),
  size: z.unknown().optional(),
  mainLayoutId: z.string().optional(),
  title: z.unknown().optional(),
  /** Complete source entry used by the lossless fallback save path. */
  rawEntry: z.record(z.unknown()).optional(),
})
export type GuiMenuInfo = z.infer<typeof GuiMenuInfoSchema>

export const MenuPageSchema = z.object({
  pageId: z.string(),
  entries: z.array(GuiMenuInfoSchema).default([]),
})
export type MenuPage = z.infer<typeof MenuPageSchema>

export const FetchMenuListResponseSchema = z.object({
  success: z.boolean(),
  data: z.array(MenuPageSchema).default([]),
  /**
   * Entrées qui ouvrent un menu sans en être un, et le menu qu'elles ouvrent.
   *
   * `gui:open` vise une entrée déclenchable : sans cette table, un onglet qui passe par une action
   * d'extension (les grilles de quêtes, la boutique) paraît inerte dans l'aperçu.
   */
  aliases: z.record(z.string(), z.string()).default({}),
  message: z.string().optional(),
})
export type FetchMenuListResponse = z.infer<typeof FetchMenuListResponseSchema>

export const BridgeResultSchema = z.object({
  success: z.boolean(),
  message: z.string().optional(),
  error: z.string().optional(),
  /** Stable refusal code (e.g. `NAME_COLLISION` for `uploadAsset`); `error` is for logs, not for display. */
  code: z.string().optional(),
  entryId: z.string().optional(),
  /** Present when the server rejected the mutation on validation errors. */
  validation: ValidationResultSchema.optional(),
  /** With `error: 'conflict'`: JSON pointers another client changed since the baseline (R3.7). */
  conflicts: z.array(z.string()).optional(),
  /** `publish` on the public host: the editor restarts right after this answer, the socket closes. */
  reloading: z.boolean().optional(),
})
export type BridgeResult = z.infer<typeof BridgeResultSchema>

// ─── Runtime config injected by the backend (gui-config.js) ────────────────

export interface GuiRuntimeConfig {
  wsPath?: string
  httpPort?: number
  authRequired?: boolean
}

declare global {
  interface Window {
    __GUI_CONFIG__?: GuiRuntimeConfig
  }
}

export function runtimeConfig(): GuiRuntimeConfig {
  return window.__GUI_CONFIG__ ?? {}
}
