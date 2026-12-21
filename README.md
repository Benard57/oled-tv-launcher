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

## Empreinte RAM mesurée

Benchmark réel via `adb shell dumpsys meminfo` au premier plan sur **Philips Google TV TA5** (Android 14 / API 34 · `MemTotal = 2 786,1 Mo` · `MemAvailable = 837,6 Mo` avec Google TV Home / `855,9 Mo` avec OLED TV Launcher · `1 Mo = 1 024 kB`) :

| Launcher | `TOTAL PSS` | `TOTAL RSS` | Java Heap | Code | Private Other |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Google TV Home** (`launcherx` seul) | **122,0 Mo** | **195,4 Mo** | 18,8 Mo | 13,1 Mo | 13,7 Mo |
| **Google TV Home** (`launcherx` + `:coreservices`) | **149,2 Mo** | **287,8 Mo** | 24,9 Mo | 13,5 Mo | 15,5 Mo |
| **OLED TV Launcher `v2.5.1`** (`com.oledtv.launcher`) | **80,7 Mo** | **164,1 Mo** | 5,2 Mo | 21,1 Mo | 1,3 Mo |
| **Gain vs `launcherx` seul** | **−41,3 Mo (−33,8 %)** | **−31,3 Mo (−16,0 %)** | −13,6 Mo | +7,9 Mo | −12,4 Mo |
| **Gain vs Google TV complet (`+ :coreservices`)** | **−68,5 Mo (−45,9 %)** | **−123,7 Mo (−43,0 %)** | −19,7 Mo | +7,5 Mo | −14,2 Mo |

> *Notes* :
> - Mesure `v2.5.1` prise à chaud peu après l'installation (`Swap PSS` : `0,1 Mo` pour OLED TV Launcher vs `11,7 Mo` pour `launcherx` seul / `16,4 Mo` avec `:coreservices`), d'où les pages `Code` encore résidentes en RAM (`21,1 Mo` vs `2,9 Mo` mesurés sur une `v2.4.1` stabilisée à `67,3 Mo` PSS).
> - Le `TOTAL PSS` Android 14 inclut déjà le `Swap PSS`.
> - Le `Native Heap` (`43,0 Mo` pour OLED TV Launcher vs `47,6 Mo` pour `launcherx` seul) inclut le fond d'écran haute résolution et le rendu Canvas actif.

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
> - Pour pré-configurer un Client ID Spotify au build (optionnel, aussi saisissable via le portail QR), ajoutez `SPOTIFY_CLIENT_ID=<votre_client_id>` dans `android/local.properties` (non suivi par Git).
