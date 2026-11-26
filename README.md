# Philips OLED Android TV Launcher — Maquette interactive

Maquette web 16:9 (1920×1080) navigable 100 % au clavier (flèches D-Pad, Entrée, Échap) du futur launcher Android TV ultra-léger optimisé pour Philips OLED 810.

## Lancer la prévisualisation en local

Nécessite Node.js 20+ (aucune dépendance npm) :

```sh
node preview/server.mjs
```

Puis ouvrir `http://localhost:8090` dans un navigateur.

## Fonctionnalités incluses dans la maquette

- **Fonds d'écran OLED** : dégradé sombre *Aurore boréale* par défaut avec grain subtil + voile de lisibilité, options *Noir OLED pur (#000000)* et *Espace étoilé*.
- **Import photo 100 % local par QR Code** : génération locale du QR code (`preview/qr.js`), mini-serveur HTTP sur le Wi-Fi local (`preview/server.mjs`), page d'upload mobile (`preview/mobile.html`) et upscaling 4K automatique Lanczos3 + netteté (`preview/upscale-worker.js`).
- **Rangée APPS** : YouTube, Spotify, Twitch, TF1+, Netflix, Prime Video + tiroir *Toutes les applis*.
- **Rangée CONSOLES / Sources HDMI** :
  - PlayStation 5 (`HDMI 1`)
  - Nintendo Switch 2 (`HDMI 2`)
  - Blu-ray Panasonic DP-UB9000 (`HDMI 3`)
  - Décodeur TV Orange (`HDMI 4`)
  - Port HDMI modifiable (ou masquable) directement depuis le panneau Paramètres (`◀ ▶`).
