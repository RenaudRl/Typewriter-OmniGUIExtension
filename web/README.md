# BTC GUI Editor — Web (Vite + React + TypeScript)

Éditeur web WYSIWYG officiel de l'extension `Typewriter-GUIExtension`.

## Architecture

- **Serveur** : l'extension Kotlin embarque un serveur Ktor unifié (HTTP + WebSocket)
  sur un seul port (défaut `8082`), activable via `plugins/Typewriter/gui_editor.yml`.
- **Protocole** : WebSocket `/ws`, enveloppes JSON corrélées par UUID :
  - Requête : `{"id":"<uuid>","type":"fetchMenuList","payload":{...}}`
  - Réponse : `{"id":"<uuid>","ok":true,"data":{...}}`
  - Push serveur : `{"event":"guiAssetsUpdate","data":{...}}`
- **Auth** : si `editor.auth-token` est défini, le token est requis
  (`?token=` ou `Authorization: Bearer`) sur `/ws`, `/textures`, `/assets`, `/api/debug`.
- **State** : Zustand ; validation des payloads via zod (`src/protocol/messages.ts`).

## Développement

```bash
npm install
npm run dev      # http://localhost:5173 — proxy /ws, /api, /textures vers :8082
```

Lancer en parallèle un serveur Paper avec l'extension et `editor.enabled: true`.

## Build production

```bash
npm run build    # → dist/
```

Le build Gradle de l'extension (`processResources`) exécute automatiquement
`npm run build` et embarque `dist/` dans le JAR (`resources/web/`).
En dev, le serveur Kotlin sert aussi `gui-editor-web/dist` directement du disque
s'il existe (pas besoin de rebuilder le JAR pour tester le front).

## Structure

```
src/
├── protocol/messages.ts   # Schémas zod du protocole partagé avec le Kotlin
├── net/wsClient.ts        # Client WS : corrélation requête/réponse, reconnexion
├── state/editorStore.ts   # Store Zustand (connexion, menus, sélection)
├── components/            # Panneaux UI (liste des menus, statut…)
└── App.tsx                # Shell de l'application
```

## Fonctionnalités (ÉTAPES 3-4 livrées)

**Rendu WYSIWYG** : textures conteneurs composées comme le client vanilla (inventaire
joueur inclus), titres compilés (MiniMessage, glyphes custom avec ascent réel, espaces
négatifs, centrage fidèle aux `*Screen`), vraies icônes d'items, zoom entier ×1-×6.

**Édition** : déplacement au pixel (Shift = snap 18px), resize, drop d'assets depuis le
panneau bas, arbre de layers imbriqué (drag & drop avant/dans/après), panneau de
propriétés par type (flexbox CSS complet pour les conteneurs), tilemaps peignables au
pinceau, undo/redo (Ctrl+Z/Y), sauvegarde staging (Ctrl+S) + publication.

**Navigation** : mode test — scroll des viewports à la molette (pas de 18px), survol et
clic des slots.

## Raccourcis

| Touche | Action |
|---|---|
| Ctrl+Z / Ctrl+Shift+Z / Ctrl+Y | Annuler / Rétablir |
| Ctrl+S | Enregistrer |
| Suppr | Supprimer le layer sélectionné |
| Flèches (+Shift) | Déplacer de 1px (18px) |
| Shift pendant un drag | Snap grille 18px |
| Alt/clic droit sur tilemap | Gomme |

## Prochaines étapes

- Compilation flexbox → `<shift:N>` depuis les positions DOM résolues (`compileMenu`)
- Éditeur d'états / LayerOverride (`fetchMenuStates`)
- Delta encoding du protocole (JSON Patch)
- Création de menus depuis l'éditeur (`createMenu`)
