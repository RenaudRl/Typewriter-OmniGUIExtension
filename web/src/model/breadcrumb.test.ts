import { describe, expect, test } from 'vitest'

import {
  DEFAULT_BREADCRUMB_SEPARATOR,
  readBreadcrumbSeparator,
  resolveTitleTokens,
  viewAncestry,
  viewOwnsTitle,
  viewTitle,
} from './breadcrumb'
import type { MenuView } from './menuViews'

function view(id: string, name: string, parentId: string | null, title: string | null = null): MenuView {
  return { id, name, parentId, title, frames: {}, template: false }
}

const views = [
  view('menu_root', 'Menu', null),
  view('competences', 'Progression et Competences', 'menu_root'),
  view('competences_global', "Vue d'ensemble", 'competences'),
]

describe('viewAncestry', () => {
  test('remonte de la vue active jusqu a la racine, racine en premier', () => {
    expect(viewAncestry('competences_global', views).map((v) => v.id)).toEqual([
      'menu_root',
      'competences',
      'competences_global',
    ])
  })

  test('rend une chaine vide sans vue active', () => {
    expect(viewAncestry(null, views)).toEqual([])
  })

  test('arrete un parentId cyclique au lieu de boucler', () => {
    const cyclic = [view('a', 'A', 'b'), view('b', 'B', 'a')]
    expect(viewAncestry('a', cyclic).map((v) => v.id)).toEqual(['b', 'a'])
  })
})

describe('resolveTitleTokens', () => {
  test('remplace breadcrumb par la chaine jointe au separateur', () => {
    const resolved = resolveTitleTokens('<#FFFFFF>{breadcrumb}', {
      activeViewId: 'competences_global',
      views,
      separator: ' > ',
    })
    expect(resolved).toBe("<#FFFFFF>Menu > Progression et Competences > Vue d'ensemble")
  })

  test('remplace view par le libelle de la vue active et root par celui de la racine', () => {
    const context = { activeViewId: 'competences_global', views, separator: ' > ' }
    expect(resolveTitleTokens('{root} / {view}', context)).toBe("Menu / Vue d'ensemble")
  })

  test('rend un jeton vide plutot que le litteral quand aucune vue n est active', () => {
    expect(resolveTitleTokens('<#FFFFFF>{breadcrumb}', { activeViewId: null, views })).toBe('<#FFFFFF>')
  })

  test('laisse intact un titre sans jeton', () => {
    expect(resolveTitleTokens('<red>Coffre', { activeViewId: 'competences', views })).toBe('<red>Coffre')
  })

  test('utilise le separateur du moteur par defaut', () => {
    const resolved = resolveTitleTokens('{breadcrumb}', { activeViewId: 'competences', views })
    expect(resolved).toBe(`Menu${DEFAULT_BREADCRUMB_SEPARATOR}Progression et Competences`)
  })
})

describe('viewTitle', () => {
  test('le titre de la vue active prime sur celui du menu', () => {
    const withTitle = [view('menu_root', 'Menu', null), view('sub', 'Sous-vue', 'menu_root', '<gold>{view}')]
    expect(viewTitle('<#FFFFFF>{breadcrumb}', { activeViewId: 'sub', views: withTitle })).toBe('<gold>Sous-vue')
  })

  test('retombe sur le titre du menu quand la vue n en declare pas', () => {
    expect(viewTitle('<#FFFFFF>{view}', { activeViewId: 'competences', views })).toBe(
      '<#FFFFFF>Progression et Competences',
    )
  })
})

describe('readBreadcrumbSeparator', () => {
  test('prend celui declare par l entree', () => {
    expect(readBreadcrumbSeparator({ breadcrumbSeparator: ' | ' })).toBe(' | ')
  })

  test('retombe sur celui du moteur quand il est absent ou vide', () => {
    expect(readBreadcrumbSeparator({})).toBe(DEFAULT_BREADCRUMB_SEPARATOR)
    expect(readBreadcrumbSeparator({ breadcrumbSeparator: '' })).toBe(DEFAULT_BREADCRUMB_SEPARATOR)
    expect(readBreadcrumbSeparator(undefined)).toBe(DEFAULT_BREADCRUMB_SEPARATOR)
  })
})

describe('viewOwnsTitle', () => {
  const own = [view('menu_root', 'Menu', null, '<gold>Vue A'), view('autre', 'Autre', null)]

  test('vrai quand la vue active déclare son propre titre', () => {
    expect(viewOwnsTitle({ activeViewId: 'menu_root', views: own })).toBe(true)
  })

  test('faux quand la vue active n’en déclare pas : le titre du menu s’applique', () => {
    expect(viewOwnsTitle({ activeViewId: 'autre', views: own })).toBe(false)
  })

  test('faux sans vue active, ou pour un titre blanc', () => {
    expect(viewOwnsTitle({ activeViewId: null, views: own })).toBe(false)
    expect(viewOwnsTitle({ activeViewId: 'b', views: [view('b', 'B', null, '   ')] })).toBe(false)
  })
})