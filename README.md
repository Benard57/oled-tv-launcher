# OLED TV Launcher

Launcher **Android TV / Google TV** ultra-léger (~2,5 Mo, Kotlin + XML / ViewBinding natif, sans Jetpack Compose), **zéro télémétrie**, **zéro service en arrière-plan**, **sans bandeau *Watch Next* ni publicités**, conçu pour redonner de la fluidité aux téléviseurs et box Android TV, de l'entrée de gamme aux dalles OLED.

---

## Fonctionnalités clés (v2.0.0)

### 2 éditions disponibles (`tv` & `oled`)

| Édition | Package ID | Rôle `HOME` | Protection OLED | Effet de respiration | Réglages & JSON |
| :--- | :--- | :---: | :---: | :---: | :--- |
| **`tv`** (LED / LCD) | `com.oledtv.launcher.tv` | Oui | Désactivée à la compilation | Désactivé | Aucune option ni clé OLED |
| **`oled`** (Dalle OLED) | `com.oledtv.launcher` | Oui | Complète (activée par défaut, toggle dans *Réglages → Système / OLED*) | Actif | Options & clés OLED complètes |

- **Assistant de premier démarrage** : onboarding en 3 étapes navigable au D-pad au premier lancement uniquement (relançable depuis *Réglages*).
- **4 ports HDMI configurables** avec détection HDMI-CEC.

### Protection anti-burn-in OLED (optionnelle)
- **Pixel shift Lissajous** subtil et **atténuation automatique** de l'interface après inactivité.
- **Veille fond pur / diaporama** automatique (délai configurable, 5 min par défaut).
- Lorsque le toggle *Protection OLED* est désactivé (TV LED classique), la boucle de protection est totalement coupée (zéro overhead CPU).

### Détection HDMI-CEC & appareils externes
- Détection des entrées via `TvInputManager` et résolution de style par appareil : **PlayStation 5**, **Nintendo Switch**, **Xbox**, **Blu-ray**, **Samsung**, **Orange TV**, **Bbox**, **Freebox**, **Canal+**, **Barre de son** (ou masquage des ports inutilisés).

### 4 saisons, météo live & Mode Performance
- **Effets visuels légers** (Canvas natif, zéro allocation par frame) : **Hiver** (neige + guirlande optionnelle), **Printemps** (fleurs), **Été** (lucioles), **Automne** (feuilles).
- **Météo live** via **Open-Meteo** (sans clé API, recherche libre de ville et cache local agressif) avec effets pluie / brume / neige synchronisés.
- **Mode Performance** en un clic : coupe tous les effets saisonniers et micro-animations pour une réactivité maximale sur les box modestes.

### Portail téléphone via QR Code (100 % local)
- Génère un **QR code** ouvrant une page web locale sur le même Wi-Fi (`NanoHTTPD`) :
  - **Photos** : envoi simple ou multiple avec adaptation 4K Lanczos3 pour le diaporama.
  - **Musique d'ambiance** : ajout de pistes audio (`.mp3`, `.ogg`, `.m4a`, `.wav`, `.flac`, `.aac`, `.opus`).
  - **Météo** : recherche et changement de ville à distance.
  - **Configuration** : export et restauration `.json`.
- Le serveur HTTP local démarre uniquement à l'ouverture de l'écran QR et s'arrête immédiatement à sa fermeture.

### Export / Import `.json` & Mises à jour OTA
- **Sauvegarde complète** des préférences au format `launcher-config.json` (stockage local ou portail téléphone).
- **Mises à jour OTA manuelles** depuis *Réglages → Système* via **GitHub Releases** (aucune vérification automatique en arrière-plan).

---

## Installation rapide

### Option 1 : Directement sur la TV
1. Télécharge **`app-tv-release.apk`** (TV LED/LCD standard) ou **`app-oled-release.apk`** (TV OLED) depuis la page [Releases](https://github.com/Benard57/oled-tv-launcher/releases).
2. Transfère et installe l'APK sur la TV avec **Send Files to TV** ou **Downloader** (autorise l'installation depuis des sources inconnues si demandé).

### Option 2 : Via ADB (PC → TV)
```sh
adb install -r app-tv-release.apk   # ou app-oled-release.apk
```

### Définir comme launcher par défaut
- Appuie sur le bouton **Accueil (Home)** de la télécommande et sélectionne **TV Launcher → Toujours**.
- Ou dans Android TV : **Paramètres → Applications → Applications par défaut → Application d'accueil**.

---

## Compilation depuis les sources

Prérequis : **JDK 17** et **Android SDK** (API 35).

```sh
cd android
./gradlew testTvDebugUnitTest testOledDebugUnitTest
./gradlew assembleTvRelease assembleOledRelease
```

Les APKs générés se trouvent dans `android/app/build/outputs/apk/tv/release/app-tv-release.apk` et `android/app/build/outputs/apk/oled/release/app-oled-release.apk`.

> Pour la signature release locale, créez un fichier `android/keystore.properties` (non suivi par Git) contenant `storeFile`, `storePassword`, `keyAlias` et `keyPassword`.
