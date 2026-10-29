import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import Root from './Root'
import { initMcFont } from './render/mcfont'
import './styles.css'

initMcFont()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <Root />
  </StrictMode>,
)
