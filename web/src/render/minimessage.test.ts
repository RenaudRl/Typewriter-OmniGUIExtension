import { describe, expect, it } from 'vitest'
import { parseMiniMessage, plainText, stripTags, titleDrawnAssetIds } from './minimessage'

const texts = (raw: string) =>
  parseMiniMessage(raw)
    .filter((token) => token.kind === 'text')
    .map((token) => token as Extract<ReturnType<typeof parseMiniMessage>[number], { kind: 'text' }>)

describe('parseMiniMessage — couleurs', () => {
  it('applique une couleur nommée au texte qui suit', () => {
    expect(texts('<gold>Boutique')[0].style.color).toBe('#FFAA00')
  })

  it('applique une couleur hexadécimale, normalisée en majuscules', () => {
    expect(texts('<#ffa640>Accueil')[0].style.color).toBe('#FFA640')
  })

  it('étend une hexadécimale à trois chiffres', () => {
    expect(texts('<#f0a>Court')[0].style.color).toBe('#FF00AA')
  })

  it('lit la forme explicite <color:nom>', () => {
    expect(texts('<color:aqua>Eau')[0].style.color).toBe('#55FFFF')
  })

  it('rend un dégradé valide comme une suite de couleurs', () => {
    expect(texts('<gradient:aqua:blue>Deg')[0].style.gradient).toEqual(['#55FFFF', '#5555FF'])
  })

  it('rend l arc-en-ciel comme un dégradé de six couleurs', () => {
    expect(texts('<rainbow>Iris')[0].style.gradient).toHaveLength(6)
  })

  it('remet le style à zéro sur <reset>', () => {
    const parts = texts('<gold><bold>A<reset>B')
    expect(parts[parts.length - 1].style).toEqual({})
  })

  it('rend son style au texte qui suit une balise fermante', () => {
    const parts = texts('<gold>A</gold>B')
    expect(parts[parts.length - 1].style.color).toBeUndefined()
  })
})

describe('parseMiniMessage — décorations', () => {
  it('reconnaît le gras et sa forme courte', () => {
    expect(texts('<bold>A')[0].style.bold).toBe(true)
    expect(texts('<b>A')[0].style.bold).toBe(true)
  })

  it('désactive une décoration avec la forme négative', () => {
    expect(texts('<italic>A<!italic>B')[1].style.italic).toBe(false)
  })
})

describe('parseMiniMessage — balises non textuelles', () => {
  it("ne rend rien d'un <gui_line>, placeholders compris, et reprend après", () => {
    expect(parseMiniMessage('a<gui_line:7:left:20:uicore:btc/d0><red>x <typewriter_or></red></gui_line>b'))
      .toEqual([{ kind: 'text', text: 'a', style: {} }, { kind: 'text', text: 'b', style: {} }])
  })

  it('produit un décalage pour <shift:N>', () => {
    expect(parseMiniMessage('<shift:-20>A')[0]).toEqual({ kind: 'shift', px: -20 })
  })

  it('ignore un décalage nul, qui ne bouge pas le curseur', () => {
    expect(parseMiniMessage('<shift:0>A').some((token) => token.kind === 'shift')).toBe(false)
  })

  it('produit une image, identifiant complet même avec des deux-points', () => {
    expect(parseMiniMessage('<image:craftengine:gui/menu.png>')[0])
      .toEqual({ kind: 'image', id: 'craftengine:gui/menu.png', style: {} })
  })

  it('porte la couleur en vigueur sur l’image, que le client multiplie à la texture (F-12)', () => {
    expect(parseMiniMessage('<color:#ff8800><image:a:b.png>')[0])
      .toMatchObject({ kind: 'image', style: { color: '#FF8800' } })
  })

  it('consomme une balise d interaction sans la montrer', () => {
    expect(plainText('<hover:show_text:"Info">Nom')).toBe('Nom')
  })
})

describe('parseMiniMessage — balises que le moteur ne résout pas', () => {
  it('laisse littérale une couleur qui n existe pas', () => {
    expect(plainText('<orange>Heat Source')).toBe('<orange>Heat Source')
  })

  it('laisse littéral un dégradé dont une couleur n existe pas', () => {
    expect(plainText('<gradient:gold:orange>Demo')).toBe('<gradient:gold:orange>Demo')
  })
})

describe('plainText', () => {
  it('retire les balises résolues et rend le texte lisible', () => {
    expect(plainText('<gold><bold>Boutique')).toBe('Boutique')
  })

  it('retire les caractères de la zone privée, qui portent les glyphes', () => {
    expect(plainText('Nom')).toBe('Nom')
  })

  it('coupe les espaces de bord', () => {
    expect(plainText('  <gold>Nom  ')).toBe('Nom')
  })
})

describe('titleDrawnAssetIds', () => {
  const byUnicode = new Map([['', { id: 'skills:woodcutting' }]])

  it('relève une texture posée par <image:>', () => {
    expect([...titleDrawnAssetIds('<image:btc:banner>', byUnicode)]).toEqual(['btc:banner'])
  })

  it('relève une texture portée par son caractère de glyphe', () => {
    expect([...titleDrawnAssetIds('AB', byUnicode)]).toEqual(['skills:woodcutting'])
  })

  it('ne relève rien sur un titre purement textuel', () => {
    expect(titleDrawnAssetIds('<gold>Boutique', byUnicode).size).toBe(0)
  })
})

describe('stripTags', () => {
  it('retire toute balise, résolue ou non', () => {
    expect(stripTags('<gold><orange>Nom</gold>')).toBe('Nom')
  })
})
