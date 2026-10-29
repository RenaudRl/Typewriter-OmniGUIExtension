import { describe, expect, test } from 'vitest'
import {
  activeView,
  authoringViewId,
  declaredDefaultViewId,
  readViews,
  resolveViewFrameLayout,
  templateFillingFrame,
} from './menuViews'

const VIEWS = readViews({
  views: [
    { id: 'menu_root', name: 'Racine', frames: { domains: 'shell_domains' } },
    { id: 'competences', name: 'Compétences', parentId: 'menu_root', frames: { subviews: 'rpg_subviews_scroll' } },
    { id: 'competences_global', name: 'Global', parentId: 'competences' },
  ],
})

const POOL = new Set([
  'shell_domains',
  'rpg_subviews_scroll',
  'competences_global_content',
  'competences_actions',
])

describe('resolveViewFrameLayout', () => {
  test('la correspondance explicite de la vue gagne', () => {
    expect(resolveViewFrameLayout(VIEWS, 'competences', 'subviews', POOL)).toBe('rpg_subviews_scroll')
  })

  test('à défaut, la convention `{vue}_{cadre}` s’applique', () => {
    expect(resolveViewFrameLayout(VIEWS, 'competences_global', 'content', POOL))
      .toBe('competences_global_content')
  })

  test('une sous-vue hérite du cadre de son parent', () => {
    expect(resolveViewFrameLayout(VIEWS, 'competences_global', 'actions', POOL))
      .toBe('competences_actions')
  })

  test('la remontée traverse deux niveaux jusqu’à la racine', () => {
    expect(resolveViewFrameLayout(VIEWS, 'competences_global', 'domains', POOL)).toBe('shell_domains')
  })

  test('une correspondance explicite absente du pool ne résout pas le cadre', () => {
    const views = readViews({ views: [{ id: 'v', frames: { content: 'jamais_declare' } }] })
    expect(resolveViewFrameLayout(views, 'v', 'content', POOL)).toBeNull()
  })

  test('un cadre sans layout nulle part reste vide plutôt que de disparaître', () => {
    expect(resolveViewFrameLayout(VIEWS, 'competences_global', 'inconnu', POOL)).toBeNull()
  })

  test('un cycle de parentId se termine au lieu de boucler', () => {
    const views = readViews({
      views: [
        { id: 'a', parentId: 'b' },
        { id: 'b', parentId: 'a' },
      ],
    })
    expect(resolveViewFrameLayout(views, 'a', 'content', POOL)).toBeNull()
  })

  test('sans vue active, rien ne se résout', () => {
    expect(resolveViewFrameLayout(VIEWS, null, 'content', POOL)).toBeNull()
  })
})

describe('readViews', () => {
  test('le menu prend la valeur du template mais garde la place de l’ancêtre', () => {
    const views = readViews(
      { views: [{ id: 'accueil', name: 'Du template' }, { id: 'boutique', name: 'Boutique' }] },
      { views: [{ id: 'accueil', name: 'Le mien' }] },
    )
    expect(views.map((view) => `${view.id}:${view.name}`)).toEqual([
      'accueil:Le mien',
      'boutique:Boutique',
    ])
  })

  test('une vue propre inédite se range après celles du template', () => {
    const views = readViews({ views: [{ id: 'hub' }] }, { views: [{ id: 'mienne' }] })
    expect(views.map((view) => view.id)).toEqual(['hub', 'mienne'])
  })

  test('une vue sans id est ignorée', () => {
    expect(readViews({ views: [{ name: 'orpheline' }, { id: 'ok' }] }).map((v) => v.id)).toEqual(['ok'])
  })

  test('une vue sans nom se nomme par son id', () => {
    expect(readViews({ views: [{ id: 'brut' }] })[0].name).toBe('brut')
  })
})

describe('vues-gabarit hors `views[]`', () => {
  // Forme réelle de `menu_cosmetics` : le hub `cosmetiques` ne mappe pas `content`, le gabarit si.
  const ENTREE = {
    views: [{ id: 'cosmetiques', frames: { subviews: 'cosmetics_subviews_scroll' } }],
    categoryView: { id: '', name: '{category_name}', parentId: 'cosmetiques', frames: { content: 'cosmetics_content' } },
  }
  const POOL_COSMETICS = new Set(['cosmetics_subviews_scroll', 'cosmetics_content'])

  test('le gabarit est lu et nommé par son champ quand il n’a pas d’id', () => {
    const vues = readViews(ENTREE)
    expect(vues.map((v) => v.id)).toEqual(['cosmetiques', 'categoryView'])
    expect(vues.find((v) => v.id === 'categoryView')?.template).toBe(true)
  })

  test('une vue déclarée n’est jamais marquée gabarit', () => {
    expect(readViews(ENTREE).find((v) => v.id === 'cosmetiques')?.template).toBe(false)
  })

  test('un gabarit vide n’encombre pas la liste', () => {
    expect(readViews({ regionView: { id: '', name: '', frames: {} } })).toEqual([])
  })

  test('le cadre vide du hub est annoncé comme rempli par le gabarit', () => {
    const vues = readViews(ENTREE)
    expect(templateFillingFrame(vues, 'cosmetiques', 'content', POOL_COSMETICS)).toBe('{category_name}')
  })

  test('un cadre qu’aucun gabarit ne remplit reste un vrai trou', () => {
    const vues = readViews(ENTREE)
    expect(templateFillingFrame(vues, 'cosmetiques', 'inconnu', POOL_COSMETICS)).toBeNull()
  })

  test('un gabarit rattaché à une autre vue ne remplit pas celle-ci', () => {
    const vues = readViews(ENTREE)
    expect(templateFillingFrame(vues, 'menu_root', 'content', POOL_COSMETICS)).toBeNull()
  })

  test('le gabarit résout le cadre pour sa propre vue', () => {
    const vues = readViews(ENTREE)
    expect(resolveViewFrameLayout(vues, 'categoryView', 'content', POOL_COSMETICS))
      .toBe('cosmetics_content')
  })
})

describe('vue par défaut déclarée', () => {
  test('le menu l’emporte sur son template', () => {
    expect(declaredDefaultViewId({ defaultViewId: 'competences' }, { defaultViewId: 'menu_root' }))
      .toBe('competences')
  })

  test('un défaut vide laisse passer celui du template', () => {
    expect(declaredDefaultViewId({ defaultViewId: '' }, { defaultViewId: 'menu_root' }))
      .toBe('menu_root')
  })

  test('un défaut qui ne désigne aucune vue est renvoyé tel quel', () => {
    // Le remplacer par celui du template ouvrirait un autre écran que le runtime.
    expect(declaredDefaultViewId({ defaultViewId: 'disparue' }, { defaultViewId: 'menu_root' }))
      .toBe('disparue')
  })

  test('sans aucun défaut déclaré, il n’y en a pas', () => {
    expect(declaredDefaultViewId({}, {})).toBeNull()
  })
})

describe('vue d’ouverture dans l’éditeur', () => {
  test('la vue que le menu redéclare est celle qu’on ouvre', () => {
    // Le menu des cosmétiques redéclare la vue `cosmetiques` du châssis partagé : c'est son sujet.
    expect(authoringViewId(VIEWS, { views: [{ id: 'competences' }] }, 'menu_root')).toBe('competences')
  })

  test('un menu sans vue propre ouvre le défaut déclaré', () => {
    expect(authoringViewId(VIEWS, {}, 'competences')).toBe('competences')
  })

  test('un défaut introuvable retombe sur la première vue du châssis', () => {
    expect(authoringViewId(VIEWS, {}, 'disparue')).toBe('menu_root')
  })
})

describe('vue active', () => {
  test('la vue demandée prime sur le défaut', () => {
    expect(activeView(VIEWS, 'competences', 'menu_root')?.id).toBe('competences')
  })

  test('une vue demandée inexistante retombe sur le défaut', () => {
    expect(activeView(VIEWS, 'fantome', 'competences')?.id).toBe('competences')
  })

  test('sans rien de résolvable, la première vue déclarée sert', () => {
    expect(activeView(VIEWS, 'fantome', 'disparue')?.id).toBe('menu_root')
  })
})
