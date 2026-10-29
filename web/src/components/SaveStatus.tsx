import { useEditorStore } from '../state/editorStore'
import { ui } from '../net/text'

/**
 * States whether the open menu still holds unsaved edits.
 *
 * There is no save button: Ctrl+S saves on demand and publishing saves first, so the only thing
 * missing was the answer to "is what I see already stored?".
 */
export function SaveStatus({ dirty }: { dirty: boolean }) {
  const saving = useEditorStore((s) => s.saving)

  if (saving) return <span className="save-status save-status-busy">{ui('Enregistrement…', 'Saving…')}</span>
  if (dirty) {
    return (
      <span className="save-status save-status-dirty" title={ui('Ctrl+S pour enregistrer maintenant', 'Ctrl+S saves now')}>
        {ui('Non enregistré', 'Unsaved')}
      </span>
    )
  }
  return <span className="save-status save-status-clean">{ui('Enregistré', 'Saved')}</span>
}
