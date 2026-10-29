import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, describe, expect, it } from 'vitest'
import { setClientJar } from '../clientjar/clientAssets'
import { pngHeader } from '../clientjar/syntheticZip'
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

describe('MaterialIcon with an imported client jar', () => {
  const jar = (...names: string[]) =>
    setClientJar({ version: '9.9.9-test', assets: new Map(names.map((name) => [`assets/minecraft/textures/item/${name}.png`, pngHeader(16, 16)])) })
  const renderOf = (material: string) => renderToStaticMarkup(createElement(MaterialIcon, { material }))

  afterEach(() => setClientJar(null))

  it('paints the jar icon of a flat item when the server serves no icons', () => {
    setProfile({ kind: 'public', capabilities: new Set(['auth.session']) })
    jar('apple')

    const html = renderOf('APPLE')

    expect(html).toMatch(/<img[^>]+src="blob:/)
    expect(html).not.toContain('./materials/')
  })

  it('keeps the badge for a block the jar has no item texture for', () => {
    setProfile({ kind: 'public', capabilities: new Set(['auth.session']) })
    jar('apple')

    expect(renderOf('stone_bricks')).toContain('slot-material')
  })

  it('prefers the server icons when icons.typewriter is listed', () => {
    setProfile({ kind: 'public', capabilities: new Set(['icons.typewriter']) })
    jar('apple')

    expect(renderOf('apple')).toContain('./materials/apple.png')
  })
})
