import { useMemo, useSyncExternalStore } from 'react'
import { useClientJar } from '../clientjar/clientAssets'
import { getProfile, onProfileChange } from '../net/health'
import { selectTitleFont, type TitleFont } from './titleFont'

/** The font every text of the canvas is drawn with: the imported jar's sheets, else the bundled sheet (public) or the TTF (inherited). */
export function useTitleFont(): TitleFont {
  const clientJar = useClientJar()
  const profile = useSyncExternalStore(onProfileChange, getProfile, getProfile)
  return useMemo(() => selectTitleFont(clientJar, profile), [clientJar, profile])
}
