/**
 * `/gui-config.js` is served at run time by the inherited editor's Ktor, never bundled, and not served at all by the
 * public host (404, which the browser logs as a MIME error). It is therefore added to the page only once the profile
 * is known to be the inherited one. A missing script is harmless: `runtimeConfig()` falls back to `{}`.
 */
export const CONFIG_SCRIPT_PATH = '/gui-config.js'

export function loadConfigScript(doc: Pick<Document, 'createElement' | 'head'>): Promise<void> {
  return new Promise((resolve) => {
    const script = doc.createElement('script')
    script.src = CONFIG_SCRIPT_PATH
    script.onload = () => resolve()
    script.onerror = () => resolve()
    doc.head.appendChild(script)
  })
}
