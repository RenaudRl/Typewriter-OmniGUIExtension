import { Component, type ReactNode } from 'react'
import { setClientJar } from '../clientjar/clientAssets'
import { browserClientAssetStore } from '../clientjar/clientAssetStore'
import { forgetClientJar } from '../clientjar/importClientJar'
import { ui } from '../net/text'

/** What replaces the canvas once it has crashed: the imported jar is the usual suspect, so it can be forgotten from here. */
export function CanvasCrashFallback({ onForget }: { onForget: () => void }) {
  return (
    <div className="save-error" role="alert">
      <p>{ui('⚠ L’aperçu a planté.', '⚠ The preview crashed.')}</p>
      <p>
        {ui(
          'Le jar client importé en est peut-être la cause : l’oublier le retire de ce navigateur.',
          'The imported client jar may be the cause: forgetting it removes it from this browser.',
        )}
      </p>
      <button className="publish-button" onClick={onForget}>
        {ui('Oublier le jar client', 'Forget the client jar')}
      </button>
    </div>
  )
}

/**
 * Keeps a crash of the canvas from unmounting the whole editor. `restoreClientJar` puts the stored jar back on every
 * visit, so a jar that crashes the canvas would otherwise crash every visit with no way to reach its "Forget" button.
 */
export class CanvasErrorBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
  state = { failed: false }

  static getDerivedStateFromError(): { failed: boolean } {
    return { failed: true }
  }

  componentDidCatch(error: unknown): void {
    console.error('The canvas crashed', error)
  }

  private readonly forget = () => {
    // If the browser refuses to clear the record, the jar is still dropped for this page.
    void forgetClientJar(browserClientAssetStore)
      .catch(() => setClientJar(null))
      .finally(() => this.setState({ failed: false }))
  }

  render(): ReactNode {
    return this.state.failed ? <CanvasCrashFallback onForget={this.forget} /> : this.props.children
  }
}
