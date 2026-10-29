/**
 * Ce qu'une saisie casserait en jeu, affiché sous le champ pendant la frappe. Les entrées nulles
 * sont ignorées, pour qu'un appelant puisse passer directement `[permissionIssue(valeur)]`.
 */
export function FieldIssues({ issues }: { issues: readonly (string | null | undefined)[] }) {
  const shown = issues.filter((issue): issue is string => Boolean(issue))
  if (shown.length === 0) return null
  return (
    <>
      {shown.map((issue) => (
        <small key={issue} className="field-error" role="alert">
          {issue}
        </small>
      ))}
    </>
  )
}
