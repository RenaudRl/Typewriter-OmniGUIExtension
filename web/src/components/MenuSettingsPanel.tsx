import { CONTAINERS } from '../model/container'
import { useActiveDoc, useEditorStore } from '../state/editorStore'

/**
 * Menu-level settings panel (top-level fields of the open_gui entry):
 * container type, inventory size, autoRefreshTicks, template (baseMenuId).
 * The MiniMessage title itself is composed visually via the decorative layers.
 */

const GUI_TYPES = [
  'CUSTOM',
  'CHEST',
  'DISPENSER',
  'HOPPER',
  'BREWING',
  'FURNACE',
  'ANVIL',
  'BEACON',
  'MERCHANT',
] as const

const SIZE_OPTIONS = ['9', '18', '27', '36', '45', '54'] as const

export function MenuSettingsPanel() {
  const doc = useActiveDoc()
  const patchSettings = useEditorStore((s) => s.patchSettings)
  const patchRawEntryField = useEditorStore((s) => s.patchRawEntryField)
  const pages = useEditorStore((s) => s.pages)
  const selectedMenu = useEditorStore((s) => s.selectedMenu)

  if (!doc) return <p className="panel-info">Sélectionnez un menu.</p>

  const settings = doc.settings
  const containerKeys = Object.keys(CONTAINERS)
  const selectedEntry = selectedMenu
    ? pages.flatMap((page) => page.entries).find((entry) => entry.entryId === selectedMenu.entryId)
    : null
  const isOpenGui = selectedEntry?.type === 'open_gui' || selectedEntry?.type?.endsWith(':open_gui') === true
  const hasField = (field: string) => isOpenGui || field in doc.rawEntry
  const showGuiType = hasField('guiType')
  const showContainer = isOpenGui || 'containerType' in doc.rawEntry
  const showSize = hasField('size')
  const showRefresh = hasField('autoRefreshTicks')
  const showTemplate = hasField('baseMenuId')
  // Réglage du conteneur au même titre que la taille, alors qu'il ne figurait que dans la liste
  // générique des champs Typewriter.
  const showExtend = 'extendToPlayerInventory' in doc.rawEntry

  // Other open_gui menus, offered as baseMenuId templates.
  const templateChoices = pages
    .flatMap((page) => page.entries)
    .filter((entry) => entry.entryId !== selectedMenu?.entryId)
    .map((entry) => ({ id: entry.entryId, name: entry.name }))

  if (!showGuiType && !showContainer && !showSize && !showRefresh && !showTemplate && !showExtend) {
    return (
      <div className="properties-panel">
        <div className="section-title">Réglages communs</div>
        <p className="panel-info">
          Cette entrée d’extension n’expose pas de réglage de conteneur commun. Ses champs
          propriétaires sont disponibles dans l’onglet « Champs Typewriter ».
        </p>
      </div>
    )
  }

  return (
    <div className="properties-panel">
      <div className="section-title">Réglages du menu</div>

      {showGuiType && <label className="prop-field">
        Type d'inventaire (GUI)
        <select
          value={settings.guiType ?? 'CUSTOM'}
          onChange={(e) => patchSettings({ guiType: e.target.value })}
        >
          {GUI_TYPES.map((type) => (
            <option key={type} value={type}>
              {type}
            </option>
          ))}
        </select>
      </label>}

      {showContainer && <label className="prop-field">
        Conteneur (rendu du canvas)
        <select
          value={settings.containerType ?? doc.settings.containerType ?? 'CHEST_6_ROW'}
          onChange={(e) => patchSettings({ containerType: e.target.value })}
        >
          {containerKeys.map((key) => (
            <option key={key} value={key}>
              {CONTAINERS[key].displayName}
            </option>
          ))}
        </select>
      </label>}

      {showSize && (settings.guiType === 'CUSTOM' || settings.guiType == null) && (
        <label className="prop-field">
          Taille (slots)
          <select
            value={settings.size ?? '54'}
            onChange={(e) => patchSettings({ size: e.target.value })}
          >
            {SIZE_OPTIONS.map((size) => (
              <option key={size} value={size}>
                {size} ({Number(size) / 9} rangée{Number(size) / 9 > 1 ? 's' : ''})
              </option>
            ))}
          </select>
        </label>
      )}

      {showExtend && <label className="prop-field prop-field-inline">
        <input
          type="checkbox"
          checked={doc.rawEntry.extendToPlayerInventory === true}
          onChange={(e) => patchRawEntryField('extendToPlayerInventory', e.target.checked)}
        />
        Menu élargi (occupe aussi l'inventaire du joueur)
      </label>}

      {showRefresh && <label className="prop-field">
        Rafraîchissement auto (ticks, 0 = désactivé)
        <input
          type="number"
          min={0}
          value={settings.autoRefreshTicks ?? 0}
          onChange={(e) => {
            const parsed = Number(e.target.value)
            if (!Number.isNaN(parsed)) patchSettings({ autoRefreshTicks: parsed })
          }}
        />
      </label>}

      {showTemplate && <><div className="section-title">Template (héritage)</div>
      <label className="prop-field">
        Menu de base (baseMenuId)
        <select
          value={settings.baseMenuId ?? ''}
          onChange={(e) => patchSettings({ baseMenuId: e.target.value || null })}
        >
          <option value="">(aucun)</option>
          {templateChoices.map((choice) => (
            <option key={choice.id} value={choice.id}>
              {choice.name} ({choice.id})
            </option>
          ))}
        </select>
      </label>
      <p className="panel-info">
        Le layoutPool du template fusionne SOUS celui-ci (même id = surcharge). Les slots hérités
        s'affichent grisés sur le canvas.
      </p></>}
    </div>
  )
}
