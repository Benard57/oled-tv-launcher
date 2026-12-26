<div align="center">

# OLED TV Launcher

[![GitHub Release](https://img.shields.io/github/v/release/Benard57/oled-tv-launcher?style=flat-square&label=Release)](https://github.com/Benard57/oled-tv-launcher/releases)
[![Android TV](https://img.shields.io/badge/Android%20TV-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#installation)
[![Kotlin](https://img.shields.io/badge/Kotlin-Natif%20XML-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#compiler-depuis-les-sources)

Un écran d'accueil Android TV / Google TV léger (~2 Mo), sans publicité, sans bandeau *Watch Next* et sans télémétrie.

[Fonctionnalités](#fonctionnalités) • [Performances](#performances-ram) • [Installation](#installation) • [Spotify TV](#contrôle-spotify-tv)

</div>

---

## Fonctionnalités

- **Interface épurée au D-pad** : vos applications favorites, vos entrées HDMI-CEC (consoles, box TV, barre de son) et un tiroir complet, sans recommandations ni contenu sponsorisé.
- **Démo 3D au tout premier lancement & animation de bienvenue adaptative *(v3.2)*** : sur une installation fraîche, lecture en streaming progressif de la démo produit 1080p 30 fps (`MediaPlayer` + `SurfaceView`, zéro surpoids APK, watchdog 2 s, interruptible sur n'importe quelle touche) avant l'onboarding, avec bascule transparente vers l'intro vectorielle `WelcomeOverlayView` (~8,8 s `FULL` / ~5,5 s `Fallback`) si hors-ligne ou TV modeste (< 6/9). Aux démarrages à froid suivants : `WelcomeOverlayView` uniquement ; sur retour Home : aucune animation (seuls les effets de neige sont réinitialisés). *(Master 1080p 60 fps : [demo-oled-tv-launcher.mp4](https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-oled-tv-launcher.mp4) · flux TV 30 fps : [demo-tv-30fps.mp4](https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4))*
- **Tableau de bord « Santé TV » *(v3.0)*** : suivi en direct dans les Paramètres de la RAM libre/totale, des FPS / frame-time de l'interface, du score GPU et de l'état des protections OLED actives.
- **Export / Import complet par QR code *(v3.0)*** : portail web local (`NanoHTTPD`) pour envoyer des photos 4K, importer des musiques ou transférer toute sa configuration (apps épinglées, volume, source audio, thème) vers une autre TV en un scan. Le serveur s'arrête dès que la fenêtre est fermée.
- **Recherche rapide dans le header *(v3.0)*** : **Modale de recherche sombre OLED** instantanée (filtrage en mémoire au D-pad/clavier sans rechargement d'icônes).
- **Deux éditions dédiées** : **TV Launcher** pour les TV LED/LCD et box Android TV, **OLED TV Launcher** avec protection anti-burn-in (pixel shift et veille noire) pour les dalles OLED.
- **Fonds d'écran, diaporama 4K et saisons** : fonds animés légers, photos importées en 4K, effets météo/saisonniers désactivables en un clic via le **Mode Performance**.
- **Musique d'ambiance & Spotify TV** : pistes locales hors-ligne ou mini-contrôleur Spotify TV intégré dans la barre supérieure, avec pause automatique en cas de conflit audio.
- **Mises à jour manuelles** : vérification et installation depuis *Paramètres → Système*, sans tâche de fond permanente.

---

## Performances (RAM)

Mesuré sur une TV Android 14 / Google TV (2,7 Go de RAM, `TOTAL PSS` stabilisé au premier plan via `adb shell dumpsys meminfo`) :

| Écran d'accueil | RAM utilisée (`TOTAL PSS`) | Écart vs Google TV |
| :--- | :---: | :---: |
| **Google TV d'origine** | **149 Mo** | — |
| **OLED TV Launcher v2.6** | **81 Mo** | **−68 Mo (−46 %)** |
| **OLED TV Launcher v3.0.4** | **~63 Mo** *(64 069 KB)* | **−86 Mo (−58 %)** |

> Mesure réelle sur la `v3.0.4` avec fond d'écran actif : **62,6 Mo PSS** (`30,1 Mo` de Native Heap, `4,5 Mo` de Java Heap) grâce au chargement paresseux des bannières/icônes du tiroir (libérées à la fermeture), au plafonnement du diaporama en `1080p RGB_565` et à l'absence de tout service permanent en arrière-plan.

---

## Installation

Choisissez l'édition adaptée à votre téléviseur depuis la page [Releases](https://github.com/Benard57/oled-tv-launcher/releases) :

| Édition | Pour quel écran | Fichier APK |
| :--- | :--- | :--- |
| **TV Launcher** | TV LED / LCD, box Android TV, clé HDMI | `app-tv-release.apk` |
| **OLED TV Launcher** | TV OLED (inclut la protection anti-burn-in) | `app-oled-release.apk` |

### Directement sur la TV

1. Téléchargez l'APK correspondant depuis [Releases](https://github.com/Benard57/oled-tv-launcher/releases).
2. Transférez-le sur la TV avec **Send Files to TV** ou **Downloader**, puis installez-le.
3. Appuyez sur le bouton **Accueil (Home)** de la télécommande et sélectionnez le launcher → **Toujours**.

### Via ADB (PC → TV)

#### TV Launcher (LED / LCD)

```sh
adb install -r app-tv-release.apk
adb shell cmd package set-home-activity com.oledtv.launcher.tv/com.oledtv.launcher.MainActivity
adb shell am start -n com.oledtv.launcher.tv/com.oledtv.launcher.MainActivity
```

#### OLED TV Launcher (dalle OLED)

```sh
adb install -r app-oled-release.apk
adb shell cmd package set-home-activity com.oledtv.launcher/.MainActivity
adb shell am start -n com.oledtv.launcher/.MainActivity
```

---

## Contrôle Spotify TV

Le mini-contrôleur Spotify affiche le titre, l'artiste et les boutons Lecture/Pause/Suivant directement depuis l'application **Spotify TV** installée sur la télé (via `MediaSessionManager`, sans compte tiers ni connexion cloud).

1. Installez **Spotify TV** depuis le Play Store si ce n'est pas déjà fait.
2. Activez **Spotify** comme source audio dans *Paramètres → Apparence & Effets → Musique d'ambiance*.
3. Autorisez l'accès aux notifications lorsqu'il est demandé.

Certaines versions d'Android TV masquent le menu d'accès aux notifications. Dans ce cas, activez-le une seule fois via ADB :

```sh
# Édition OLED TV Launcher
adb shell cmd notification allow_listener com.oledtv.launcher/com.oledtv.launcher.MediaSessionListenerService

# Édition TV Launcher
adb shell cmd notification allow_listener com.oledtv.launcher.tv/com.oledtv.launcher.MediaSessionListenerService
```

---

## Compiler depuis les sources

Prérequis : **JDK 17** et **Android SDK (API 35)**.

```sh
cd android
./gradlew testTvDebugUnitTest testOledDebugUnitTest
./gradlew assembleTvRelease assembleOledRelease
```

Les APK générés se trouvent dans `android/app/build/outputs/apk/tv/release/` et `android/app/build/outputs/apk/oled/release/`.
