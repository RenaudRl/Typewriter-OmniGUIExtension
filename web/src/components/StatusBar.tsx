import { useState } from 'react'
import { useEditorStore } from '../state/editorStore'
import { isPublicProfile, usesSessionAuth } from '../net/health'
import { ClientJarPanel } from './ClientJarPanel'
import { OWNER_OFFLINE_TEXT, ui } from '../net/text'
import { wsClient } from '../net/wsClient'

function statusLabel(connection: string): { label: string; className: string } {
  switch (connection) {
    case 'connected':
      return { label: ui('Connecté', 'Connected'), className: 'status-ok' }
    case 'connecting':
      return { label: ui('Connexion…', 'Connecting…'), className: 'status-pending' }
    case 'unauthorized':
      return usesSessionAuth()
        ? { label: 'Signed out', className: 'status-error' }
        : { label: 'Token invalide', className: 'status-error' }
    default:
      // After a publish the public host restarts its editor: that gap is expected, not a failure.
      if (wsClient.ownerOffline) return { label: OWNER_OFFLINE_TEXT, className: 'status-pending' }
      return wsClient.reloading
        ? { label: 'Reloading the editor…', className: 'status-pending' }
        : { label: ui('Déconnecté', 'Disconnected'), className: 'status-error' }
  }
}

export function StatusBar() {
  const connection = useEditorStore((s) => s.connection)
  const resourcePackStatus = useEditorStore((s) => s.resourcePackStatus)
  const navigationNotice = useEditorStore((s) => s.navigationNotice)
  const [clientJarOpen, setClientJarOpen] = useState(false)
  const status = statusLabel(connection)

  const handleTokenPrompt = () => {
    const token = window.prompt('Token d’accès à l’éditeur (editor.auth-token) :')
    if (token !== null) {
      wsClient.setToken(token.trim())
      wsClient.connect()
    }
  }

  const handleSignOut = () => {
    const unsaved = Object.values(useEditorStore.getState().docs).some((doc) => doc.dirty)
    if (unsaved && !window.confirm('Unsaved changes will be lost. Sign out anyway?')) return
    void useEditorStore.getState().signOut()
  }

  return (
    <div className="status-bar">
      <span className={`status-dot ${status.className}`} />
      <span>{status.label}</span>
      {connection === 'unauthorized' && !usesSessionAuth() && (
        <button className="link-button" onClick={handleTokenPrompt}>
          Saisir le token
        </button>
      )}
      {usesSessionAuth() && connection === 'connected' && (
        <button className="link-button" onClick={handleSignOut}>
          Sign out
        </button>
      )}
      {isPublicProfile() && (
        <button className="link-button" onClick={() => setClientJarOpen(true)}>
          Minecraft textures
        </button>
      )}
      {clientJarOpen && <ClientJarPanel onClose={() => setClientJarOpen(false)} />}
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
