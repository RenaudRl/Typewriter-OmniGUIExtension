import { describe, expect, it } from 'vitest'
import { menuLabel } from './menuLabel'

describe('menuLabel', () => {
  it('garde le nom déclaré et met l identifiant en second', () => {
    expect(menuLabel({ entryId: 'menu_shell', name: 'Menu', type: 'open_gui' })).toEqual({
      title: 'Menu',
      identifier: 'menu_shell',
    })
  })

  it('bascule sur l identifiant quand le serveur renvoie le type faute de nom', () => {
    expect(menuLabel({ entryId: 'profile_create_chooser', name: 'open_gui', type: 'open_gui' })).toEqual({
      title: 'profile_create_chooser',
      identifier: null,
    })
  })

  it('bascule sur l identifiant quand le nom est vide ou blanc', () => {
    expect(menuLabel({ entryId: 'social_main_menu', name: '   ', type: 'open_gui' }).title)
      .toBe('social_main_menu')
  })

  it('distingue deux menus sans nom du même type', () => {
    const a = menuLabel({ entryId: 'profile_create_chooser', name: 'open_gui', type: 'open_gui' })
    const b = menuLabel({ entryId: 'social_main_menu', name: 'open_gui', type: 'open_gui' })
    expect(a.title).not.toBe(b.title)
  })
})
