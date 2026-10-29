import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useState } from 'react'
import type { ReactElement } from 'react'
import { AssetImage, imageFailureTitle } from './AssetImage'

// Les composants se testent ici sans DOM : useState est remplacé pour piloter l'état d'échec,
// et l'élément <img> rendu est lu tel quel.
vi.mock('react', async (importOriginal) => ({ ...(await importOriginal<typeof import('react')>()), useState: vi.fn() }))

const setFailedSrc = vi.fn()
const imgOf = (element: ReactElement) => element.props as {
  className?: string
  title?: string
  onError: () => void
}

describe('AssetImage (F-07)', () => {
  beforeEach(() => {
    setFailedSrc.mockClear()
    vi.mocked(useState).mockReturnValue([null, setFailedSrc])
  })

  it('n’ajoute aucune marque tant que l’image charge', () => {
    const img = imgOf(AssetImage({ src: '/textures?id=a', assetId: 'btc:a', className: 'title-image', title: 'a' }))
    expect(img.className).toBe('title-image')
    expect(img.title).toBe('a')
  })

  it('retient l’adresse qui a échoué quand le navigateur signale une erreur', () => {
    imgOf(AssetImage({ src: '/textures?id=a', assetId: 'btc:a' })).onError()
    expect(setFailedSrc).toHaveBeenCalledWith('/textures?id=a')
  })

  it('marque l’image en échec et dit laquelle, au lieu de laisser un trou muet', () => {
    vi.mocked(useState).mockReturnValue(['/textures?id=a', setFailedSrc])
    const img = imgOf(AssetImage({ src: '/textures?id=a', assetId: 'btc:a', className: 'title-image', title: 'a' }))
    expect(img.className).toBe('title-image asset-image-failed')
    expect(img.title).toBe(imageFailureTitle('btc:a'))
    expect(img.title).toContain('btc:a')
  })

  it('n’en veut pas à une nouvelle adresse pour l’échec d’une ancienne', () => {
    vi.mocked(useState).mockReturnValue(['/textures?id=old', setFailedSrc])
    const img = imgOf(AssetImage({ src: '/textures?id=new', assetId: 'btc:a' }))
    expect(img.className).toBeUndefined()
  })
})
