import { permissionIssue } from '../model/inputRules'
import { ui } from '../net/text'
import { useEditorStore } from '../state/editorStore'
import { FieldIssues } from './FieldIssues'

/**
 * Saisie de permission adossée à la liste servie par le serveur.
 *
 * Un plugin tiers peut déclarer une permission que le serveur ne connaît pas encore : la liste
 * guide sans enfermer — c'est l'exception assumée à « zéro saisie libre ».
 */
export function PermissionInput({ label, help, depth, value, onChange }: {
  label: string
  help?: string | null
  depth?: number
  value: string
  onChange: (value: string | undefined) => void
}) {
  const permissions = useEditorStore((state) => state.vocabulary?.permissions)
  const listId = `permissions-${label.replace(/\W+/g, '-')}`

  return (
    <label className="prop-field" style={depth ? { marginLeft: depth * 8 } : undefined}>
      <span className="prop-label">{label}</span>
      <input
        list={listId}
        value={value}
        placeholder={ui('aucune permission requise', 'no permission required')}
        onChange={(event) => onChange(event.target.value || undefined)}
      />
      <datalist id={listId}>
        {(permissions ?? []).map((permission) => <option key={permission} value={permission} />)}
      </datalist>
      <FieldIssues issues={[permissionIssue(value)]} />
      {help && <small>{help}</small>}
    </label>
  )
}
