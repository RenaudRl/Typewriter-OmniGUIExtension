import { useRef, useState } from 'react'
import { useClientJar } from '../clientjar/clientAssets'
import { browserClientAssetStore } from '../clientjar/clientAssetStore'
import { ClientJarError } from '../clientjar/clientJarError'
import { forgetClientJar, importClientJar } from '../clientjar/importClientJar'

/**
 * Imports the user's own Minecraft client jar so the preview can paint vanilla containers and icons. The jar is
 * read in this browser and kept in its IndexedDB; it is never sent to the server.
 */
export function ClientJarPanel({ onClose }: { onClose: () => void }) {
  const clientJar = useClientJar()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const fileInput = useRef<HTMLInputElement>(null)

  const run = async (action: () => Promise<unknown>) => {
    setBusy(true)
    setError(null)
    try {
      await action()
    } catch (failure) {
      setError(failure instanceof ClientJarError ? failure.message : 'The import failed.')
    } finally {
      setBusy(false)
    }
  }

  const handleFile = (file: File | undefined) => {
    if (file) void run(() => importClientJar(file, { store: browserClientAssetStore }))
    if (fileInput.current) fileInput.current.value = ''
  }

  return (
    <div className="dialog-backdrop" role="presentation">
      <div className="dialog dialog-small" role="dialog" aria-modal="true" aria-labelledby="client-jar-title">
        <div className="dialog-header">
          <h2 id="client-jar-title">Minecraft textures</h2>
          <button className="icon-button" onClick={onClose} aria-label="Close">
            ✕
          </button>
        </div>
        <p className="panel-info">
          Pick your own Minecraft client jar to preview vanilla containers and item icons. The file is read in this
          browser and stays here: nothing is uploaded.
        </p>
        <p>{clientJar ? <>Imported: Minecraft <strong>{clientJar.version}</strong></> : 'No client jar imported.'}</p>
        {error && <div className="save-error">⚠ {error}</div>}
        <input
          ref={fileInput}
          type="file"
          accept=".jar,.zip"
          hidden
          onChange={(event) => handleFile(event.target.files?.[0])}
        />
        <div className="dialog-actions">
          <button className="publish-button" disabled={busy || !clientJar} onClick={() => void run(() => forgetClientJar(browserClientAssetStore))}>
            Forget
          </button>
          <button className="save-button" disabled={busy} onClick={() => fileInput.current?.click()}>
            {busy ? 'Importing…' : clientJar ? 'Import another jar…' : 'Import client jar…'}
          </button>
        </div>
      </div>
    </div>
  )
}
