# GEMINI.md — Règles d'architecture & de performance (`OLED TV Launcher`)

Ce document verrouille la philosophie technique d'**OLED TV Launcher** pour toutes les évolutions présentes et futures. Toute contribution ou nouvelle fonctionnalité doit respecter strictement ces contraintes.

---

## 1. Objectif premier : ultra-légèreté & fluidité universelle

- **Cible** : Android TV / Google TV de l'entrée de gamme (box peu puissantes, clés HDMI, anciennes TV qui rament) jusqu'aux dalles OLED haut de gamme.
- **Zéro télémétrie, zéro bloat** : aucun SDK d'analytics, aucun tracker, aucune publicité, aucun compte cloud requis.
- **Stack minimale** : Kotlin + XML / ViewBinding natif uniquement. **Pas de Jetpack Compose**, pas de Lottie, pas de librairies UI lourdes, pas de WebView embarquée.
- **Taille & RAM** : conserver un APK léger (~1,5–2 Mo) et une empreinte mémoire réduite.

## 2. Zéro service en arrière-plan permanent

- **Interdit** : aucun `Service` Android permanent, aucun `WorkManager` périodique, aucun `AlarmManager`, aucun daemon réseau actif en continu.
- **Exécution strictement à la demande** :
  - **Mini serveur HTTP local (`LocalUploadServer` / NanoHTTPD)** : démarré **uniquement** lorsque la modale QR *« Importer / Configurer depuis le téléphone »* est affichée, et arrêté **immédiatement** à sa fermeture (`onStop`, `onDestroy`, retour arrière).
  - **Vérificateur OTA (`OtaUpdater`)** : interroge `version.json` sur GitHub Releases **uniquement** lorsque l'utilisateur clique manuellement dans *Réglages → Système*.
  - **Géocodage météo (`WeatherGeocoder`)** : appelé uniquement lors d'une recherche manuelle de ville.
  - **Météo (`WeatherController`)** : cache local agressif (`SharedPreferences` — frais 45 min, utilisable 12 h, backoff erreur 3 min, timeout 8 s), jamais de polling continu en arrière-plan.
- **Pause immédiate** : tout timer d'affichage (`OledProtectionController`, `SeasonalOverlayView`, `SlideshowController`, `AmbientMusicController`) s'arrête dès `onPause` / `onStop`.

## 3. Animations & effets optionnels (GPU / Canvas uniquement)

- **Propriétés composite-only uniquement** : `translationX/Y`, `scaleX/Y`, `rotation`, `alpha`. Aucun relayout par frame, aucun `BlurEffect` coûteux sur des vues animées.
- **Rendu `Canvas` sans allocation** : les effets saisonniers et météo (`SeasonalEffects.kt`) pré-allouent tous leurs tableaux, `Paint`, `Path` et sprites ; **zéro allocation dans `update()` / `draw()`**.
- **Désactivation en un clic** : le **Mode Performance (sans effets)** coupe instantanément tous les effets saisonniers/météo, la respiration du fond et les micro-animations non essentielles.
- **Protection OLED optionnelle** : le pixel shift Lissajous et la veille anti-burn-in sont pilotés par un toggle *« Protection OLED »* (activé par défaut sur `personal`, désactivé par défaut sur `universal` et `noa` pour ne pas pénaliser une TV LED classique — lorsque désactivé, la boucle de tick ne tourne pas).

## 4. Exclusions définitives (Anti-bloat)

Les fonctionnalités suivantes sont **volontairement exclues** et ne doivent jamais être ajoutées :
- ❌ Bandeaux de recommandations (**Watch Next**, `PreviewPrograms`, suggestions de contenus).
- ❌ Publicités, contenus sponsorisés ou flux d'actualités.
- ❌ Widgets lourds ou dynamiques en temps réel sur l'accueil.
- ❌ Raccourcis « intelligents » / prédictifs collectant l'historique d'utilisation.

## 5. Conventions de développement & vérification

- **Navigation 100 % D-pad** : chaque écran, modale et étape d'onboarding doit être entièrement navigable à la télécommande (D-pad, OK, Retour) avec un focus visible et sans impasse.
- **Logique pure testable** : isoler les calculs, parseurs et sérialiseurs dans des objets purs (`*Math`, `*Parser`, `*Serializer`, `*Resolver`) couverts par des tests unitaires JUnit (`./gradlew test`).
- **Variantes Gradle (`edition`)** :
  - `universal` (`com.oledtv.launcher.universal`) : APK universel avec assistant de premier démarrage (Onboarding 3 étapes) et rôle `HOME`.
  - `personal` (`com.oledtv.launcher`) : profil perso OLED (4 ports HDMI, protection OLED ON par défaut).
  - `noa` (`com.noatv.launcher`) : profil TV Launcher dédié (3 ports HDMI, rôle `HOME`).
- **Règle avant livraison** : toute modification doit compiler en `release` (avec R8/minify actif) et passer 100 % des tests unitaires.
