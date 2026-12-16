# Unreal Tournament 2004 : APK Android natif (Odin 2)

Port Android **natif** de UT2004 (Unreal Engine 2.5, build 3369), construit directement depuis les sources du moteur
([10-p/engine-ut2004](https://github.com/10-p/engine-ut2004)) : pas d'émulation, pas de Winlator, pas de proot. Toutes
les dépendances sont **copiées dans ce dossier** (`Deps/`), sans submodule git et sans téléchargement au build.

> **Il faut posséder UT2004** : l'application ne contient aucun fichier du jeu (cartes, textures, sons, paquets). Fournis
> les fichiers de ta propre installation (PC, DVD, GOG…).

APK : [Releases](../../releases) du dépôt (`UT2004-<numéro de build>.apk`, arm64-v8a, package `com.ut2004.android`). Le
numéro de build est la version (versionCode et versionName).

## Ce que fait l'application

- **Premier lancement, jeu absent** : un écran « Fichiers du jeu requis » propose de choisir le dossier du jeu (sélecteur
  Android, carte SD comprise) pour le **copier**, au choix dans la **mémoire interne** de l'appli (rapide) ou dans le
  dossier de l'appli sur la **carte micro SD** (sans autorisation spéciale), ou de jouer depuis le dossier sur place.
- **Jeu présent** : le jeu se lance **tout seul** après 3 secondes ; un toucher, une touche ou un bouton de manette
  pendant ce délai ouvre les réglages du lanceur à la place.
- **Menu en jeu** : **Select + Start** à la manette, ou le **rouage** en haut à droite au toucher. Onglets Affichage
  (compteur de FPS), Commandes (stick tactile), Confort (gyroscope), Jeu (langue, quitter), Fichiers. Le jeu est en pause
  tant que le menu est ouvert ; les choix s'appliquent à la fermeture.
- **Boutons tactiles** : ils se cachent dès qu'une manette est utilisée (bouton, stick, gâchette) et reviennent au premier
  toucher de l'écran.
- **Langue du jeu** : les langues proposées sont celles dont le dossier du jeu a les textes (`System/*.frt`, `*.det`…) ;
  **Automatique** suit la langue d'Android, l'anglais si le jeu ne l'a pas. Le choix se fait dans le lanceur ou dans le
  menu en jeu (qui relance le jeu pour l'appliquer) ; le moteur reçoit `-ini:System:[Engine.Engine]:Language=<code>`.
- **Compteur de FPS** : petite plaque noire transparente, texte blanc, avec les images réellement dessinées par le moteur
  par seconde. On le déplace au doigt ; sa place et son état (activé ou non) sont gardés pour les lancements suivants.
- Interface en français (anglais si l'appareil n'est pas en français). Raccourci d'icône : **Réglages**.

## Fichiers du jeu attendus

Le dossier UT2004 de ton installation : celui qui contient `System`, `Maps`, `Textures`…

Emplacements reconnus sans autorisation spéciale : le dossier choisi dans le sélecteur (copié), ou
`Android/data/com.ut2004.android/files/UT2004` (mémoire interne ou carte SD). `/sdcard/UT2004`, `<volume>/UT2004` et
`<volume>/ROMS/PC/UT2004` demandent « Accès à tous les fichiers ».

## Compiler

Prérequis : Android Studio (JDK), SDK Android 36, NDK 27.2.12479018, CMake 3.31.6 (tous via le SDK Manager).

```powershell
./build-apk.ps1 -Build 27 -Signing C:\cles\signing.properties   # dist/UT2004-27.apk
./build-apk.ps1 -Abis arm64-v8a,armeabi-v7a,x86_64
```

`signing.properties` contient `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. Sans `-Signing`, l'APK est signé
avec la clé de debug. Sous Windows le build natif va dans `C:/ue/ut2004` (limite de longueur des chemins de Ninja) ;
`-PnativeBuildDir=<dossier>` le change. Le CI (`.github/workflows/release.yml`) fait le même build à chaque push qui
touche `engine/`, avec le numéro de run comme version.

## Provenance des sources

Rien n'est écrit de zéro dans `engine/` : ce sont des copies de dépôts publics, sans submodule.

| Dossier | Origine | Version |
|---|---|---|
| `engine/` (`Source/`, `Engine/`, `Thirdparty/`, `cmake/`…) | [10-p/engine-ut2004](https://github.com/10-p/engine-ut2004) : port d'UT2004 (Unreal Engine 2.5) au-dessus du code source d'Epic Games | branche `main` |
| `engine/Deps/SDL2` | [libsdl-org/SDL](https://github.com/libsdl-org/SDL) | branche `release-2.32.x` |
| `engine/Deps/gl4es` | [10-p/gl4es](https://github.com/10-p/gl4es) (fork de ptitSeb/gl4es) | branche `ufront` |
| `engine/Deps/openal-soft` | [10-p/openal-soft-web](https://github.com/10-p/openal-soft-web) (fork de kcat/openal-soft) | branche `ufront/web` |
| `engine/Deps/metoolkit-karma-decomp` | [10-p/metoolkit-karma-decomp](https://github.com/10-p/metoolkit-karma-decomp) : physique Karma (sources et en-têtes seulement) | branche `main` |
| `engine/Deps/etcpak` | [wolfpld/etcpak](https://github.com/wolfpld/etcpak) | `3d716e1` |
| `engine/Deps/astc-encoder` | [ARM-software/astc-encoder](https://github.com/ARM-software/astc-encoder) | `baff485` |

Ce qui est de nous : `engine/Android/` (lanceur, menu en jeu, compteur de FPS, langue, icône, Gradle),
`engine/build-apk.ps1`, les adaptations de `Android/app/build.gradle` (dépendances locales, arm64, NDK 27) et le compteur
d'images de `Source/SDL2Drv/Src/SDL2Viewport.cpp`.

**Droits.** Le code du moteur UT2004 appartient à Epic Games, qui en garde tous les droits ; il est repris ici tel que
publié dans `10-p/engine-ut2004`. Ce dépôt n'est pas affilié à Epic Games, et aucun fichier du jeu (cartes, textures,
sons, paquets `.u`) n'y est inclus : il faut posséder UT2004.
