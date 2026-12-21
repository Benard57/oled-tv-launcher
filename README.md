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
- **Deux éditions dédiées** : **TV Launcher** pour les TV LED/LCD et box Android TV, **OLED TV Launcher** avec protection anti-burn-in (pixel shift et veille noire) pour les dalles OLED.
- **Fonds d'écran, diaporama 4K et saisons** : fonds animés légers, photos importées en 4K, effets météo/saisonniers désactivables en un clic via le **Mode Performance**.
- **Musique d'ambiance & Spotify TV** : pistes locales hors-ligne ou mini-contrôleur Spotify TV intégré dans la barre supérieure, avec pause automatique en cas de conflit audio.
- **Configuration depuis le téléphone (QR Code)** : portail web local (`NanoHTTPD`) pour envoyer des photos, importer des musiques, choisir la ville météo (Open-Meteo) ou sauvegarder sa configuration en `.json`. Le serveur s'arrête dès que la fenêtre est fermée.
- **Mises à jour manuelles** : vérification et installation depuis *Paramètres → Système*, sans tâche de fond permanente.

---

## Performances (RAM)

Mesuré sur une TV Android 14 / Google TV (2,7 Go de RAM, `TOTAL PSS` au premier plan via ADB) :

| Écran d'accueil | RAM utilisée | Écart |
| :--- | :---: | :---: |
| **Google TV d'origine** | **149 Mo** | — |
| **OLED TV Launcher** | **81 Mo** | **−68 Mo (−46 %)** |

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
