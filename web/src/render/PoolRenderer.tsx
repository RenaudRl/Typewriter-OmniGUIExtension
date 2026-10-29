import { useMemo } from 'react'
import type { ContainerMeta } from '../model/container'
import { addressableSlots, slotSpanBox } from '../model/container'
import { drawnSlots, overlappedKeys } from '../model/drawnSlots'
import type { PoolElement } from '../model/pool'
import { resolveNavigation } from '../model/navigation'
import { scrollViewports } from '../model/scrollBounds'
import { evaluateActiveState, mergedLayoutOverrides, mergedSlotOverrides, type LayerOverride } from '../model/states'
import { useEditorStore } from '../state/editorStore'
import { MaterialIcon } from './MaterialIcon'
import { projectPool, type RenderedSlot } from './poolProjection'
import { useActiveView } from './useActiveView'

/**
 * Renders the REAL slots of the layoutPool on the canvas grid (unified model).
 *
 * Walks the layout graph from the main layout (composite → children,
 * scrollable → inner clipped by the preview offset, frame → offset children,
 * paginated → current preview page) and projects every reachable item to its
 * on-screen cell. Items are selectable and draggable (grid-snapped);
 * interaction is delegated to MenuCanvas via `data-pool-item-id` attributes.
 */

interface PoolRendererProps {
  pool: PoolElement[]
  meta: ContainerMeta
  mainLayoutId: string | null
  /** True when the menu projects itself over the player-inventory rows (slots 54–89). */
  extended: boolean
}

export function PoolRenderer({ pool, meta, mainLayoutId, extended }: PoolRendererProps) {
  const selectedPoolItemId = useEditorStore((s) => s.selectedPoolItemId)
  const pagePreview = useEditorStore((s) => s.poolPagePreview)
  const scrollPreview = useEditorStore((s) => s.poolScrollPreview)
  const mode = useEditorStore((s) => s.mode)
  const testFacts = useEditorStore((s) => s.testFacts)
  const testPermissions = useEditorStore((s) => s.testPermissions)
  const doc = useEditorStore((s) => s.docs[s.selectedMenu?.entryId ?? ''])
  const manualStateId = useEditorStore((s) => s.activeStateId)
  const assets = useEditorStore((s) => s.assets)
  const testPlayer = useMemo(
    () => ({ facts: testFacts, permissions: testPermissions }),
    [testFacts, testPermissions],
  )
  const activeStateId = mode === 'nav' && doc
    ? evaluateActiveState(doc.states, testPlayer)
    : manualStateId
  // Recalculés à chaque rendu, ces deux objets changeaient d'identité et faisaient reprojeter les
  // 1 190 slots du canevas à chaque frappe dans un champ de propriété.
  const slotOverrides = useMemo(
    () => (activeStateId && doc ? mergedSlotOverrides(doc.states, activeStateId, testPlayer) : EMPTY_OVERRIDES),
    [activeStateId, doc, testPlayer],
  )
  const layoutOverrides = useMemo(
    () => (activeStateId && doc ? mergedLayoutOverrides(doc.states, activeStateId) : EMPTY_LAYOUT_OVERRIDES),
    [activeStateId, doc],
  )

  const slotCount = addressableSlots(meta, extended)
  const inheritedPool = doc?.inheritedPool ?? EMPTY_POOL
  const inheritedOwners = doc?.inheritedOwners ?? EMPTY_OWNERS
  // Vues et layouts fusionnent comme au runtime (`MenuViewSupport.inherit`) : le menu l'emporte
  // sur son template. Une projection séparée par pool ne peut pas résoudre un cadre `@view` d'un
  // châssis hérité vers un layout du menu — c'est ce qui rendait ces menus vides.
  const { views, viewId } = useActiveView(doc)

  const stackDepth = useEditorStore((s) => s.navigationStack.length)
  const { slots: projected, emptyViewFrames } = useMemo(
    () => projectPool({
      pool, inheritedPool, meta, slotCount, mainLayoutId,
      pagePreview, scrollPreview, slotOverrides, layoutOverrides, assets, views, activeViewId: viewId,
      inheritedOwners, testPlayer, hideUnmetSlots: mode === 'nav',
    }),
    [pool, inheritedPool, meta, slotCount, mainLayoutId, pagePreview, scrollPreview,
      slotOverrides, layoutOverrides, assets, views, viewId, inheritedOwners, testPlayer, mode],
  )

  // Le moteur ne dessine pas tout ce qu'il produit : un retour sans écran derrière est retiré, et
  // une case ne garde qu'un slot. Le mode navigation reproduit ces deux réductions ; le mode
  // édition garde tout et se contente de signaler le recouvrement, sinon un slot recouvert
  // deviendrait impossible à sélectionner — donc impossible à démêler.
  const slots = useMemo(
    () => (mode === 'nav' ? drawnSlots(projected, stackDepth) : projected),
    [projected, mode, stackDepth],
  )
  const overlapped = useMemo(
    () => (mode === 'nav' ? EMPTY_OVERLAPS : overlappedKeys(projected)),
    [projected, mode],
  )

  /**
   * Ouvre l'entrée qui déclare un slot hérité, et l'y sélectionne.
   *
   * Un slot du châssis appartient à une autre entrée : le modifier ici en ferait une copie, qui
   * divergerait du châssis sans que rien ne le signale. Aller à la source est la seule façon de
   * l'éditer une fois pour tous les menus qui en héritent.
   */
  const openOwner = (slot: RenderedSlot) => {
    if (!slot.ownerEntryId) return
    const store = useEditorStore.getState()
    store.pushNavigationMenu(slot.ownerEntryId, slot.itemEditorId)
    store.setNavigationNotice(`Slot du châssis « ${slot.ownerEntryId} » — ouvert à sa source.`)
  }

  const handleNavigate = (slot: RenderedSlot) => {
    const store = useEditorStore.getState()
    const resolvedPool = [...inheritedPool, ...pool]
    const { effect, notice } = resolveNavigation(slot.nav, {
      pool: resolvedPool,
      pages: pagePreview,
      scrolls: scrollPreview,
      ownLayoutId: slot.layoutId,
      knownViewIds: new Set(views.map((view) => view.id)),
      openableMenuIds: new Set(store.pages.flatMap((page) => page.entries).map((entry) => entry.entryId)),
      menuAliases: store.menuAliases,
      stackDepth: store.navigationStack.length,
      // La fenêtre du menu fait toujours neuf colonnes : le moteur ouvre la session sur
      // `Viewport(width = 9, height = rows)`, quel que soit le type de conteneur.
      scrollViewports: scrollViewports(resolvedPool, mainLayoutId, views, viewId, {
        width: 9,
        height: Math.max(1, Math.floor(slotCount / 9)),
      }),
    })
    switch (effect.kind) {
      case 'setPage': store.setPoolPagePreview(effect.layoutId, effect.page); break
      case 'setScroll': store.setPoolScrollPreview(effect.layoutId, effect.x, effect.y); break
      case 'setView': store.setActiveView(effect.viewId); break
      case 'openMenu': store.pushNavigationMenu(effect.entryId); break
      case 'popMenu': store.popNavigationMenu(effect.depth); break
      case 'none': break
    }
    store.setNavigationNotice(notice)
  }

  return (
    <>
      {emptyViewFrames.map((frame) => {
        const box = slotSpanBox(meta, frame.x, frame.y, frame.width, frame.height)
        return (
          <div
            key={`empty:${frame.frameId}:${frame.viewId ?? ''}`}
            className={frame.filledByTemplate ? 'empty-view-frame pending' : 'empty-view-frame'}
            style={{ position: 'absolute', ...box }}
            title={
              frame.filledByTemplate
                ? `Cadre « ${frame.frameId} » : vide sur cet écran, rempli par « ${frame.filledByTemplate} » une fois un élément choisi.`
                : `Cadre « ${frame.frameId} » : la vue « ${frame.viewId ?? '—'} » ne lui associe aucun layout — il restera vide en jeu.`
            }
          />
        )
      })}
      {slots.map((slot) => (
        <div
          key={slot.key}
          className={[
            'pool-slot',
            slot.inherited ? 'inherited' : '',
            slot.ownerEntryId ? 'has-owner' : '',
            slot.conditional ? 'conditional' : '',
            slot.hiddenReason ? 'unmet' : '',
            overlapped.has(`${slot.x},${slot.y}`) ? 'overlapped' : '',
            slot.buttonType ? 'button-slot' : '',
            slot.itemEditorId && slot.itemEditorId === selectedPoolItemId ? 'selected' : '',
            slot.primary ? 'primary' : 'repeated',
            slot.glint ? 'glint' : '',
          ]
            .filter(Boolean)
            .join(' ')}
          style={{ position: 'absolute', left: slot.x, top: slot.y, width: 18, height: 18 }}
          title={overlapped.has(`${slot.x},${slot.y}`)
            ? `${slotTitle(slot)}\nRecouvrement : plusieurs slots occupent cette case ; le jeu n’en dessine qu’un.`
            : slotTitle(slot)}
          onClick={
            mode === 'nav'
              ? () => handleNavigate(slot)
              : slot.ownerEntryId
                ? () => openOwner(slot)
                : undefined
          }
          data-pool-item-id={slot.inherited ? undefined : slot.itemEditorId}
          data-pool-repeated={slot.primary ? undefined : 'true'}
          data-pool-layout-id={slot.layoutEditorId}
        >
          {/* Un item d'un autre plugin ne nomme pas toujours de matériau : sa clé de modèle suffit. */}
          {((slot.material && slot.material !== 'AIR') || slot.modelKey) && (
            <MaterialIcon material={slot.material ?? ''} modelKey={slot.modelKey} />
          )}
          {slot.overrideSrc && <img className="state-slot-asset" src={slot.overrideSrc} alt="" />}
          {slot.amount > 1 && <span className="pool-slot-amount">{slot.amount}</span>}
          {slot.buttonType && <span className="pool-slot-badge">⚡</span>}
          {slot.customModelData && (
            <span className="pool-slot-cmd" title={`Custom model data ${slot.customModelData} : appliqué en jeu, non résolu par l’aperçu`}>
              CMD
            </span>
          )}
        </div>
      ))}
    </>
  )
}

const EMPTY_POOL: PoolElement[] = []
const EMPTY_OVERRIDES: Record<string, LayerOverride> = {}
const EMPTY_OWNERS: Record<string, string> = {}
const EMPTY_LAYOUT_OVERRIDES: { visibleSlots?: number[]; hiddenSlots?: number[]; activePage?: number } = {}
const EMPTY_OVERLAPS: ReadonlySet<string> = new Set()


/**
 * Infobulle d'un slot : ce que le joueur lira, puis ce que l'auteur doit savoir.
 *
 * Le nom et le lore passent avant le matériau — c'est par eux qu'on reconnaît un bouton, et leur
 * absence de l'aperçu obligeait à ouvrir le panneau de chaque case pour savoir ce qu'elle était.
 */
function slotTitle(slot: RenderedSlot): string {
  const lines: string[] = []
  if (slot.displayName) lines.push(slot.displayName)
  lines.push(...slot.lore)
  const technique = slot.buttonType ? `Bouton : ${slot.buttonType}` : (slot.material ?? 'Slot')
  if (!slot.inherited) {
    lines.push(technique)
  } else if (slot.ownerEntryId) {
    lines.push(`${technique} — déclaré par « ${slot.ownerEntryId} »`)
    lines.push('Cliquer pour l’ouvrir à sa source et l’éditer.')
  } else {
    lines.push(`${technique} — hérité du template`)
  }
  if (slot.hiddenReason) lines.push(`Caché pour le joueur de test : ${slot.hiddenReason}`)
  return lines.join('\n')
}
