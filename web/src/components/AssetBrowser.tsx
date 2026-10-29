import { useMemo, useState } from 'react'
import { assetPreviewUrl } from '../assets/assetRegistry'
import { groupAssets } from '../assets/assetGrouping'
import { uploadFailure, uploadTooLarge } from '../assets/uploadFailure'
import { wsClient } from '../net/wsClient'
import { AssetImage } from '../render/AssetImage'
import { useEditorStore } from '../state/editorStore'

/**
 * Bottom asset browser (glyphs from all resource pack providers).
 *
 * - Real-time search
 * - Drag an asset onto the canvas → creates an image layer at the drop point
 * - Click an asset → selects it as the tilemap paint brush
 * - Drop a PNG file here → uploads it as a custom asset (studio d'assets)
 */

export function AssetBrowser() {
  const assets = useEditorStore((s) => s.assets)
  const brushAssetId = useEditorStore((s) => s.brushAssetId)
  const setBrush = useEditorStore((s) => s.setBrush)
  const loadAssets = useEditorStore((s) => s.loadAssets)
  const [query, setQuery] = useState('')
  const [collapsed, setCollapsed] = useState(false)
  const [uploading, setUploading] = useState(false)
  const [uploadError, setUploadError] = useState<string | null>(null)

  const uploadFiles = async (files: FileList | File[]) => {
    const pngs = Array.from(files).filter((file) => file.type === 'image/png')
    if (pngs.length === 0) {
      setUploadError('Seuls les PNG sont acceptés.')
      return
    }
    setUploading(true)
    setUploadError(null)
    try {
      const refused: string[] = []
      for (const file of pngs) {
        const tooLarge = uploadTooLarge(file)
        if (tooLarge) {
          refused.push(tooLarge)
          continue
        }
        const dataBase64 = await readAsBase64(file)
        const result = await wsClient.request('uploadAsset', {
          name: file.name.replace(/\.png$/i, ''),
          dataBase64,
        })
        const failure = uploadFailure(result, file.name)
        if (failure) refused.push(failure)
      }
      await loadAssets()
      if (refused.length > 0) setUploadError(refused.join(' '))
    } catch (error) {
      setUploadError(error instanceof Error ? error.message : String(error))
    } finally {
      setUploading(false)
    }
  }

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    if (!q) return assets.assets
    return assets.assets.filter(
      (asset) => asset.name.toLowerCase().includes(q) || asset.id.toLowerCase().includes(q),
    )
  }, [assets.assets, query])

  const groups = useMemo(() => groupAssets(filtered), [filtered])

  return (
    <div
      className={`asset-browser ${collapsed ? 'collapsed' : ''}`}
      onDragOver={(e) => {
        if (Array.from(e.dataTransfer.types).includes('Files')) e.preventDefault()
      }}
      onDrop={(e) => {
        if (e.dataTransfer.files.length > 0) {
          e.preventDefault()
          void uploadFiles(e.dataTransfer.files)
        }
      }}
    >
      <div className="asset-browser-header">
        <button className="icon-button" onClick={() => setCollapsed(!collapsed)}>
          {collapsed ? '▲' : '▼'}
        </button>
        <h2>Assets ({assets.assets.length})</h2>
        <input
          className="asset-search"
          placeholder="Rechercher un asset…"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
        <label className="upload-button" title="Importer un PNG (ou glisser-déposer ici)">
          {uploading ? '…' : '⬆ Importer'}
          <input
            type="file"
            accept="image/png"
            multiple
            style={{ display: 'none' }}
            onChange={(e) => {
              if (e.target.files && e.target.files.length > 0) void uploadFiles(e.target.files)
              e.target.value = ''
            }}
          />
        </label>
        {uploadError && <span className="upload-error">⚠ {uploadError}</span>}
        {brushAssetId && (
          <span className="brush-indicator">
            Pinceau : <code>{brushAssetId}</code>
            <button className="tree-action" onClick={() => setBrush(null)} title="Désactiver le pinceau">
              ✕
            </button>
          </span>
        )}
      </div>

      {!collapsed && (
        <div className="asset-groups">
          {filtered.length === 0 && (
            <p className="panel-info">
              {assets.assets.length === 0
                ? 'Aucun asset chargé — vérifiez les providers de resource pack côté serveur.'
                : 'Aucun résultat.'}
            </p>
          )}
          {groups.map((group) => (
            <section className="asset-group" key={group.label}>
              <h3 className="asset-group-title">
                {group.label}
                <span className="asset-group-count">{group.assets.length}</span>
              </h3>
              <div className="asset-grid">
                {group.assets.map((asset) => (
                  <div
                    key={asset.id}
                    className={`asset-tile ${brushAssetId === asset.id ? 'brush-active' : ''}`}
                    title={`${asset.name}\n${asset.id}\nGlisser sur le canvas, ou cliquer pour peindre les tilemaps`}
                    draggable
                    onDragStart={(e) => {
                      e.dataTransfer.setData('application/x-gui-asset', asset.id)
                      e.dataTransfer.effectAllowed = 'copy'
                    }}
                    onClick={() => setBrush(brushAssetId === asset.id ? null : asset.id)}
                  >
                    <AssetImage src={assetPreviewUrl(asset)} assetId={asset.id} alt={asset.name} loading="lazy" draggable={false} />
                    <span className="asset-name">{asset.name}</span>
                  </div>
                ))}
              </div>
            </section>
          ))}
        </div>
      )}
    </div>
  )
}

/** Reads a File as a base64 string (without the data: URL prefix). */
function readAsBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => {
      const result = reader.result
      if (typeof result !== 'string') {
        reject(new Error('Lecture du fichier échouée'))
        return
      }
      const comma = result.indexOf(',')
      resolve(comma >= 0 ? result.slice(comma + 1) : result)
    }
    reader.onerror = () => reject(reader.error ?? new Error('Lecture du fichier échouée'))
    reader.readAsDataURL(file)
  })
}
