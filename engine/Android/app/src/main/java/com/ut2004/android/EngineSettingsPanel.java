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
    static final int RESUME = 0, QUIT = 1;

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
        menu.section(text("Partie", "Match"));
        menu.button(text("Quitter le jeu…", "Quit the game…"), () ->
                menu.confirm(text("Quitter la partie et revenir au lanceur ?", "Leave the match and return to the launcher?"),
                        text("Quitter", "Quit"), () -> { result = QUIT; menu.dismiss(); }));
        menu.note(text("B ou Select + Start reprend la partie.", "B or Select + Start resumes the match."));
    }

    private void data() {
        menu.section(text("Emplacement du jeu", "Game location"));
        menu.path(root.getAbsolutePath());
        menu.note(text("Pour changer de fichiers ou de stockage, quittez le jeu : le lanceur (appui long sur l'icône → Réglages) propose la copie vers la mémoire interne ou la carte SD.",
                "To change game data or storage, quit the game: the launcher (long-press the icon → Settings) copies the game to internal memory or the SD card."));
    }
}
