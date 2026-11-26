# Philips OLED Android TV Launcher

Launcher Android TV ultra-léger en Kotlin (XML / ViewBinding pur, sans Jetpack Compose) optimisé pour **Philips OLED 810 (Google TV)**, accompagné de sa maquette interactive 16:9.

## Application Android TV (`android/`)

### Caractéristiques
- **Zéro service en arrière-plan**, zéro SDK tiers lourd, empreinte RAM minimale.
- **3 thèmes intégrés + voile de lisibilité** : *Aurore boréale* par défaut (bleu nuit / violet profond avec grain anti-banding OLED), *Noir OLED pur* (`#000000`), et *Espace étoilé*.
- **Import photo 100 % local par QR code** : génère un QR code à usage unique (`QrEncoder.kt`) pointant vers un serveur HTTP local embarqué (`NanoHTTPD`, `LocalUploadServer.kt`), avec **upscaling 4K Lanczos3 + netteté** (`Upscaler4K.kt`) si l'image est inférieure à `3840×2160`.
- **Applications** : YouTube, Spotify, Twitch, TF1+, Netflix, Prime Video + tiroir grille 5 colonnes pour toutes les applications installées (`PackageManager`).
- **4 sources HDMI via `TvInputManager`** :
  - PlayStation 5 (`HDMI 1`)
  - Nintendo Switch 2 (`HDMI 2`)
  - Blu-ray Panasonic DP-UB9000 (`HDMI 3`)
  - Décodeur TV Orange (`HDMI 4`)
  - Ports modifiables ou masquables depuis les Paramètres (`◀ ▶`).
- **Manifeste** : déclare `LEANBACK_LAUNCHER`, `LAUNCHER`, `HOME` et `DEFAULT` pour pouvoir tester l'app normalement ou la définir comme écran d'accueil par défaut.

### Compiler et installer sur la TV

```sh
cd android
./gradlew testDebugUnitTest assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Pour la signature release locale, créer `android/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).

---

## Prévisualisation web interactive (`preview/`)

Maquette 1920×1080 navigable au clavier (flèches D-Pad, Entrée, Échap) :

```sh
node preview/server.mjs
```

Puis ouvrir `http://localhost:8090`.
