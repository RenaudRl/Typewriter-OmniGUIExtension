import { useState, type ReactNode } from 'react'

/**
 * Groupe repliable d'un champ composé (objet, liste, table).
 *
 * Le retrait vient du filet et du padding de `.schema-*` : chaque niveau s'imbrique dans le
 * précédent, il ne faut donc rien ajouter par profondeur. L'état replié est local à l'affichage ;
 * les valeurs restent dans l'entrée, un groupe fermé n'en perd aucune.
 */
export function SchemaGroup({ kind, label, className = '', children }: {
  kind: 'object' | 'list'
  label: string
  className?: string
  children: ReactNode
}) {
  const [open, setOpen] = useState(true)
  return (
    <fieldset className={`schema-${kind} ${className}${open ? '' : ' collapsed'}`.trim()}>
      <legend>
        <button type="button" className="schema-toggle" aria-expanded={open} onClick={() => setOpen(!open)}>
          <span className="schema-chevron" aria-hidden="true">{open ? '▾' : '▸'}</span>
          {label}
        </button>
      </legend>
      {open && children}
    </fieldset>
  )
}