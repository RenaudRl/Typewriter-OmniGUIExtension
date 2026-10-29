import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, describe, expect, it } from 'vitest'
import { LEGACY_PROFILE, setProfile } from '../net/health'
import { MaterialIcon } from './MaterialIcon'

afterEach(() => setProfile(LEGACY_PROFILE))

const render = () => renderToStaticMarkup(createElement(MaterialIcon, { material: 'stone_bricks' }))

describe('MaterialIcon requests', () => {
  it('asks for /materials/<id>.png on the inherited profile', () => {
    expect(render()).toContain('./materials/stone_bricks.png')
  })

  it('asks for it on the public profile when icons.typewriter is listed', () => {
    setProfile({ kind: 'public', capabilities: new Set(['icons.typewriter']) })
    expect(render()).toContain('./materials/stone_bricks.png')
  })

  it('shows the colored badge, with no image request, on the public profile without icons.typewriter', () => {
    setProfile({ kind: 'public', capabilities: new Set(['auth.session']) })
    const html = render()
    expect(html).not.toContain('<img')
    expect(html).toContain('slot-material')
    expect(html).toContain('>sb<')
  })
})
