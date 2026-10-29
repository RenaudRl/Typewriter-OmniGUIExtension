const MAX_SLUG_LENGTH = 40
const SUFFIX_LENGTH = 6
const FALLBACK_SLUG = 'menu'

/** A short lowercase hex string; `random` is injectable so tests are deterministic. */
function randomSuffix(random: () => number): string {
  let suffix = ''
  while (suffix.length < SUFFIX_LENGTH) suffix += Math.floor(random() * 16).toString(16)
  return suffix
}

/** The name as `[a-z0-9_]`: accents folded, every other run of characters one underscore, no edge underscore. */
export function slugOf(name: string): string {
  return name
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+/, '')
    .slice(0, MAX_SLUG_LENGTH)
    .replace(/_+$/, '')
}

/**
 * Id of a new menu for the public host: `^[a-z0-9_]+$`, unique among [taken] (every entry of every page). The slug
 * of the name keeps ids readable in the Typewriter staging; the short suffix keeps two menus of one name apart.
 */
export function newMenuId(name: string, taken: ReadonlySet<string>, random: () => number = Math.random): string {
  const slug = slugOf(name) || FALLBACK_SLUG
  for (;;) {
    const id = `${slug}_${randomSuffix(random)}`
    if (!taken.has(id)) return id
  }
}
