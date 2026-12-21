# OLED TV Launcher

Launcher **Android TV / Google TV** ultra-léger (~2,1 Mo, Kotlin + XML / ViewBinding natif, sans Jetpack Compose), **zéro télémétrie**, **zéro service en arrière-plan**, **sans bandeau *Watch Next* ni publicités**, conçu pour redonner de la fluidité aux téléviseurs et box Android TV (Android 8.0+ / `minSdk = 26`), de l'entrée de gamme aux dalles OLED.

---

## 2 éditions disponibles (`tv` & `oled`)

Les deux éditions conservent un `applicationId` et un nom affiché distincts (sans casser les mises à jour OTA existantes) :

| Édition | Nom affiché sur la TV | Package ID (`applicationId`) | Composant `MainActivity` | Rôle `HOME` | Protection OLED |
| :--- | :--- | :--- | :--- | :---: | :--- |
| **`tv`** (LED / LCD) | **TV Launcher** | `com.oledtv.launcher.tv` | `com.oledtv.launcher.tv/com.oledtv.launcher.MainActivity` | Oui | Désactivée à la compilation (zéro option/clé OLED) |
| **`oled`** (Dalle OLED) | **OLED TV Launcher** | `com.oledtv.launcher` | `com.oledtv.launcher/.MainActivity` | Oui | Complète (pixel shift + veille anti-burn-in, pilotable dans *Réglages → Système / OLED*) |

---

## Fonctionnalités clés (`v2.5.1`)

- **Assistant de premier démarrage (4 étapes au D-pad)** : Météo (& Protection OLED sur édition `oled`) → Applications favorites → Musique d'ambiance / Spotify → Rôle des ports HDMI.
- **Intégration Spotify Web API (OAuth 2.0 PKCE)** : connexion directe via le portail QR local (`http://<IP_TV>:<PORT>/spotify/callback`, sans mot de passe sur la TV), mini-contrôleur en haut de l'écran d'accueil (**Play/Pause**, **Suivant**, **Spotify TV**), polling léger (7 s) uniquement lorsque la source Spotify est active et l'écran allumé.
- **Gestion intelligente des conflits audio** : la source par défaut reste **Musiques locales** (`LOCAL`) ; dès que la source **Spotify** est sélectionnée ou qu'une lecture Spotify active est détectée, les musiques locales / de Noël sont automatiquement mises en pause.
- **Détection HDMI-CEC & appareils externes** : résolution automatique et personnalisable sur 4 ports HDMI (**PlayStation 5**, **Nintendo Switch**, **Xbox**, **Blu-ray**, **Samsung**, **Orange TV**, **Bbox**, **Freebox**, **Canal+**, **Barre de son**).
- **4 saisons, météo live & Mode Performance** : effets Canvas légers (zéro allocation par frame) actifs sur l'accueil et dans les Paramètres, météo **Open-Meteo** sans clé API, et **Mode Performance** en un clic.
- **Portail téléphone via QR Code (100 % local, `NanoHTTPD`)** : transfert de photos 4K, musiques d'ambiance saisonnières, connexion Spotify PKCE, recherche météo et sauvegarde/restauration `.json`. Le serveur démarre uniquement à l'ouverture de la modale QR et s'arrête immédiatement à sa fermeture.
- **Mises à jour OTA manuelles** : vérification et installation à la demande depuis *Réglages → Système* via **GitHub Releases**.

---

### ⚡ Performances & Mémoire (RAM)

Testé en conditions réelles sur une TV Android 14 / Google TV (2,7 Go de RAM) :

| Écran d'accueil | RAM utilisée | Comparé à Google TV |
| :--- | :---: | :---: |
| **Google TV d'origine** (avec services d'arrière-plan) | **149 Mo** | — |
| **OLED TV Launcher `v2.5.1`** | **81 Mo** | **−68 Mo (−46 %)** |

*(Mesure `TOTAL PSS` via ADB au premier plan. Même sans compter les services d'arrière-plan de Google TV qui tournent en continu, `OLED TV Launcher` reste **34 % plus léger** : 81 Mo contre 122 Mo.)*

---

## Installation rapide

### Option 1 : Directement sur la TV
1. Télécharge **`app-tv-release.apk`** (**TV Launcher** pour TV LED/LCD) ou **`app-oled-release.apk`** (**OLED TV Launcher** pour TV OLED) depuis la page [Releases](https://github.com/Benard57/oled-tv-launcher/releases).
2. Transfère et installe l'APK sur la TV avec **Send Files to TV** ou **Downloader** (autorise l'installation depuis des sources inconnues si demandé).

### Option 2 : Via ADB (PC → TV)

#### Édition `tv` — **TV Launcher** (`com.oledtv.launcher.tv`)
```sh
# Installer / mettre à jour
adb install -r app-tv-release.apk

# Définir comme launcher par défaut (bouton Home)
adb shell cmd package set-home-activity com.oledtv.launcher.tv/com.oledtv.launcher.MainActivity

# Lancer immédiatement le launcher
adb shell am start -n com.oledtv.launcher.tv/com.oledtv.launcher.MainActivity
```

#### Édition `oled` — **OLED TV Launcher** (`com.oledtv.launcher`)
```sh
# Installer / mettre à jour
adb install -r app-oled-release.apk

# Définir comme launcher par défaut (bouton Home)
adb shell cmd package set-home-activity com.oledtv.launcher/.MainActivity

# Lancer immédiatement le launcher
adb shell am start -n com.oledtv.launcher/.MainActivity
```

### Définir comme launcher par défaut depuis la TV
- Appuie sur le bouton **Accueil (Home)** de la télécommande et sélectionne **TV Launcher** (édition `tv`) ou **OLED TV Launcher** (édition `oled`) → **Toujours**.
- Ou dans Android TV : **Paramètres → Applications → Applications par défaut → Application d'accueil**.

---

## Compilation depuis les sources

Prérequis : **JDK 17** et **Android SDK** (API 35).

```sh
cd android
./gradlew testTvDebugUnitTest testOledDebugUnitTest
./gradlew assembleTvRelease assembleOledRelease
```

Les APKs générés se trouvent dans :
- `android/app/build/outputs/apk/tv/release/app-tv-release.apk` (**TV Launcher**, `com.oledtv.launcher.tv`)
- `android/app/build/outputs/apk/oled/release/app-oled-release.apk` (**OLED TV Launcher**, `com.oledtv.launcher`)

> - Pour la signature release locale, créez `android/keystore.properties` (non suivi par Git) contenant `storeFile`, `storePassword`, `keyAlias` et `keyPassword`.
> - Pour embarquer un Client ID Spotify par défaut dans l'APK (recommandé pour une connexion en 1 clic sans saisie), ajoutez `DEFAULT_SPOTIFY_CLIENT_ID=<votre_client_id>` dans `android/local.properties` (non suivi par Git) ou dans la variable d'environnement du même nom. Un Client ID personnalisé reste saisissable dans *Options avancées* du portail QR.
