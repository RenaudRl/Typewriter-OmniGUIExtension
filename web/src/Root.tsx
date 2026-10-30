import { useEffect, useState, useSyncExternalStore } from 'react'
import App from './App'
import { LoginScreen } from './components/LoginScreen'
import { browserClientAssetStore } from './clientjar/clientAssetStore'
import { restoreClientJar } from './clientjar/importClientJar'
import { loadConfigScript } from './net/configScript'
import { openLinkFromHash, resolveEntry, type Entry, type SignInNotice } from './net/entryGate'
import { getProfile, onProfileChange, usesSessionAuth } from './net/health'
import { wsClient } from './net/wsClient'
import { initMcFont } from './render/mcfont'
import { useEditorStore } from './state/editorStore'

let entryOnce: Promise<Entry> | null = null

/** Once per page load: the link code is consumed by the first call, a remount (StrictMode) must not ask again. */
function firstEntry(): Promise<Entry> {
  entryOnce ??= resolveEntry({
    win: window,
    fetchImpl: fetch.bind(globalThis),
    loadRuntimeConfig: () => loadConfigScript(document),
  })
  return entryOnce
}

/**
 * What the page shows before and around the editor: nothing while the server is being asked which profile it is, the
 * sign-in screen when a public server has no session for this browser, then the editor. The editor stays mounted
 * when a session ends (1008 or a 401): the sign-in screen covers it, and reconnecting brings it back as it was.
 */
export default function Root() {
  const [entry, setEntry] = useState<Entry | null>(null)
  const connection = useEditorStore((s) => s.connection)
  const profile = useSyncExternalStore(onProfileChange, getProfile)
  // Why a link opened in this already open page was refused; shown by the sign-in screen.
  const [linkNotice, setLinkNotice] = useState<SignInNotice | null>(null)

  useEffect(() => {
    let cancelled = false
    void firstEntry().then((resolved) => {
      if (!cancelled) setEntry(resolved)
    })
    return () => {
      cancelled = true
    }
  }, [])

  // A new `/#code=...` link opened in this tab only changes the fragment: no reload, so it is taken here.
  useEffect(() => {
    const onHashChange = () => {
      void openLinkFromHash({ win: window, fetchImpl: fetch.bind(globalThis) }).then((outcome) => {
        if (!outcome) return
        if (outcome.ok) {
          setLinkNotice(null)
          setEntry({ phase: 'ready' })
          wsClient.connect()
        } else if (useEditorStore.getState().connection !== 'connected') {
          // A used link must not cover an editor whose session is alive.
          setLinkNotice(outcome.reason)
        }
      })
    }
    window.addEventListener('hashchange', onHashChange)
    return () => window.removeEventListener('hashchange', onHashChange)
  }, [])

  useEffect(() => {
    // Only the inherited editor ships a TTF; before the entry resolves the profile is not known yet.
    if (entry && profile.kind === 'legacy') initMcFont()
  }, [entry, profile])

  useEffect(() => {
    if (profile.kind !== 'public') return
    document.title = 'OmniGUI Editor'
    document.documentElement.lang = 'en'
    void restoreClientJar(browserClientAssetStore)
  }, [profile])

  if (!entry) return null
  if (entry.phase === 'login') {
    const loginNotice = linkNotice ?? entry.notice
    return <LoginScreen key={loginNotice} notice={loginNotice} onSignedIn={() => setEntry({ phase: 'ready' })} />
  }
  // After a publish started from this page the host restarts and forgets every session: say so, rather than a bare form.
  // A session closed by the server (another tab signed out) is said too, not left to a bare form.
  const notice = wsClient.restartedAfterPublish ? 'restarted' : wsClient.sessionClosed ? 'closed' : linkNotice
  return (
    <>
      <App />
      {usesSessionAuth() && connection === 'unauthorized' && (
        <LoginScreen key={notice} notice={notice} onSignedIn={() => wsClient.connect()} />
      )}
    </>
  )
}
