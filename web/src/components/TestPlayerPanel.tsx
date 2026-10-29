import { useEffect, useMemo, useState } from 'react'
import { evaluateActiveState } from '../model/states'
import { wsClient } from '../net/wsClient'
import { useActiveDoc, useEditorStore } from '../state/editorStore'

/**
 * Test-player panel (navigation mode): set facts and permissions, and the
 * canvas previews the matching menu state live. Front-side evaluation only —
 * mirrors the state conditions, no server round-trip. Full button-type
 * resolution simulation runs against a live server (see plan chantier F).
 */
export function TestPlayerPanel() {
  const doc = useActiveDoc()
  const testFacts = useEditorStore((s) => s.testFacts)
  const testPermissions = useEditorStore((s) => s.testPermissions)
  const setTestFact = useEditorStore((s) => s.setTestFact)
  const toggleTestPermission = useEditorStore((s) => s.toggleTestPermission)
  const [onlinePlayers, setOnlinePlayers] = useState<OnlinePlayer[]>([])
  const [selectedPlayerId, setSelectedPlayerId] = useState('')
  const [onlinePlayersLoading, setOnlinePlayersLoading] = useState(false)
  const [inGameBusy, setInGameBusy] = useState(false)
  const [inGameMessage, setInGameMessage] = useState<string | null>(null)

  const [newFactKey, setNewFactKey] = useState('')
  const [newPermission, setNewPermission] = useState('')

  const activeStateId = useMemo(() => {
    if (!doc) return null
    return evaluateActiveState(doc.states, { facts: testFacts, permissions: testPermissions })
  }, [doc, testFacts, testPermissions])

  const activeStateName = activeStateId ? (doc?.states[activeStateId]?.name ?? activeStateId) : null

  const refreshOnlinePlayers = () => {
    setOnlinePlayersLoading(true)
    void wsClient.request('fetchOnlinePlayers').then((raw) => {
      const response = asOnlinePlayersResponse(raw)
      if (!response.success) throw new Error(response.message ?? 'Impossible de lire les joueurs connectés')
      setOnlinePlayers(response.players)
      setSelectedPlayerId((current) => response.players.some((player) => player.uuid === current)
        ? current
        : response.players[0]?.uuid ?? '')
      setInGameMessage(null)
    }).catch((error) => {
      setInGameMessage(error instanceof Error ? error.message : String(error))
    }).finally(() => setOnlinePlayersLoading(false))
  }

  useEffect(() => {
    refreshOnlinePlayers()
  }, [doc?.entryId])

  const openInGame = () => {
    if (!doc || !selectedPlayerId) return
    setInGameBusy(true)
    void wsClient.request('testMenuInGame', { entryId: doc.entryId, playerId: selectedPlayerId })
      .then((raw) => {
        const response = raw as { success?: unknown; message?: unknown }
        if (response.success !== true) throw new Error(typeof response.message === 'string' ? response.message : 'Ouverture en jeu refusée')
        setInGameMessage(typeof response.message === 'string' ? response.message : 'Menu ouvert sur le joueur réel')
      })
      .catch((error) => setInGameMessage(error instanceof Error ? error.message : String(error)))
      .finally(() => setInGameBusy(false))
  }

  if (!doc) return null

  return (
    <div className="test-player-panel">
      <div className="section-title">Joueur de test</div>

      <div className="test-state-badge">
        État actif : <strong>{activeStateName ?? '(base — aucun état)'}</strong>
      </div>

      <div className="section-title">Tester en jeu</div>
      <p className="panel-info">
        Ouvre l’entrée publiée sur un joueur connecté. Les resolvers Typewriter et le vrai rendu
        serveur sont alors utilisés ; SoulFire peut piloter ce joueur ensuite.
      </p>
      <div className="test-add-row">
        <select
          value={selectedPlayerId}
          onChange={(event) => setSelectedPlayerId(event.target.value)}
          disabled={onlinePlayersLoading || onlinePlayers.length === 0}
        >
          {onlinePlayers.length === 0 && <option value="">Aucun joueur connecté</option>}
          {onlinePlayers.map((player) => <option key={player.uuid} value={player.uuid}>{player.name}</option>)}
        </select>
        <button className="icon-button" onClick={refreshOnlinePlayers} disabled={onlinePlayersLoading} title="Actualiser les joueurs">
          ↻
        </button>
      </div>
      <button className="save-button" onClick={openInGame} disabled={inGameBusy || !selectedPlayerId}>
        {inGameBusy ? 'Ouverture…' : 'Ouvrir sur le joueur'}
      </button>
      {inGameMessage && <p className="panel-info">{inGameMessage}</p>}

      <div className="section-title">Facts</div>
      {Object.entries(testFacts).map(([key, value]) => (
        <div key={key} className="test-fact-row">
          <span title={key}>{key}</span>
          <input
            type="number"
            value={value}
            onChange={(e) => {
              const parsed = Number(e.target.value)
              if (!Number.isNaN(parsed)) setTestFact(key, parsed)
            }}
          />
          <button className="icon-button danger small" onClick={() => setTestFact(key, null)}>
            ✕
          </button>
        </div>
      ))}
      <div className="test-add-row">
        <input
          type="text"
          placeholder="clé de fact"
          value={newFactKey}
          onChange={(e) => setNewFactKey(e.target.value)}
        />
        <button
          className="icon-button"
          disabled={!newFactKey.trim()}
          onClick={() => {
            setTestFact(newFactKey.trim(), 0)
            setNewFactKey('')
          }}
        >
          +
        </button>
      </div>

      <div className="section-title">Permissions</div>
      {testPermissions.map((permission) => (
        <div key={permission} className="test-fact-row">
          <span title={permission}>{permission}</span>
          <button className="icon-button danger small" onClick={() => toggleTestPermission(permission)}>
            ✕
          </button>
        </div>
      ))}
      <div className="test-add-row">
        <input
          type="text"
          placeholder="permission"
          value={newPermission}
          onChange={(e) => setNewPermission(e.target.value)}
        />
        <button
          className="icon-button"
          disabled={!newPermission.trim()}
          onClick={() => {
            toggleTestPermission(newPermission.trim())
            setNewPermission('')
          }}
        >
          +
        </button>
      </div>
    </div>
  )
}

interface OnlinePlayer {
  uuid: string
  name: string
}

function asOnlinePlayersResponse(raw: unknown): { success: boolean; players: OnlinePlayer[]; message?: string } {
  if (typeof raw !== 'object' || raw === null) return { success: false, players: [], message: 'Réponse serveur invalide' }
  const value = raw as { success?: unknown; players?: unknown; message?: unknown }
  const players = Array.isArray(value.players)
    ? value.players.flatMap((player) => {
      if (typeof player !== 'object' || player === null) return []
      const candidate = player as { uuid?: unknown; name?: unknown }
      return typeof candidate.uuid === 'string' && typeof candidate.name === 'string'
        ? [{ uuid: candidate.uuid, name: candidate.name }]
        : []
    })
    : []
  return {
    success: value.success === true,
    players,
    message: typeof value.message === 'string' ? value.message : undefined,
  }
}
