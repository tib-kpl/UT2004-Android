package com.ut2004.android;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * The game's language. UT2004 picks it with {@code [Engine.Engine] Language=<code>}; the code is also the extension of
 * the localized text files in System/ (Engine.frt, Engine.det...), so the languages a game folder offers are the
 * extensions found there, English ({@code int}) always. With no choice saved the device's language is used when the
 * game has it, else English.
 */
final class GameLanguage {
    /** The preference holding the choice: a code, or absent for "automatic". */
    static final String PREF_LANGUAGE = "gameLanguage";

    /** UT2004 code and the language's own name. */
    static final String[][] LANGUAGES = {
        {"int", "English"}, {"frt", "Français"}, {"det", "Deutsch"}, {"est", "Español"},
        {"itt", "Italiano"}, {"ptt", "Português"}, {"nlt", "Nederlands"}, {"plt", "Polski"},
        {"het", "Magyar"}, {"rut", "Русский"}, {"elt", "Ελληνικά"}, {"kot", "한국어"},
        {"ctt", "繁體中文"}, {"smt", "简体中文"}, {"tmt", "ไทย"}, {"jpt", "日本語"}, {"cst", "Čeština"},
    };

    /** Android language -> UT2004 code (the others are the same letters plus t, listed for clarity). */
    private static final String[][] DEVICE = {
        {"fr", "frt"}, {"de", "det"}, {"es", "est"}, {"it", "itt"}, {"pt", "ptt"}, {"nl", "nlt"}, {"pl", "plt"},
        {"hu", "het"}, {"ru", "rut"}, {"el", "elt"}, {"ko", "kot"}, {"th", "tmt"}, {"ja", "jpt"}, {"cs", "cst"},
    };

    private GameLanguage() {}

    /** The codes the game folder has text files for, in the table's order; English first. */
    static List<String> available(File gameRoot) {
        Set<String> found = new TreeSet<String>();
        found.add("int");
        String[] names = gameRoot == null ? null : new File(gameRoot, "System").list();
        if (names != null) {
            for (String name : names) {
                int dot = name.lastIndexOf('.');
                if (dot > 0) found.add(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            }
        }
        List<String> result = new ArrayList<String>();
        for (String[] lang : LANGUAGES) if (found.contains(lang[0])) result.add(lang[0]);
        return result;
    }

    /** The device's language as a code, when the game has it; else English. */
    static String automatic(List<String> available) {
        String device = Locale.getDefault().getLanguage();
        for (String[] map : DEVICE) if (map[0].equals(device) && available.contains(map[1])) return map[1];
        return "int";
    }

    /** The saved choice if the game has it, else the automatic one. */
    static String effective(SharedPreferences prefs, List<String> available) {
        String saved = prefs.getString(PREF_LANGUAGE, null);
        return saved != null && available.contains(saved) ? saved : automatic(available);
    }

    static String name(String code) {
        for (String[] lang : LANGUAGES) if (lang[0].equals(code)) return lang[1];
        return code;
    }

    /** The engine's command-line override for a language. */
    static String argument(String code) {
        return "-ini:System:[Engine.Engine]:Language=" + code;
    }

    static boolean isAvailable(Context c, File root, String code) {
        return available(root).contains(code);
    }
}
