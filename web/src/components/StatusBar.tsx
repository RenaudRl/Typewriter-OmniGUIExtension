import { useEditorStore } from '../state/editorStore'
import { wsClient } from '../net/wsClient'

const STATUS_LABELS: Record<string, { label: string; className: string }> = {
  connected: { label: 'Connecté', className: 'status-ok' },
  connecting: { label: 'Connexion…', className: 'status-pending' },
  disconnected: { label: 'Déconnecté', className: 'status-error' },
  unauthorized: { label: 'Token invalide', className: 'status-error' },
}

export function StatusBar() {
  const connection = useEditorStore((s) => s.connection)
  const resourcePackStatus = useEditorStore((s) => s.resourcePackStatus)
  const navigationNotice = useEditorStore((s) => s.navigationNotice)
  const status = STATUS_LABELS[connection] ?? STATUS_LABELS.disconnected

  const handleTokenPrompt = () => {
    const token = window.prompt('Token d’accès à l’éditeur (editor.auth-token) :')
    if (token !== null) {
      wsClient.setToken(token.trim())
      wsClient.connect()
    }
  }

  return (
    <div className="status-bar">
      <span className={`status-dot ${status.className}`} />
      <span>{status.label}</span>
      {connection === 'unauthorized' && (
        <button className="link-button" onClick={handleTokenPrompt}>
          Saisir le token
        </button>
      )}
      {resourcePackStatus && (
        <span
          className={resourcePackStatus.status === 'SUCCESSFULLY_LOADED' ? 'status-ok' : 'status-pending'}
          title={`Resource pack · ${resourcePackStatus.player}`}
        >
          Pack: {resourcePackStatus.status.toLowerCase().replaceAll('_', ' ')}
        </span>
      )}
      {navigationNotice && (
        <span className="status-nav-notice" title={navigationNotice}>
          {navigationNotice}
        </span>
      )}
    </div>
  )
}
