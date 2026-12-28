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

- **Fonds d'écran Espace & OLED intégrés *(v1.2.4)*** : sélection enrichie dans *Paramètres → Apparence & OLED → Fond d'écran* avec **Nuit étoilée** (WebP 1080p noir pur `#000000`), **Voie lactée** (`bg_milky_way`) et **Galaxie & Nébuleuse** (WebP 1080p à contraste OLED élevé), décodés à la volée en `RGB_565` borné `1920×1080` et libérés immédiatement au changement de fond.
- **Optimisations mémoire & GPU *(v1.2.2)*** : suppression du FBO matériel permanent sur `ReadabilityVeilView`, pas de `RenderEffect` sur le fond en mode Noir OLED pur, décodage `RGB_565` borné à la résolution fenêtre pour *Aurora* et *Voie lactée*, bannières/icônes tierces bornées à la taille d'une tuile (`320×180` / `192×192`), libération des overlays/QR dès fermeture et gestion `onTrimMemory()` / `onStop()` (**52,8 Mo PSS stabilisé** et **33,1 Mo GPU**, −11 Mo GPU vs `v1.2.1` mesuré sur Philips Google TV TA5 Android 14).
- **Nouveaux Paramètres 2 colonnes adaptatifs *(v1.2.0 – v1.2.3)*** : interface unifiée en **5 catégories** (*Apparence & OLED*, *Diaporama & Photos*, *Sources & Tuiles*, *Audio & Ambiance*, *Général & Système*) avec **deux rendus adaptatifs selon le score GPU** — **Liquid Glass** sur TV fluides (GPU ≥ 5/9, flou continu y compris pendant les fondus du diaporama, interrupteurs animés en place 150 ms avec transition de couleur) et **Minimaliste OLED** (fond noir pur `#0B0B0D`, cartes plates `#1C1C1F`, focus blanc pur, zéro blur/ombre, mise à jour instantanée des interrupteurs), sélecteur *Auto / Liquid Glass / Minimaliste OLED*, voile de lisibilité réglable et navigation D-pad stricte (ouverture de sous-menus conservant la catégorie active, `DPAD_LEFT` et `Retour` ramenant à la ligne parente ou à la colonne gauche sans jamais modifier un interrupteur).
- **Interface épurée au D-pad *(v1.1.5)*** : vos applications favorites, vos entrées HDMI-CEC (consoles, box TV Canal+/Orange/Bbox/Freebox, Lecteur Blu-ray avec détection `loadCustomLabel` + normalisation `_`/`-` pour `playback_1` / `Playback 1` et vrais logos vectoriels officiels Blu-ray Disc et Canal+, barre de son) et un tiroir complet, sans recommandations ni contenu sponsorisé.
- **Démo Cinetic au premier vrai redémarrage & animation de démarrage native *(v1.1.0)*** : après installation ou mise à jour, la nouvelle démo produit Cinetic (28 s, 1080p 30 fps **HEVC 10 bits**, fond `#000000` pur) attend le premier vrai redémarrage à froid de la TV (`elapsedRealtime < 2 min`, écran d'accueil `CATEGORY_HOME`) pour se jouer en intégralité (non-interruptible au premier boot, avec fondu au noir fluide `250 ms + 700 ms` vers le launcher déjà prêt en arrière-plan ; rejouable et interruptible immédiatement depuis *Paramètres → Système*). En cas de hors-ligne ou de TV modeste (< 6/9), bascule transparente vers l'animation vectorielle `WelcomeOverlayView` refondue dans la même direction artistique Cinetic (`3,2 s` complet / `2,5 s` fallback, courbes `PathInterpolator` + ressort amorti, zéro halo, fondu GPU vers le launcher). Aux démarrages à froid suivants : `WelcomeOverlayView` fait tourner un pool de **20 phrases de démarrage** sans répétition immédiate ; sur retour Home : aucune animation (seuls les effets de neige sont réinitialisés). *(Flux TV 1080p 30 fps HEVC 10 bits : [demo-tv-30fps.mp4](https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4))*
- **Tableau de bord « Santé TV » & cache GPU anti-régression *(v1.1.2)*** : suivi en direct dans les Paramètres de la RAM libre/totale, des FPS / frame-time de l'interface, du score GPU et de l'état des protections OLED actives, avec persistance du score GPU valide (`> 0`) et du `GL_RENDERER` dans `SharedPreferences` (restauration immédiate au démarrage même si EGL renvoie `null`, aucun écrasement par `0`/`Inconnu`) et action **« Recalculer le score GPU »**.
- **Export / Import complet, recadrage 16:9, débruitage 4K & diaporama aléatoire *(v1.1.8)*** : portail web local (`NanoHTTPD`) pour recadrer interactivement vos photos en 16:9 (glisser-déposer tactile + zoom), réduire le bruit/grain avant l'upscaling 4K (débruitage chrominance YCbCr + filtre bilatéral préservant les contours + *coring* anti-bruit sur l'Unsharp Mask, intensité *Off / Léger / Moyen / Fort*), activer le **diaporama aléatoire** (mélange par cycle sans répétition immédiate, exporté en `.json`), importer des musiques ou cloner sa configuration inter-TV en un scan. Le serveur s'arrête dès que la fenêtre est fermée.
- **Recherche rapide dans le header** : **Modale de recherche sombre OLED** instantanée (filtrage en mémoire au D-pad/clavier sans rechargement d'icônes).
- **Deux éditions dédiées** : **TV Launcher** pour les TV LED/LCD et box Android TV, **OLED TV Launcher** avec protection anti-burn-in (pixel shift et veille noire) pour les dalles OLED.
- **Fonds d'écran, diaporama 4K et saisons *(Mode léger anti-overdraw v1.1.3)*** : fonds animés légers, photos importées en 4K, **mode hiver (guirlandes + flocons) activé par défaut** avec bascule automatique sur GPU modeste (score ≤ 4/9) : suppression des ombres/élévations/glows, des fonds semi-transparents et des couches hardware inutiles sur les tuiles (focus net ultra réactif), et **flocons réservés au fond pur / mode ambiant** (coupés lorsque les tuiles sont visibles, option activable dans les réglages — validé sur Philips 55POS901F/12 Android 8, 51 Mo PSS). Rendu complet conservé sur GPU ≥ 5/9.
- **Musique d'ambiance & Spotify TV** : **musiques locales activées par défaut** (hors-ligne, sans compte requis, avec gain interne indépendant du volume TV / eARC) ou mini-contrôleur Spotify TV intégré dans la barre supérieure, avec pause automatique en cas de conflit audio.
- **Mises à jour manuelles** : vérification et installation depuis *Paramètres → Système*, sans tâche de fond permanente.

> **Versionnement (`v1.0.0`)** : la `v1.0.0` (`versionCode = 39`) marque la première version majeure stable. Les anciennes versions `v1.x` à `v3.x` (`versionCode` ≤ 38) correspondent à l'**historique bêta / pré-1.0** de mise au point (conservées dans l'historique Git et les Releases, avec `versionCode` strictement croissant pour garantir la compatibilité OTA Android TV).

---

## Performances (RAM)

Mesuré sur une TV Android 14 / Google TV (2,7 Go de RAM, `TOTAL PSS` stabilisé au premier plan via `adb shell dumpsys meminfo`) :

| Écran d'accueil | RAM utilisée (`TOTAL PSS`) | Écart vs Google TV |
| :--- | :---: | :---: |
| **Google TV d'origine** | **149 Mo** | — |
| **OLED TV Launcher *(bêta pré-1.0 · v2.6)*** | **81 Mo** | **−68 Mo (−46 %)** |
| **OLED TV Launcher *(bêta pré-1.0 · v3.0.4 / base v1.0.0)*** | **~63 Mo** *(64 069 KB)* | **−86 Mo (−58 %)** |

> Mesure réelle sur la base `v3.0.4` *(bêta pré-1.0, conservée en `v1.0.0`)* avec fond d'écran actif : **62,6 Mo PSS** (`30,1 Mo` de Native Heap, `4,5 Mo` de Java Heap) grâce au chargement paresseux des bannières/icônes du tiroir (libérées à la fermeture), au plafonnement du diaporama en `1080p RGB_565` et à l'absence de tout service permanent en arrière-plan.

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
