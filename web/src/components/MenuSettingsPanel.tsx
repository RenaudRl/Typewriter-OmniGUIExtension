import { CONTAINERS } from '../model/container'
import { ui } from '../net/text'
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

  if (!doc) return <p className="panel-info">{ui('Sélectionnez un menu.', 'Select a menu.')}</p>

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
        <div className="section-title">{ui('Réglages communs', 'Common settings')}</div>
        <p className="panel-info">
          {ui(
            'Cette entrée d’extension n’expose pas de réglage de conteneur commun. Ses champs propriétaires sont disponibles dans l’onglet « Champs Typewriter ».',
            'This extension entry does not expose a common container setting. Its own fields are available in the “All Typewriter fields” tab.',
          )}
        </p>
      </div>
    )
  }

  return (
    <div className="properties-panel">
      <div className="section-title">{ui('Réglages du menu', 'Menu settings')}</div>

      {showGuiType && <label className="prop-field">
        {ui('Type d\'inventaire (GUI)', 'Inventory type (GUI)')}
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
        {ui('Conteneur (rendu du canvas)', 'Container (canvas rendering)')}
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
          {ui('Taille (slots)', 'Size (slots)')}
          <select
            value={settings.size ?? '54'}
            onChange={(e) => patchSettings({ size: e.target.value })}
          >
            {SIZE_OPTIONS.map((size) => (
              <option key={size} value={size}>
                {size} ({Number(size) / 9} {ui(Number(size) / 9 > 1 ? 'rangées' : 'rangée', Number(size) / 9 > 1 ? 'rows' : 'row')})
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
        {ui('Menu élargi (occupe aussi l\'inventaire du joueur)', 'Extended menu (also uses the player inventory)')}
      </label>}

      {showRefresh && <label className="prop-field">
        {ui('Rafraîchissement auto (ticks, 0 = désactivé)', 'Auto refresh (ticks, 0 = off)')}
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

      {showTemplate && <><div className="section-title">{ui('Template (héritage)', 'Template (inheritance)')}</div>
      <label className="prop-field">
        {ui('Menu de base (baseMenuId)', 'Base menu (baseMenuId)')}
        <select
          value={settings.baseMenuId ?? ''}
          onChange={(e) => patchSettings({ baseMenuId: e.target.value || null })}
        >
          <option value="">{ui('(aucun)', '(none)')}</option>
          {templateChoices.map((choice) => (
            <option key={choice.id} value={choice.id}>
              {choice.name} ({choice.id})
            </option>
          ))}
        </select>
      </label>
      <p className="panel-info">
        {ui(
          'Le layoutPool du template fusionne SOUS celui-ci (même id = surcharge). Les slots hérités s\'affichent grisés sur le canvas.',
          'The template’s layoutPool merges UNDER this one (same id = override). Inherited slots appear greyed out on the canvas.',
        )}
      </p></>}
    </div>
  )
}
