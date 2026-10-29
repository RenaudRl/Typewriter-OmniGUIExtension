import { useEditorStore } from '../state/editorStore'

/**
 * States whether the open menu still holds unsaved edits.
 *
 * There is no save button: Ctrl+S saves on demand and publishing saves first, so the only thing
 * missing was the answer to "is what I see already stored?".
 */
export function SaveStatus({ dirty }: { dirty: boolean }) {
  const saving = useEditorStore((s) => s.saving)

  if (saving) return <span className="save-status save-status-busy">Enregistrement…</span>
  if (dirty) {
    return (
      <span className="save-status save-status-dirty" title="Ctrl+S pour enregistrer maintenant">
        Non enregistré
      </span>
    )
  }
  return <span className="save-status save-status-clean">Enregistré</span>
}
