# OLED TV Launcher — Démo produit Cinetic v3 (`demo-tv-30fps.mp4`)

Démo produit « keynote / produit » conçue avec la méthodologie **Cinetic v3 (`cinetic-studio`)** dans un dossier isolé (sans modifier `demo-video/` ni les APK existants).

## Spécifications cible (Philips OLED 810)
- **Durée** : `28.000 s` exactes (`840 frames` @ `30 fps` progressif, grille `120 BPM` = `15 frames/beat`)
- **Vidéo** : `1920×1080`, **HEVC 10 bits** (`libx265`, `Main 10`, `yuv420p10le`, `-tag:v hvc1`), **Rec.709** (`bt709` limited `tv`), SAR `1:1`, `+faststart`, **< 25 Mo**
- **Noir OLED pur** : fond `#000000` sans halos radiaux diffus plein écran, zéro dither/grain artificiel, dernière seconde complète (`27.00 s → 28.00 s`) en **vrai noir pur `RGB(0,0,0)`**
- **Audio** : **AAC LC `256 kbps` / `48 kHz` stéréo** (synthèse additive pure 120 BPM sans bruit blanc ni souffle, silence absolu sur la dernière seconde)

## Structure
- `edit.json` : découpage éditorial Cinetic (beats, fenêtres de lecture, actions produit)
- `scene/index.html`, `scene/style.css`, `scene/timeline.js` : scène vectorielle & UI fidèle à OLED TV Launcher, pilotée de manière déterministe par `window.renderFrame(t, frame)`
- `scripts/synth-audio.mjs` : composition 120 BPM + foley D-pad panoramiqué 48 kHz stéréo
- `scripts/render.mjs` : rendu supersamplé 2× (Playwright/Edge) pipé vers FFmpeg HEVC 10-bit
- `assets/manrope.woff2` : police Manrope officielle du launcher

## Commandes
```bash
cd demo-video-cinetic
npm run preview-frames   # Génère les planches de contrôle dans work/stills/
npm run render           # Génère demo-tv-30fps.mp4
```

## Audit Cinetic
```bash
python "C:\Users\matte\.gemini\config\skills\cinetic-studio\scripts\review.py" --plan edit.json --seconds 28 --fps 30
python "C:\Users\matte\.gemini\config\skills\cinetic-studio\scripts\review.py" demo-tv-30fps.mp4 --fps 30 --size 1920x1080 --seconds 28 --max-peak -1 --edit edit.json --auto --out work/proof
```
