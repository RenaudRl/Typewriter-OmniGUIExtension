import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import { initMcFont } from './render/mcfont'
import './styles.css'

initMcFont()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
