import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { CanvasCrashFallback, CanvasErrorBoundary } from './CanvasErrorBoundary'

describe('CanvasErrorBoundary', () => {
  it('goes to its failed state when a child throws', () => {
    expect(CanvasErrorBoundary.getDerivedStateFromError()).toEqual({ failed: true })
  })

  it('renders its children while nothing has failed', () => {
    expect(renderToStaticMarkup(<CanvasErrorBoundary><p>canvas</p></CanvasErrorBoundary>)).toBe('<p>canvas</p>')
  })

  it('offers to forget the client jar once the canvas has crashed', () => {
    const html = renderToStaticMarkup(<CanvasCrashFallback onForget={() => {}} />)
    expect(html).toContain('role="alert"')
    expect(html).toMatch(/<button[^>]*>(Oublier le jar client|Forget the client jar)<\/button>/)
  })
})
