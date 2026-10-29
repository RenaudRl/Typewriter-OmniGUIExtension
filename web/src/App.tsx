import { useEffect, useMemo, useState } from 'react'
import { useLiveTitleCompile } from './compiler/useLiveTitleCompile'
import { AssetBrowser } from './components/AssetBrowser'
import { CompiledTitleBadge } from './components/CompiledTitleBadge'
import { EntryFieldsPanel } from './components/EntryFieldsPanel'
import { LayerTreePanel } from './components/LayerTreePanel'
import { LayoutsPanel } from './components/LayoutsPanel'
import { MenuListPanel } from './components/MenuListPanel'
import { BookPagesPanel } from './components/BookPagesPanel'
import { MenuSettingsPanel } from './components/MenuSettingsPanel'
import { PanelResizer } from './components/PanelResizer'
import { isBookMenu } from './model/book'
import { PoolItemPanel } from './components/PoolItemPanel'
import { PropertiesPanel } from './components/PropertiesPanel'
import { SaveStatus } from './components/SaveStatus'
import { StatesPanel } from './components/StatesPanel'
import { StatusBar } from './components/StatusBar'
import { TestPlayerPanel } from './components/TestPlayerPanel'
import { ViewSelector } from './components/ViewSelector'
import { containerMeta } from './model/container'
import { isPublicProfile } from './net/health'
import { ui, validationText } from './net/text'
import { findLayer } from './model/layerOps'
import { newLayer, type LayerType } from './model/layers'
import { attachToView, titleScopes } from './model/viewLayers'
import { MenuCanvas } from './render/MenuCanvas'
import { CanvasErrorBoundary } from './components/CanvasErrorBoundary'
import { useActiveView } from './render/useActiveView'
import { findSelectedMenu, useActiveDoc, useEditorStore } from './state/editorStore'
import { unreferencedViewportWarnings, viewTitleEdits } from './state/savePatch'

export default function App() {
  const bootstrap = useEditorStore((s) => s.bootstrap)
  const pages = useEditorStore((s) => s.pages)
  const selection = useEditorStore((s) => s.selectedMenu)
  const mode = useEditorStore((s) => s.mode)
  const setMode = useEditorStore((s) => s.setMode)
  const zoom = useEditorStore((s) => s.zoom)
  const setZoom = useEditorStore((s) => s.setZoom)
  const showGrid = useEditorStore((s) => s.showGrid)
  const toggleGrid = useEditorStore((s) => s.toggleGrid)
  const undo = useEditorStore((s) => s.undo)
  const redo = useEditorStore((s) => s.redo)
  const isBook = selection
    ? isBookMenu(containerMeta(findSelectedMenu(pages, selection)?.containerType ?? '').serverKey)
    : false
  const navigationStack = useEditorStore((s) => s.navigationStack)
  const popNavigationMenu = useEditorStore((s) => s.popNavigationMenu)
  const addLayer = useEditorStore((s) => s.addLayer)
  const deleteLayer = useEditorStore((s) => s.deleteLayer)
  const patchLayer = useEditorStore((s) => s.patchLayer)
  const selectedLayerId = useEditorStore((s) => s.selectedLayerId)
  const saveDoc = useEditorStore((s) => s.saveDoc)
  const publish = useEditorStore((s) => s.publish)
  const saving = useEditorStore((s) => s.saving)
  const saveError = useEditorStore((s) => s.saveError)
  const migrateDoc = useEditorStore((s) => s.migrateDoc)
  const migrationReport = useEditorStore((s) => s.migrationReport)
  const dismissMigrationReport = useEditorStore((s) => s.dismissMigrationReport)
  const reloadDoc = useEditorStore((s) => s.reloadDoc)

  const assets = useEditorStore((s) => s.assets)
  const doc = useActiveDoc()
  const selectedMenu = findSelectedMenu(pages, selection)
  const { viewId: activeViewId, defaultViewId, attachable, attachableIds } = useActiveView(doc)

  // Publishing a menu that fails validation would put a broken GUI in front of
  // players, so the button is closed off rather than left to fail server-side.
  const hasBlockingErrors = (doc?.validation.errors.length ?? 0) > 0

  const [rightTab, setRightTab] = useState<'slot' | 'layouts' | 'menu' | 'fields' | 'decor' | 'states'>('slot')
  const [publishConfirmationOpen, setPublishConfirmationOpen] = useState(false)
  const liveCompile = useEditorStore((s) => s.liveCompile)
  const liveViewCompiles = useEditorStore((s) => s.liveViewCompiles)
  // Les avertissements du compilateur, plus les viewports que le titre écrit à la main n'affiche pas.
  const docRawEntry = doc?.rawEntry
  const compileWarnings = useMemo(
    () =>
      liveCompile
        ? [
            ...liveCompile.warnings,
            ...(docRawEntry
              ? unreferencedViewportWarnings({ rawEntry: docRawEntry }, liveCompile, viewTitleEdits(liveViewCompiles, [], docRawEntry))
              : []),
          ]
        : [],
    [liveCompile, liveViewCompiles, docRawEntry],
  )
  const selectedPoolItemId = useEditorStore((s) => s.selectedPoolItemId)
  const pageCount = pages.length
  const entryCount = pages.reduce((total, page) => total + page.entries.length, 0)

  // Selecting a real slot on the canvas jumps to its properties tab.
  useEffect(() => {
    if (selectedPoolItemId) setRightTab('slot')
  }, [selectedPoolItemId])

  useEffect(() => {
    bootstrap()
  }, [bootstrap])

  // Continuous title compilation (debounced, reads the live canvas DOM).
  const docLayers = doc?.layers
  const scopes = useMemo(
    () => (docLayers ? titleScopes(docLayers, attachable, defaultViewId) : undefined),
    [docLayers, attachable, defaultViewId],
  )
  useLiveTitleCompile(
    docLayers,
    assets,
    selectedMenu ? containerMeta(selectedMenu.containerType) : null,
    zoom,
    selectedMenu?.entryId ?? null,
    scopes,
  )

  // ─── Keyboard shortcuts ────────────────────────────────────────────────
  useEffect(() => {
    const handler = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement
      const inInput = ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName)

      if (event.ctrlKey || event.metaKey) {
        if (event.key.toLowerCase() === 'z') {
          event.preventDefault()
          if (event.shiftKey) redo()
          else undo()
          return
        }
        if (event.key.toLowerCase() === 'y') {
          event.preventDefault()
          redo()
          return
        }
        if (event.key.toLowerCase() === 's') {
          event.preventDefault()
          void saveDoc()
          return
        }
      }

      if (inInput) return
      const state = useEditorStore.getState()
      if (state.mode !== 'edit' || !state.selectedLayerId) return

      if (event.key === 'Delete' || event.key === 'Backspace') {
        event.preventDefault()
        deleteLayer(state.selectedLayerId)
        return
      }

      const nudge = event.shiftKey ? 18 : 1
      const moves: Record<string, [number, number]> = {
        ArrowLeft: [-nudge, 0],
        ArrowRight: [nudge, 0],
        ArrowUp: [0, -nudge],
        ArrowDown: [0, nudge],
      }
      const move = moves[event.key]
      if (move) {
        event.preventDefault()
        const doc = state.selectedMenu ? state.docs[state.selectedMenu.entryId] : null
        const layer = doc ? findLayer(doc.layers, state.selectedLayerId) : null
        if (layer && !layer.locked) {
          patchLayer(state.selectedLayerId, { x: layer.x + move[0], y: layer.y + move[1] })
        }
      }
    }
    window.addEventListener('keydown', handler)
    return () => window.removeEventListener('keydown', handler)
  }, [undo, redo, saveDoc, deleteLayer, patchLayer])

  const handleAddLayer = (type: LayerType) => {
    if (!selectedMenu) return
    const meta = containerMeta(selectedMenu.containerType)
    const layer = newLayer(
      type,
      `${type.charAt(0).toUpperCase()}${type.slice(1)}`,
      Math.round(meta.widthPx / 2 - 9),
      Math.round(meta.heightPx / 2 - 9),
    )
    addLayer(attachToView(layer, activeViewId, attachableIds))
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <h1>{ui('BTC GUI Editor', 'OmniGUI Editor')}</h1>
        {doc?.dirty && <span className="dirty-badge" title={ui('Modifications non sauvegardées', 'Unsaved changes')}>●</span>}
        <StatusBar />
      </header>

      <div className="workspace">
        <MenuListPanel />
        <PanelResizer
          storageKey="btc-gui-editor.menu-list-width"
          cssVariable="--menu-list-width"
          side="left"
          defaultWidth={280}
        />

        <main className="canvas-area">
          {selectedMenu ? (
            <div className="canvas-column">
              <div className="canvas-toolbar">
                <span className="canvas-title">
                  {selectedMenu.name}
                  <span className="canvas-subtitle">
                    {containerMeta(selectedMenu.containerType).displayName}
                  </span>
                </span>

                <div className="toolbar-controls">
                  <div className="mode-switch">
                    {/* Le retour appartient aux bascules : c'est un déplacement d'écran, pas une
                        commande d'édition. Toujours présent, il dit par son état combien d'écrans
                        sont empilés — apparaître et disparaître le rendait introuvable. */}
                    <button
                      className="nav-back"
                      onClick={() => popNavigationMenu(1)}
                      disabled={navigationStack.length === 0}
                      title={
                        navigationStack.length === 0
                          ? ui('Aucun écran derrière celui-ci', 'No screen behind this one')
                          : ui(
                              `Revenir à l'écran précédent — ${navigationStack.length} derrière`,
                              `Back to the previous screen — ${navigationStack.length} behind`,
                            )
                      }
                    >
                      {ui('← Retour', '← Back')}
                      {navigationStack.length > 0 && (
                        <span className="nav-depth">{navigationStack.length}</span>
                      )}
                    </button>
                    <button
                      className={mode === 'edit' ? 'active' : ''}
                      onClick={() => setMode('edit')}
                      title={ui('Mode Édition : glisser-déposer, propriétés, structure', 'Edit mode: drag and drop, properties, structure')}
                    >
                      {ui('✎ Édition', '✎ Edit')}
                    </button>
                    <button
                      className={mode === 'nav' ? 'active' : ''}
                      onClick={() => setMode('nav')}
                      title={ui('Mode Navigation : tester le menu (scroll, survol, clics)', 'Navigation mode: try the menu (scroll, hover, clicks)')}
                    >
                      ▶ Navigation
                    </button>
                  </div>

                  {mode === 'edit' && (
                    <>
                      <div className="toolbar-group">
                        <button
                          className="icon-button"
                          onClick={undo}
                          disabled={!doc || doc.past.length === 0}
                          title={ui('Annuler (Ctrl+Z)', 'Undo (Ctrl+Z)')}
                        >
                          ↩
                        </button>
                        <button
                          className="icon-button"
                          onClick={redo}
                          disabled={!doc || doc.future.length === 0}
                          title={ui('Rétablir (Ctrl+Shift+Z)', 'Redo (Ctrl+Shift+Z)')}
                        >
                          ↪
                        </button>
                      </div>

                      <select
                        className="add-layer-select"
                        value=""
                        onChange={(e) => {
                          if (e.target.value) handleAddLayer(e.target.value as LayerType)
                        }}
                        title={ui('Ajouter un layer', 'Add a layer')}
                      >
                        <option value="">{ui('+ Ajouter…', '+ Add…')}</option>
                        <option value="image">Image</option>
                        <option value="text">{ui('Texte', 'Text')}</option>
                        <option value="container">{ui('Conteneur Flex', 'Flex container')}</option>
                        <option value="viewport">{ui('Viewport (scroll)', 'Viewport (scrolling)')}</option>
                        <option value="tilemap">Tilemap</option>
                        <option value="ninepatch">Ninepatch</option>
                      </select>

                      {selectedLayerId && (
                        <button
                          className="icon-button danger"
                          onClick={() => deleteLayer(selectedLayerId)}
                          title={ui('Supprimer le layer (Suppr)', 'Delete the layer (Del)')}
                        >
                          🗑
                        </button>
                      )}
                    </>
                  )}

                  <label className="toolbar-label">
                    Zoom
                    <input
                      type="range"
                      min={1}
                      max={6}
                      step={1}
                      value={zoom}
                      onChange={(e) => setZoom(Number(e.target.value))}
                    />
                    ×{zoom}
                  </label>
                  <label className="toolbar-label">
                    <input type="checkbox" checked={showGrid} onChange={toggleGrid} />
                    {ui('Grille', 'Grid')}
                  </label>

                  <ViewSelector />

                  <div className="toolbar-group">
                    <CompiledTitleBadge />
                    <SaveStatus dirty={doc?.dirty ?? false} />
                    <button
                      className="publish-button"
                      onClick={() => setPublishConfirmationOpen(true)}
                      disabled={saving || hasBlockingErrors}
                      title={
                        hasBlockingErrors
                          ? ui(
                            `Corrigez les ${doc?.validation.errors.length} erreur(s) de validation avant de publier`,
                            `Fix the ${doc?.validation.errors.length} validation error(s) before publishing`,
                          )
                          : doc?.dirty
                            ? ui(
                                'Enregistre puis publie le staging Typewriter en production',
                                'Saves, then publishes the Typewriter staging to production',
                              )
                            : ui('Publier le staging Typewriter en production', 'Publish the Typewriter staging to production')
                      }
                    >
                      {ui('Publier', 'Publish')}
                    </button>
                  </div>
                </div>
              </div>

              {saveError && (
                <div className="save-error save-error-row">
                  <span>⚠ {saveError}</span>
                  <button
                    className="icon-button small"
                    title={ui("Recharger l'entry depuis le serveur (abandonne les modifications locales)", 'Reload the entry from the server (discards local changes)')}
                    onClick={() => void reloadDoc()}
                  >
                    {ui('Recharger', 'Reload')}
                  </button>
                </div>
              )}

              {publishConfirmationOpen && (
                <div className="dialog-backdrop" role="presentation">
                  <div className="dialog dialog-small" role="dialog" aria-modal="true" aria-labelledby="publish-dialog-title">
                    <div className="dialog-header">
                      <h2 id="publish-dialog-title">{ui('Confirmer la publication', 'Confirm publishing')}</h2>
                      <button className="icon-button" onClick={() => setPublishConfirmationOpen(false)} aria-label={ui('Fermer', 'Close')}>
                        ✕
                      </button>
                    </div>
                    <p className="panel-info">
                      {ui(
                        'Cette action publie toutes les pages du staging Typewriter, pas uniquement le menu sélectionné.',
                        'This publishes every page of the Typewriter staging, not only the selected menu. The editor restarts afterwards: you will need a new link (run /tw omnigui editor in game).',
                      )}
                    </p>
                    <p>
                      {isPublicProfile() ? (
                        <>
                          <strong>{pageCount}</strong> page{pageCount === 1 ? '' : 's'} ·{' '}
                          <strong>{entryCount}</strong> entr{entryCount === 1 ? 'y' : 'ies'} affected.
                        </>
                      ) : (
                        <>
                          <strong>{pageCount}</strong> page{pageCount === 1 ? '' : 's'} ·{' '}
                          <strong>{entryCount}</strong> entrée{entryCount === 1 ? '' : 's'} concernée{entryCount === 1 ? '' : 's'}.
                        </>
                      )}
                    </p>
                    {doc?.dirty && (
                      <p className="panel-info">
                        {ui(
                          'Les modifications locales du menu courant seront enregistrées et validées avant la publication.',
                          'Local changes to the current menu are saved and validated before publishing.',
                        )}
                      </p>
                    )}
                    <div className="dialog-actions">
                      <button className="publish-button" onClick={() => setPublishConfirmationOpen(false)}>
                        {ui('Annuler', 'Cancel')}
                      </button>
                      <button
                        className="save-button"
                        disabled={saving}
                        onClick={() => {
                          setPublishConfirmationOpen(false)
                          void publish()
                        }}
                      >
                        {ui('Publier toutes les pages', 'Publish all pages')}
                      </button>
                    </div>
                  </div>
                </div>
              )}

              {liveCompile && compileWarnings.length > 0 && (
                <div className="compile-warnings">
                  <strong>{ui('Titre compilé', 'Compiled title')} — {compileWarnings.length} {ui('avertissement(s)', 'warning(s)')} :</strong>
                  <ul>
                    {compileWarnings.map((warning, index) => (
                      <li key={index}>{warning}</li>
                    ))}
                  </ul>
                </div>
              )}

              {doc?.needsMigration && (
                <div className="migration-banner">
                  <span>
                    {doc.migrationReason === 'ghostSlots'
                      ? ui(
                          "Ce menu est encore à l'ancien format : ses slots vivent dans les calques décoratifs. La migration les rattache au vrai layoutPool.",
                          'This menu is still in the old format: its slots live in the decorative layers. Migration attaches them to the real layoutPool.',
                        )
                      : ui(
                          "Ce menu n'a jamais été ouvert ici : ses slots n'ont pas d'identifiant d'éditeur, donc aucun n'est sélectionnable. La migration les pose sans rien changer au rendu.",
                          'This menu was never opened here: its slots have no editor id, so none can be selected. Migration adds them without changing the rendering.',
                        )}
                  </span>
                  <button onClick={() => void migrateDoc()} disabled={saving}>
                    {ui('Migrer vers le modèle unifié', 'Migrate to the unified model')}
                  </button>
                </div>
              )}

              {migrationReport && (
                <div className="migration-report">
                  <span>
                    {ui('Migration terminée', 'Migration done')} : {migrationReport.backfilled} {ui('id(s) ajoutés', 'id(s) added')},{' '}
                    {migrationReport.removed} {ui('slot(s) fantôme(s) supprimé(s)', 'ghost slot(s) removed')}
                    {migrationReport.orphans.length > 0 &&
                      ` — ${migrationReport.orphans.length} ${ui('orphelin(s) à arbitrer', 'orphan(s) to resolve')} : ${migrationReport.orphans
                        .map((orphan) => `${orphan.name} (slot ${orphan.slot})`)
                        .join(', ')}`}
                  </span>
                  <button onClick={dismissMigrationReport}>✕</button>
                </div>
              )}

              {doc && doc.validation.errors.length > 0 && (
                <div className="validation-errors">
                  <strong>{doc.validation.errors.length} {ui('erreur(s) de validation', 'validation error(s)')} :</strong>
                  <ul>
                    {doc.validation.errors.map((issue, index) => (
                      <li key={`${issue.code}-${index}`}>
                        <code>{issue.code}</code> {validationText(issue.code, issue.message)}
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              {doc && doc.validation.warnings.length > 0 && (
                <div className="compile-warnings">
                  <strong>{doc.validation.warnings.length} {ui('avertissement(s) du serveur', 'server warning(s)')} :</strong>
                  <ul>
                    {doc.validation.warnings.map((issue, index) => (
                      <li key={`${issue.code}-${index}`}>
                        <code>{issue.code}</code> {validationText(issue.code, issue.message)}
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              {!doc && (
                <p className="panel-info loading-notice">
                  {ui(
                    'Chargement du menu… l’aperçu, la validation et l’état de migration ne sont pas encore ceux de ce menu.',
                    'Loading the menu… the preview, validation and migration state are not this menu’s yet.',
                  )}
                </p>
              )}

              <div className="canvas-scroll">
                <CanvasErrorBoundary>
                  <MenuCanvas menu={selectedMenu} />
                </CanvasErrorBoundary>
              </div>
            </div>
          ) : (
            <div className="canvas-placeholder">
              <p className="hint">{ui('Sélectionnez un menu dans le panneau de gauche.', 'Select a menu in the left panel.')}</p>
            </div>
          )}
        </main>

        {selectedMenu && mode === 'nav' && (
          <aside className="right-panel">
            <PanelResizer
              storageKey="btc-gui-editor.right-panel-width"
              cssVariable="--right-panel-width"
              side="right"
              defaultWidth={300}
            />
            <TestPlayerPanel />
          </aside>
        )}

        {selectedMenu && mode === 'edit' && (
          <aside className="right-panel">
            <PanelResizer
              storageKey="btc-gui-editor.right-panel-width"
              cssVariable="--right-panel-width"
              side="right"
              defaultWidth={300}
            />
            <div className="right-tabs">
              <button className={rightTab === 'slot' ? 'active' : ''} onClick={() => setRightTab('slot')}>
                Slot
              </button>
              <button className={rightTab === 'layouts' ? 'active' : ''} onClick={() => setRightTab('layouts')}>
                Layouts
              </button>
              <button className={rightTab === 'menu' ? 'active' : ''} onClick={() => setRightTab('menu')}>
                Menu
              </button>
              <button className={rightTab === 'fields' ? 'active' : ''} onClick={() => setRightTab('fields')}>
                {ui('Champs', 'Fields')}
              </button>
              <button className={rightTab === 'decor' ? 'active' : ''} onClick={() => setRightTab('decor')}>
                {ui('Décor', 'Decor')}
              </button>
              <button className={rightTab === 'states' ? 'active' : ''} onClick={() => setRightTab('states')}>
                {ui('États', 'States')}
              </button>
            </div>
            {/* Un livre n'a pas de case : l'onglet Slot n'a rien à y montrer, ses pages si. */}
            {rightTab === 'slot' && (isBook ? <BookPagesPanel /> : <PoolItemPanel />)}
            {rightTab === 'layouts' && <LayoutsPanel />}
            {rightTab === 'menu' && <MenuSettingsPanel />}
            {rightTab === 'fields' && <EntryFieldsPanel />}
            {rightTab === 'decor' && (
              <>
                <LayerTreePanel />
                <PropertiesPanel />
              </>
            )}
            {rightTab === 'states' && (
              <div className="properties-panel">
                <StatesPanel />
              </div>
            )}
          </aside>
        )}
      </div>

      {selectedMenu && mode === 'edit' && <AssetBrowser />}
    </div>
  )
}
