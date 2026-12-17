package com.ut2004.android;

import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The game options the console menu offers: where each one lives in the game's inis, what it is set to now, and how a
 * change reaches the game. A change is applied to the running game with the engine's {@code set} command and kept in
 * the launcher's preferences; every start hands the kept ones back to the engine as {@code -ini:} overrides, so they
 * hold whether or not the engine wrote its own ini. The current value is the kept one, else the ini's, else the default.
 */
final class GameSettings {
    private static final String PREF_KEPT = "iniOverrides";

    /** One option: its inis keys (one or several, all set to the same value), its values and their names. */
    static final class Setting {
        final String fr, en;
        final String file;        // System (UT2004.ini) or User (User.ini)
        final String section;
        final String[] keys;
        final String liveTarget;  // the {@code set} target for the running game, or null: next map or next start
        final String[] values;
        final String[] namesFr, namesEn;
        final String def;
        final boolean numeric;

        Setting(String fr, String en, String file, String section, String key, String liveTarget, String def,
                String[] values, String[] namesFr, String[] namesEn, boolean numeric) {
            this(fr, en, file, section, new String[]{key}, liveTarget, def, values, namesFr, namesEn, numeric);
        }

        Setting(String fr, String en, String file, String section, String[] keys, String liveTarget, String def,
                String[] values, String[] namesFr, String[] namesEn, boolean numeric) {
            this.fr = fr; this.en = en; this.file = file; this.section = section; this.keys = keys;
            this.liveTarget = liveTarget; this.def = def; this.values = values;
            this.namesFr = namesFr; this.namesEn = namesEn; this.numeric = numeric;
        }
    }

    // ---- value lists ----------------------------------------------------------------------------

    private static String[] range(double from, double to, double step, String fmt) {
        List<String> out = new ArrayList<String>();
        for (double v = from; v <= to + 1e-9; v += step) out.add(String.format(Locale.US, fmt, v));
        return out.toArray(new String[0]);
    }

    private static String[] percents(String[] values) {
        String[] out = new String[values.length];
        for (int i = 0; i < out.length; i++) out[i] = Math.round(Float.parseFloat(values[i]) * 100f) + " %";
        return out;
    }

    private static final String[] FRACTIONS = range(0, 1, 0.1, "%.1f");
    private static final String[] PERCENT_NAMES = percents(FRACTIONS);
    private static final String[] ON_OFF = {"True", "False"};
    private static final String[] YES_NO_FR = {"Oui", "Non"}, YES_NO_EN = {"Yes", "No"};
    private static final String[] NO_YES_FR = {"Non", "Oui"}, NO_YES_EN = {"No", "Yes"};
    private static final String[] ON_OFF_FR = {"Activé", "Désactivé"}, ON_OFF_EN = {"On", "Off"};

    private static final String AUDIO = "ALAudio.ALAudioSubsystem", AUDIO_LIVE = "ini:Engine.Engine.AudioDevice";
    private static final String VIEW = "SDL2Drv.SDL2Client", VIEW_LIVE = "ini:Engine.Engine.ViewportManager";
    private static final String RENDER = "GL4ESDrv.GL4ESRenderDevice", RENDER_LIVE = "ini:Engine.Engine.RenderDevice";

    static final Setting MUSIC = new Setting("Volume de la musique", "Music volume", "System", AUDIO, "MusicVolume",
            AUDIO_LIVE, "0.1", FRACTIONS, PERCENT_NAMES, PERCENT_NAMES, true);
    static final Setting SOUND = new Setting("Volume des effets", "Effects volume", "System", AUDIO, "SoundVolume",
            AUDIO_LIVE, "0.3", FRACTIONS, PERCENT_NAMES, PERCENT_NAMES, true);
    static final Setting AMBIENT = new Setting("Volume d'ambiance", "Ambient volume", "System", AUDIO, "AmbientVolume",
            AUDIO_LIVE, "0.5", FRACTIONS, PERCENT_NAMES, PERCENT_NAMES, true);
    static final Setting ANNOUNCER = new Setting("Volume de l'annonceur", "Announcer volume", "User",
            "Engine.PlayerController", "AnnouncerVolume", "Engine.PlayerController", "4",
            new String[]{"0", "1", "2", "3", "4"}, new String[]{"0", "1", "2", "3", "4"},
            new String[]{"0", "1", "2", "3", "4"}, true);

    static final Setting BRIGHTNESS = new Setting("Luminosité", "Brightness", "System", VIEW, "Brightness", VIEW_LIVE,
            "0.8", range(0.1, 1.0, 0.1, "%.1f"), percents(range(0.1, 1.0, 0.1, "%.1f")),
            percents(range(0.1, 1.0, 0.1, "%.1f")), true);
    static final Setting TEXTURES = new Setting("Qualité des textures", "Texture quality", "System", VIEW,
            new String[]{"TextureDetailInterface", "TextureDetailTerrain", "TextureDetailWeaponSkin",
                "TextureDetailPlayerSkin", "TextureDetailWorld", "TextureDetailRenderMap", "TextureDetailLightmap"},
            null, "UltraHigh",
            new String[]{"UltraHigh", "VeryHigh", "High", "Normal", "Low", "VeryLow", "UltraLow"},
            new String[]{"Ultra haute", "Très haute", "Haute", "Normale", "Basse", "Très basse", "Ultra basse"},
            new String[]{"Ultra high", "Very high", "High", "Normal", "Low", "Very low", "Ultra low"}, false);
    static final Setting ANISOTROPY = new Setting("Filtrage anisotrope", "Anisotropic filtering", "System", RENDER,
            "LevelOfAnisotropy", RENDER_LIVE, "16.0", new String[]{"1.0", "2.0", "4.0", "8.0", "16.0"},
            new String[]{"Désactivé", "2x", "4x", "8x", "16x"}, new String[]{"Off", "2x", "4x", "8x", "16x"}, true);
    static final Setting DECALS = new Setting("Impacts et taches", "Decals", "System", VIEW, "Decals", VIEW_LIVE,
            "True", ON_OFF, ON_OFF_FR, ON_OFF_EN, false);
    static final Setting CORONAS = new Setting("Halos de lumière", "Coronas", "System", VIEW, "Coronas", VIEW_LIVE,
            "True", ON_OFF, ON_OFF_FR, ON_OFF_EN, false);
    static final Setting PROJECTORS = new Setting("Ombres projetées", "Projected shadows", "System", VIEW, "Projectors",
            VIEW_LIVE, "True", ON_OFF, ON_OFF_FR, ON_OFF_EN, false);
    static final Setting WEATHER = new Setting("Effets météo", "Weather effects", "System", VIEW, "WeatherEffects",
            VIEW_LIVE, "True", ON_OFF, ON_OFF_FR, ON_OFF_EN, false);

    static final Setting FOV = new Setting("Champ de vision", "Field of view", "User", "Engine.PlayerController",
            new String[]{"DesiredFOV", "DefaultFOV"}, "Engine.PlayerController", "90.000000",
            range(80, 110, 5, "%.0f"), range(80, 110, 5, "%.0f°"), range(80, 110, 5, "%.0f°"), true);
    static final Setting HUD_SCALE = new Setting("Taille de l'interface", "HUD size", "User", "Engine.HUD", "HudScale",
            "Engine.HUD", "1.0", range(0.5, 1.5, 0.1, "%.1f"), percents(range(0.5, 1.5, 0.1, "%.1f")),
            percents(range(0.5, 1.5, 0.1, "%.1f")), true);
    static final Setting GORE = new Setting("Niveau de sang", "Gore level", "System", "Engine.GameInfo", "GoreLevel",
            null, "2", new String[]{"0", "1", "2"}, new String[]{"Sans sang", "Réduit", "Complet"},
            new String[]{"No gore", "Reduced", "Full"}, true);

    // ---- reading and writing --------------------------------------------------------------------

    private static String overrideKey(Setting s) { return s.file + "|" + s.section + "|" + s.keys[0]; }

    private static String keptValue(SharedPreferences prefs, Setting s) {
        String all = prefs.getString(PREF_KEPT, "");
        String wanted = overrideKey(s) + "=";
        for (String line : all.split("\n")) if (line.startsWith(wanted)) return line.substring(wanted.length());
        return null;
    }

    /** The value now: kept by the menu, else in the game's ini, else the default. */
    static String current(SharedPreferences prefs, File gameRoot, Setting s) {
        String kept = keptValue(prefs, s);
        if (kept != null) return kept;
        String fromIni = readIni(new File(new File(gameRoot, "System"), s.file.equals("User") ? "User.ini" : "UT2004.ini"),
                s.section, s.keys[0]);
        return fromIni != null ? fromIni : s.def;
    }

    /** The position of the current value in the setting's list (the nearest, for numbers). */
    static int index(SharedPreferences prefs, File gameRoot, Setting s) {
        String now = current(prefs, gameRoot, s);
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < s.values.length; i++) {
            if (s.values[i].equalsIgnoreCase(now)) return i;
            if (s.numeric) {
                try {
                    double d = Math.abs(Double.parseDouble(s.values[i]) - Double.parseDouble(now));
                    if (d < bestDistance) { bestDistance = d; best = i; }
                } catch (NumberFormatException ignored) { }
            }
        }
        return best;
    }

    /** Keeps a value for the next starts; the caller applies it to the running game with {@link #liveCommands}. */
    static void keep(SharedPreferences prefs, Setting s, String value) {
        String all = prefs.getString(PREF_KEPT, "");
        String wanted = overrideKey(s) + "=";
        StringBuilder out = new StringBuilder();
        for (String line : all.split("\n")) if (!line.isEmpty() && !line.startsWith(wanted)) out.append(line).append('\n');
        out.append(wanted).append(value).append('\n');
        prefs.edit().putString(PREF_KEPT, out.toString()).apply();
    }

    /** The {@code set} commands that take a value into the running game. */
    static List<String> liveCommands(Setting s, String value) {
        List<String> out = new ArrayList<String>();
        if (s.liveTarget == null) return out;
        for (String key : s.keys) out.add("set " + s.liveTarget + " " + key + " " + value);
        return out;
    }

    /** What every start gives the engine: the kept values as {@code -ini:} overrides. */
    static List<String> launchArguments(SharedPreferences prefs, Setting[] all) {
        List<String> out = new ArrayList<String>();
        for (Setting s : all) {
            String kept = keptValue(prefs, s);
            if (kept == null) continue;
            for (String key : s.keys) out.add("-ini:" + s.file + ":[" + s.section + "]:" + key + "=" + kept);
        }
        return out;
    }

    static final Setting[] ALL = {MUSIC, SOUND, AMBIENT, ANNOUNCER, BRIGHTNESS, TEXTURES, ANISOTROPY, DECALS, CORONAS,
        PROJECTORS, WEATHER, FOV, HUD_SCALE, GORE};

    /** The player's name: kept in the launcher, given to every start (no spaces: it travels on the command line). */
    static final String PREF_PLAYER_NAME = "playerName";

    /** The UT2004 stats account (some servers refuse players without one): kept here, given to every start, and live. */
    static final String PREF_STATS_USER = "statsUser", PREF_STATS_PASS = "statsPass";

    /** What is set: the launcher's value, else the one the game's own menu wrote in User.ini. */
    static String statsValue(SharedPreferences prefs, File root, String pref) {
        String v = prefs.getString(pref, null);
        if (v != null) return v;
        String fromIni = readIni(new File(root, "System/User.ini"), "Engine.PlayerController",
                pref.equals(PREF_STATS_USER) ? "StatsUsername" : "StatsPassword");
        return fromIni == null ? "" : fromIni;
    }

    static boolean statsValid(String user, String pass) { return user.length() >= 4 && pass.length() >= 6; }

    static List<String> statsArguments(SharedPreferences prefs) {
        List<String> out = new ArrayList<String>();
        String user = prefs.getString(PREF_STATS_USER, null), pass = prefs.getString(PREF_STATS_PASS, null);
        if (user != null) out.add("-ini:User:[Engine.PlayerController]:StatsUsername=" + user);
        if (pass != null) out.add("-ini:User:[Engine.PlayerController]:StatsPassword=" + pass);
        // The engine only sends the account to a server when stats tracking is on.
        if (user != null && pass != null && statsValid(user, pass)) out.add("-ini:User:[Engine.PlayerController]:bEnableStatsTracking=True");
        return out;
    }

    /** {@code set} commands that take the account into the running game. */
    static List<String> statsCommands(String user, String pass) {
        List<String> out = new ArrayList<String>();
        out.add("set Engine.PlayerController StatsUsername " + user);
        out.add("set Engine.PlayerController StatsPassword " + pass);
        out.add("set Engine.PlayerController bEnableStatsTracking True");
        return out;
    }

    static String playerNameArgument(SharedPreferences prefs) {
        String name = prefs.getString(PREF_PLAYER_NAME, "");
        return name.isEmpty() ? null : "-ini:User:[DefaultPlayer]:Name=" + name;
    }

    // ---- a minimal ini reader -------------------------------------------------------------------

    static String readIni(File file, String section, String key) {
        BufferedReader in = null;
        try {
            in = new BufferedReader(new InputStreamReader(new FileInputStream(file), "ISO-8859-1"));
            boolean inSection = false;
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("[") && line.endsWith("]")) {
                    inSection = line.substring(1, line.length() - 1).equalsIgnoreCase(section);
                } else if (inSection) {
                    int eq = line.indexOf('=');
                    if (eq > 0 && line.substring(0, eq).trim().equalsIgnoreCase(key)) return line.substring(eq + 1).trim();
                }
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
        return null;
    }
}
