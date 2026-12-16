# Unreal Tournament 2004 : APK Android natif (Odin 2)

Port Android **natif** de UT2004 (Unreal Engine 2.5, build 3369), construit directement depuis les sources du moteur
(`10-p/engine-ut2004`) : pas d'émulation, pas de Winlator, pas de proot. Toutes les dépendances sont
**copiées dans ce dossier** (`Deps/`), sans submodule git et sans téléchargement au build.

> **Il faut posséder UT2004** : l'application ne contient aucun fichier du jeu (cartes, textures, sons, paquets). Fournis les fichiers de ta propre installation (PC, DVD, GOG…).


APK prêt à installer : `dist/UT2004-Engine-1.4.1-arm64.apk` (arm64-v8a, package `com.ut2004.android`).

## Ce que fait l'application

- **Premier lancement, jeu absent** : un écran « Fichiers du jeu requis » propose de choisir le dossier du jeu
  (sélecteur Android, carte SD comprise) pour le **copier**, au choix dans la **mémoire interne** de l'appli (rapide) ou dans le dossier de l'appli sur la
  **carte micro SD** (sans autorisation spéciale), ou de jouer depuis le dossier
  sur place (accès à tous les fichiers).
- **Jeu présent** : le jeu se lance **tout seul** après 3 secondes ; un toucher, une touche ou un bouton de manette
  pendant ce délai ouvre les réglages à la place.
- **Réglages** (écran du lanceur, utilisable à la manette) : dossier du jeu, copie / nettoyage du stockage interne,
  sauvegarde des réglages vers le dossier d'origine, visée gyroscopique, rendu, stick tactile.
  Ils s'ouvrent aussi par **appui long sur l'icône → Réglages**, ou en quittant le jeu (Retour).
- Interface en français (anglais si l'appareil n'est pas en français).

## Fichiers du jeu attendus

le dossier UT2004 de ton installation (PC, DVD, GOG…) : celui qui contient `System`, `Maps`, `Textures`….

Emplacements reconnus sans autorisation spéciale : dossier choisi dans le sélecteur (copié en interne) ou
`ROMS/PC/<jeu>` d'un volume (SD comprise, avec « Accès à tous les fichiers ») ou `Android/data/com.ut2004.android/files/UT2004`. `/sdcard/UT2004` ou une carte SD demandent « Accès à tous les fichiers ».

## Compiler

Prérequis : Android Studio (JDK), SDK Android 36, NDK 27.2.12479018, CMake 3.31.6 (tous via le SDK Manager).

```powershell
./build-apk.ps1              # arm64-v8a, signé avec ..\ut2004-engine-signing\signing.properties si présent
./build-apk.ps1 -Abis arm64-v8a,armeabi-v7a,x86_64
```

Sans la clé de signature, l'APK est signé avec la clé de debug. Sous Windows le build natif va dans `C:/ue/ut2004`
(limite de longueur des chemins de Ninja) ; `-PnativeBuildDir=<dossier>` le change.

## Écarts avec le dépôt `engine-ut2004`

- `Deps/` : SDL2 (release-2.32.x), GL4ES (`10-p/gl4es`, branche `ufront`), OpenAL Soft (`10-p/openal-soft-web`,
  branche `ufront/web`), etcpak, astc-encoder, metoolkit-karma-decomp (sources + en-têtes seulement) :
  copiés tels quels, build en `FETCHCONTENT_FULLY_DISCONNECTED`.
- `Android/app/build.gradle` : dépendances locales, arm64-v8a par défaut, NDK 27, CMake 3.31.6, Gradle 9.8.1,
  dossier de build court sous Windows.
- `MainActivity.java` : lancement automatique, écran des fichiers manquants, textes français ; raccourci « Réglages »
  (`res/xml/shortcuts.xml`).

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

Ce qui est de nous : `engine/Android/` (lanceur, menu en jeu, icône, Gradle), `engine/build-apk.ps1` et les adaptations de
`Android/app/build.gradle` (dépendances locales, arm64, NDK 27).

**Droits.** Le code du moteur UT2004 appartient à Epic Games, qui en garde tous les droits ; il est repris ici tel que
publié dans `10-p/engine-ut2004`. Ce dépôt n'est pas affilié à Epic Games, et aucun fichier du jeu (cartes, textures,
sons, paquets `.u`) n'y est inclus : il faut posséder UT2004.

