package com.ut2004.android;

import android.app.Activity;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import java.io.File;
import java.util.Locale;

/**
 * The in-game settings of the native engine, in the Unreal Tournament theme: touch move stick, gyro aiming and the
 * game folder. Select + Start opens it with a pad, the gear with the touch controls. The values are the launcher's:
 * same preferences file and keys ({@link MainActivity}), applied to the running game when the menu closes.
 */
final class EngineSettingsPanel extends ContextWrapper {
    /** Results GameActivity handles when the menu closes. */
    static final int RESUME = 0, QUIT = 1, RESTART = 2, FILES = 3;

    private final boolean french;
    private final GameSettingsMenu menu;
    private final File root;
    private final SharedPreferences prefs;
    private int result = RESUME;

    static GameSettingsMenu open(Activity activity, File root, GameSettingsMenu.Result completed) {
        return new EngineSettingsPanel(activity, root, completed).menu;
    }

    private String text(String fr, String en) { return french ? fr : en; }

    @SuppressWarnings("deprecation")
    private EngineSettingsPanel(final Activity activity, File root, final GameSettingsMenu.Result completed) {
        super(activity);
        this.root = root;
        french = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        prefs = getSharedPreferences(MainActivity.PREFS, MODE_MULTI_PROCESS);
        menu = new GameSettingsMenu(activity, true, R.drawable.menu_logo_ut2004, french);
        menu.setOnDismissListener(d -> { if (!activity.isFinishing()) completed.complete(result); });
        menu.page(text("Affichage", "Display"), this::display);
        menu.page(text("Commandes", "Controls"), this::controls);
        menu.page(text("Confort", "Comfort"), this::comfort);
        menu.page(text("Jeu", "Game"), this::game);
        menu.page(text("Fichiers", "Game data"), this::data);
        menu.show("UNREAL TOURNAMENT 2004", text("RÉGLAGES ANDROID  /  UT2004", "ANDROID SETTINGS  /  UT2004"), -1);
    }

    private static String[] range(float from, float step, int count, String unit) {
        String[] values = new String[count];
        for (int i = 0; i < count; i++) values[i] = String.format(Locale.US, step < 1f ? "%.1f%s" : "%.0f%s", from + i * step, unit);
        return values;
    }

    private void display() {
        menu.section(text("Préréglage de performances", "Performance preset"));
        menu.choice(text("Préréglage", "Preset"), new String[]{text("Personnalisé", "Custom"), text("Qualité", "Quality"),
                        text("Équilibré", "Balanced"), text("Économe", "Light")}, detectPreset(), 0, index -> {
                    applyPreset(index);
                    if (index > 0) menu.refresh();   // the other rows show what the preset set
                });
        menu.note(text("Règle d'un coup la résolution, les textures, le filtrage et les effets (halos, ombres, impacts, météo). "
                        + "Qualité : tout au maximum. Équilibré : 75 %, textures hautes, filtrage 4x, sans ombres projetées. "
                        + "Économe : 66 %, textures normales, sans filtrage ni effets. Prend effet au prochain lancement ; "
                        + "chaque réglage reste modifiable ensuite dans le menu du jeu (Paramètres > Affichage).",
                "Sets resolution, textures, filtering and effects (coronas, shadows, decals, weather) at once. "
                        + "Quality: everything at maximum. Balanced: 75%, high textures, 4x filtering, no projected shadows. "
                        + "Light: 66%, normal textures, no filtering or effects. Takes effect at the next start; "
                        + "each setting can still be changed afterwards in the game's menu (Settings > Display)."));
        menu.section(text("Résolution", "Resolution"));
        final int[] percents = {100, 85, 75, 66, 50};
        int current = prefs.getInt(GameActivity.PREF_RENDER_SCALE, 100), at = 0;
        for (int i = 0; i < percents.length; i++) if (percents[i] == current) at = i;
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        ((android.view.WindowManager) getSystemService(android.content.Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
        String[] names = new String[percents.length];
        for (int i = 0; i < percents.length; i++)
            names[i] = percents[i] + " %  (" + (dm.widthPixels * percents[i] / 100) + "×" + (dm.heightPixels * percents[i] / 100) + ")";
        menu.choice(text("Résolution du jeu", "Game resolution"), names, at, 0,
                index -> prefs.edit().putInt(GameActivity.PREF_RENDER_SCALE, percents[index]).commit());
        String[] methods = {text("Étirement Android", "Android stretch"), text("Bicubique", "Bicubic"),
                text("Bicubique + netteté", "Bicubic + sharpening")};
        menu.choice(text("Mise à l'échelle", "Upscaling"), methods, prefs.getInt(GameActivity.PREF_UPSCALE, 0), 0,
                index -> prefs.edit().putInt(GameActivity.PREF_UPSCALE, index).commit());
        menu.note(text("Comment l'image réduite est agrandie : Android l'étire simplement (rapide), ou le jeu l'agrandit avec un filtre bicubique, "
                        + "avec ou sans renforcement de netteté (proche de FSR 1 ; ce n'est pas le FSR d'AMD lui-même). Sans effet à 100 %.",
                "How the reduced picture is enlarged: Android just stretches it (fast), or the game enlarges it with a bicubic filter, "
                        + "with or without sharpening (close to FSR 1; it is not AMD's FSR itself). No effect at 100%."));
        menu.note(text("Le jeu dessine moins de pixels et Android étire l'image sur l'écran : plus fluide sur une console faible, un peu moins net. "
                        + "Prend effet au prochain lancement du jeu.",
                "The game draws fewer pixels and Android stretches the picture to the screen: smoother on a weak console, a little less sharp. "
                        + "Takes effect the next time the game starts."));
        menu.section(text("Performances", "Performance"));
        final int[] caps = {0, 30, 45, 60, 90};
        int capNow = prefs.getInt(GameActivity.PREF_FPS_CAP, 0), capAt = 0;
        for (int i = 0; i < caps.length; i++) if (caps[i] == capNow) capAt = i;
        String[] capNames = {text("Sans limite", "Unlimited"), "30 FPS", "45 FPS", "60 FPS", "90 FPS"};
        menu.choice(text("Limiter les images par seconde", "Frame rate limit"), capNames, capAt, 0,
                index -> prefs.edit().putInt(GameActivity.PREF_FPS_CAP, caps[index]).commit());
        menu.choice(text("Performances soutenues", "Sustained performance"), new String[]{text("Non", "No"), text("Oui", "Yes")},
                prefs.getBoolean(GameActivity.PREF_SUSTAINED, false) ? 1 : 0, 0,
                index -> prefs.edit().putBoolean(GameActivity.PREF_SUSTAINED, index == 1).apply());
        menu.note(text("Limiter les FPS fait moins chauffer la console et ménage la batterie (30 ou 45 suffisent souvent). "
                        + "« Performances soutenues » demande à Android une fréquence stable au lieu de pics suivis de ralentissements : "
                        + "à essayer si le jeu saccade quand la console chauffe. Prend effet au prochain lancement.",
                "Limiting the FPS keeps the console cooler and saves battery (30 or 45 are often enough). "
                        + "Sustained performance asks Android for a steady clock instead of peaks followed by slowdowns: "
                        + "try it if the game stutters when the console gets hot. Takes effect at the next start."));
        boolean on = prefs.getBoolean(FpsOverlay.PREF_ENABLED, false);
        menu.choice(text("Afficher les FPS", "Show FPS"), new String[]{text("Non", "No"), text("Oui", "Yes")},
                on ? 1 : 0, 0, index -> prefs.edit().putBoolean(FpsOverlay.PREF_ENABLED, index == 1).apply());
        menu.button(text("Remettre le compteur à sa place d'origine", "Put the counter back in its place"),
                () -> FpsOverlay.resetPlace(prefs));
        menu.note(text("Petit compteur transparent (fond noir, texte blanc) : les images réellement dessinées par le moteur, par seconde. "
                        + "Faites-le glisser au doigt pour le placer où vous voulez ; sa place et son état sont gardés pour les prochains lancements.",
                "A small translucent counter (black plate, white text): the frames the engine really draws per second. "
                        + "Drag it with a finger to place it anywhere; its place and state are kept for the next starts."));
    }

    private static final int[] PRESET_SCALE = {100, 75, 66};
    private static final String[] PRESET_TEX = {"UltraHigh", "High", "Normal"}, PRESET_ANISO = {"16.0", "4.0", "1.0"},
            PRESET_DECALS = {"True", "True", "False"}, PRESET_CORONAS = {"True", "True", "False"},
            PRESET_SHADOWS = {"True", "False", "False"}, PRESET_WEATHER = {"True", "True", "False"};

    private boolean same(GameSettings.Setting setting, String wanted) {
        String now = GameSettings.current(prefs, root, setting);
        if (now.equalsIgnoreCase(wanted)) return true;
        try { return Math.abs(Double.parseDouble(now) - Double.parseDouble(wanted)) < 0.01; } catch (NumberFormatException e) { return false; }
    }

    /** The preset the settings now match (1 Quality, 2 Balanced, 3 Light), else 0: custom. */
    private int detectPreset() {
        int scale = prefs.getInt(GameActivity.PREF_RENDER_SCALE, 100);
        for (int k = 0; k < PRESET_SCALE.length; k++)
            if (scale == PRESET_SCALE[k] && same(GameSettings.TEXTURES, PRESET_TEX[k]) && same(GameSettings.ANISOTROPY, PRESET_ANISO[k])
                    && same(GameSettings.DECALS, PRESET_DECALS[k]) && same(GameSettings.CORONAS, PRESET_CORONAS[k])
                    && same(GameSettings.PROJECTORS, PRESET_SHADOWS[k]) && same(GameSettings.WEATHER, PRESET_WEATHER[k]))
                return k + 1;
        return 0;
    }

    /** 1 Quality, 2 Balanced, 3 Light: resolution (this panel) and the game's own display settings (kept for the next starts). */
    private void applyPreset(int index) {
        if (index < 1) return;
        int k = index - 1;
        prefs.edit().putInt(GameActivity.PREF_RENDER_SCALE, PRESET_SCALE[k]).commit();
        GameSettings.keep(prefs, GameSettings.TEXTURES, PRESET_TEX[k]);
        GameSettings.keep(prefs, GameSettings.ANISOTROPY, PRESET_ANISO[k]);
        GameSettings.keep(prefs, GameSettings.DECALS, PRESET_DECALS[k]);
        GameSettings.keep(prefs, GameSettings.CORONAS, PRESET_CORONAS[k]);
        GameSettings.keep(prefs, GameSettings.PROJECTORS, PRESET_SHADOWS[k]);
        GameSettings.keep(prefs, GameSettings.WEATHER, PRESET_WEATHER[k]);
    }

    private void controls() {
        float full = GameActivity.moveFullTilt(prefs.getFloat(MainActivity.PREF_MOVE_FULL_TILT, GameActivity.MOVE_FULL_TILT_DP));
        float dead = GameActivity.moveDeadZone(prefs.getFloat(MainActivity.PREF_MOVE_DEAD_ZONE, GameActivity.MOVE_DEAD_ZONE_DP), full);
        menu.section(text("Stick de déplacement tactile", "Touch move stick"));
        int fullSteps = Math.round((GameActivity.MOVE_FULL_TILT_MAX_DP - GameActivity.MOVE_FULL_TILT_MIN_DP) / 2f);
        menu.slider(text("Vitesse maximale pour un glissé de", "Full speed at a drag of"), fullSteps,
                Math.round((full - GameActivity.MOVE_FULL_TILT_MIN_DP) / 2f),
                Math.round((GameActivity.MOVE_FULL_TILT_DP - GameActivity.MOVE_FULL_TILT_MIN_DP) / 2f),
                range(GameActivity.MOVE_FULL_TILT_MIN_DP, 2f, fullSteps + 1, " dp"), value ->
                        prefs.edit().putFloat(MainActivity.PREF_MOVE_FULL_TILT, GameActivity.MOVE_FULL_TILT_MIN_DP + value * 2f).apply());
        int deadSteps = Math.round(GameActivity.MOVE_DEAD_ZONE_MAX_DP * 2f);
        menu.slider(text("Zone morte", "Dead zone"), deadSteps, Math.round(dead * 2f),
                Math.round(GameActivity.MOVE_DEAD_ZONE_DP * 2f), range(0f, 0.5f, deadSteps + 1, " dp"), value ->
                        prefs.edit().putFloat(MainActivity.PREF_MOVE_DEAD_ZONE, value / 2f).apply());
        menu.note(text("Les boutons tactiles se cachent dès qu'une manette est utilisée et reviennent au premier toucher de l'écran. "
                        + "Select + Start ouvre ce menu à la manette ; le rouage, en haut à droite, au toucher.",
                "The touch controls hide as soon as a controller is used and come back at the first touch of the screen. "
                        + "Select + Start opens this menu with a controller; the gear at the top right does it by touch."));
    }

    private void comfort() {
        boolean on = prefs.getBoolean(MainActivity.PREF_GYRO_AIM, false);
        menu.section(text("Gyroscope", "Gyroscope"));
        menu.choice(text("Visée au gyroscope", "Gyro aiming"), new String[]{text("Désactivée", "Off"), text("Activée", "On")},
                on ? 1 : 0, 0, index -> prefs.edit().putBoolean(MainActivity.PREF_GYRO_AIM, index == 1).apply());
        int steps = Math.round((GyroAim.SCALE_MAX - GyroAim.SCALE_MIN) / 0.1f);
        menu.slider(text("Sensibilité horizontale", "Horizontal sensitivity"), steps,
                scaleIndex(prefs.getFloat(MainActivity.PREF_GYRO_YAW, GyroAim.SCALE_DEFAULT)), scaleIndex(GyroAim.SCALE_DEFAULT),
                range(GyroAim.SCALE_MIN, 0.1f, steps + 1, ""), value ->
                        prefs.edit().putFloat(MainActivity.PREF_GYRO_YAW, GyroAim.SCALE_MIN + value * 0.1f).apply());
        menu.slider(text("Sensibilité verticale", "Vertical sensitivity"), steps,
                scaleIndex(prefs.getFloat(MainActivity.PREF_GYRO_PITCH, GyroAim.SCALE_DEFAULT)), scaleIndex(GyroAim.SCALE_DEFAULT),
                range(GyroAim.SCALE_MIN, 0.1f, steps + 1, ""), value ->
                        prefs.edit().putFloat(MainActivity.PREF_GYRO_PITCH, GyroAim.SCALE_MIN + value * 0.1f).apply());
        menu.note(text("Bougez la console pour affiner la visée : degrés de vue par degré de rotation de l'appareil.",
                "Move the console to fine-tune your aim: view degrees per degree the device turns."));
    }

    private static int scaleIndex(float v) {
        return Math.round((GyroAim.scale(v) - GyroAim.SCALE_MIN) / 0.1f);
    }

    private void game() {
        menu.section(text("Menu du jeu", "Game menu"));
        final boolean console = prefs.getBoolean(ConsoleMenu.PREF_ENABLED, false);
        menu.button(console ? text("Passer au menu officiel", "Switch to the official menu")
                : text("Passer au menu console", "Switch to the console menu"), () -> {
            prefs.edit().putBoolean(ConsoleMenu.PREF_ENABLED, !console).apply();
            menu.refresh();
        });
        menu.note(text("Menu officiel : celui d'UT2004, fait pour la souris (le curseur se déplace avec le stick). "
                        + "Menu console : grandes entrées, croix et boutons A/B ou toucher, sans curseur ; il prend la place du menu officiel "
                        + "à chaque fois que celui-ci s'ouvre (Start en partie, ou au démarrage).",
                "Official menu: UT2004's own, made for a mouse (the cursor moves with the stick). "
                        + "Console menu: big entries, D-pad and A/B buttons or touch, no cursor; it takes the place of the official menu "
                        + "each time that one opens (Start during a match, or at launch)."));
        menu.choice(text("Intro du jeu au démarrage", "Game intro at start"),
                new String[]{text("Passer", "Skip"), text("Jouer", "Play")},
                prefs.getBoolean(GameActivity.PREF_SKIP_INTRO, true) ? 0 : 1, 0,
                index -> prefs.edit().putBoolean(GameActivity.PREF_SKIP_INTRO, index == 0).apply());
        menu.note(text("Le logo Nvidia et le film d'intro rallongent le démarrage. Prend effet au prochain lancement.",
                "The Nvidia logo and the intro film lengthen the start. Applies at the next launch."));
        menu.section(text("Langue du jeu", "Game language"));
        final java.util.List<String> codes = GameLanguage.available(root);
        final String[] names = new String[codes.size() + 1];
        names[0] = text("Automatique (langue de l'appareil)", "Automatic (device language)");
        for (int i = 0; i < codes.size(); i++) names[i + 1] = GameLanguage.name(codes.get(i));
        String saved = prefs.getString(GameLanguage.PREF_LANGUAGE, null);
        int current = saved == null ? 0 : codes.indexOf(saved) + 1;
        menu.choice(text("Langue", "Language"), names, Math.max(0, current), 0, index -> {
            if (index == 0) prefs.edit().remove(GameLanguage.PREF_LANGUAGE).apply();
            else prefs.edit().putString(GameLanguage.PREF_LANGUAGE, codes.get(index - 1)).apply();
        });
        menu.note(text("Les langues proposées sont celles dont le dossier du jeu a les textes. Automatique suit la langue d'Android. Le changement prend effet au redémarrage du jeu.",
                "The languages offered are the ones the game folder has texts for. Automatic follows Android's language. A change applies when the game restarts."));
        menu.button(text("Appliquer et relancer le jeu…", "Apply and restart the game…"), () ->
                menu.confirm(text("Quitter la partie et relancer le jeu avec cette langue ?", "Leave the match and restart the game with this language?"),
                        text("Relancer", "Restart"), () -> { result = RESTART; menu.dismiss(); }));
        menu.section(text("Partie", "Match"));
        menu.button(text("Quitter le jeu…", "Quit the game…"), () ->
                menu.confirm(text("Quitter la partie et revenir au lanceur ?", "Leave the match and return to the launcher?"),
                        text("Quitter", "Quit"), () -> { result = QUIT; menu.dismiss(); }));
        menu.note(text("B ou Select + Start reprend la partie.", "B or Select + Start resumes the match."));
    }

    private void data() {
        menu.section(text("Emplacement du jeu", "Game location"));
        menu.path(root.getAbsolutePath());
        menu.button(text("Gérer les fichiers du jeu…", "Manage the game files…"), () ->
                menu.confirm(text("Quitter la partie et ouvrir la gestion des fichiers du jeu ? Les fichiers actuels sont conservés.",
                        "Leave the match and open the game files manager? The current files are kept."),
                        text("Continuer", "Continue"), () -> { result = FILES; menu.dismiss(); }));
        menu.note(text("Choisir un autre dossier, copier le jeu dans la mémoire interne ou sur la carte SD. Cet écran n'apparaît plus au lancement une fois le jeu trouvé : il s'ouvre d'ici, ou par appui long sur l'icône → Réglages.",
                "Choose another folder, copy the game to internal memory or the SD card. That screen no longer appears at launch once the game is found: it opens from here, or by long-pressing the icon → Settings."));
    }
}
