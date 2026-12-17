package com.ut2004.android;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The single-player campaign as the console menu sees it: what the game's script says (CampaignBridge.cpp) and the characters. */
final class Campaign {
    static final String[] LADDERS_FR = {"Deathmatch", "Deathmatch par équipes", "Capture du drapeau", "Bombing Run", "Domination double",
            "Assaut", "Championnat"};
    static final String[] LADDERS_EN = {"Deathmatch", "Team Deathmatch", "Capture the Flag", "Bombing Run", "Double Domination",
            "Assault", "Championship"};
    static final String[] DIFFICULTIES_FR = {"Novice", "Moyen", "Expérimenté", "Habile", "Adepte", "Maître", "Inhumain", "Divin"};
    static final String[] DIFFICULTIES_EN = {"Novice", "Average", "Experienced", "Skilled", "Adept", "Masterful", "Inhuman", "Godlike"};
    static final String TEAM_SYMBOL = "TeamSymbols_UT2003.sym01";

    /** One ladder: id, the index of its next match (-1: still locked), its length, and that next match. */
    static final class Ladder {
        int id, rung, length;
        String level = "", gameType = "", enemy = "";
        int entryFee, prize, bots;
    }

    /** The answer to a "status" or "load" request. */
    static final class State {
        boolean profile;
        String error = "";
        String name = "", team = "", character = "";
        int difficulty, balance, wins, matches, kills, deaths;
        boolean lastWon, hasLast;
        String lastMap = "", lastGame = "", lastEnemy = "";
        int lastChange, lastPrize, lastBonus;
        final List<Ladder> ladders = new ArrayList<Ladder>();
        final List<String> roster = new ArrayList<String>();
    }

    static State parse(String answer) {
        State s = new State();
        if (answer == null) { s.error = "bridge"; return s; }
        String[] lines = answer.split("\n");
        if (lines.length == 0 || lines[0].startsWith("error")) {
            String[] f = lines.length == 0 ? new String[0] : lines[0].split("\t");
            s.error = f.length > 1 ? f[1] : "unknown";
            return s;
        }
        s.profile = lines[0].equals("profile");
        for (String line : lines) {
            String[] f = line.split("\t", -1);
            if (f.length < 2) continue;
            switch (f[0]) {
                case "name": s.name = f[1]; break;
                case "team": s.team = f[1]; break;
                case "character": s.character = f[1]; break;
                case "difficulty": s.difficulty = (int) Math.round(num(f[1])); break;
                case "balance": s.balance = (int) num(f[1]); break;
                case "wins": s.wins = (int) num(f[1]); break;
                case "matches": s.matches = (int) num(f[1]); break;
                case "kills": s.kills = (int) num(f[1]); break;
                case "deaths": s.deaths = (int) num(f[1]); break;
                case "roster":
                    for (String m : f[1].replace("(", "").replace(")", "").replace("\"", "").split(",")) if (!m.trim().isEmpty()) s.roster.add(m.trim());
                    break;
                case "last":
                    if (f.length >= 9) {
                        s.lastMap = f[1]; s.lastGame = f[2]; s.lastEnemy = f[3];
                        s.lastWon = f[4].equalsIgnoreCase("true");
                        s.lastChange = (int) num(f[5]); s.lastPrize = (int) num(f[6]); s.lastBonus = (int) num(f[7]);
                        s.hasLast = !f[1].isEmpty();
                    }
                    break;
                case "ladder": {
                    if (f.length < 4) break;
                    Ladder l = new Ladder();
                    l.id = (int) num(f[1]); l.rung = (int) num(f[2]); l.length = (int) num(f[3]);
                    if (f.length >= 10) {
                        l.level = f[4]; l.gameType = f[5]; l.enemy = f[6];
                        l.entryFee = (int) num(f[7]); l.prize = (int) num(f[8]); l.bots = (int) num(f[9]);
                    }
                    s.ladders.add(l);
                    break;
                }
                default: break;
            }
        }
        return s;
    }

    private static double num(String s) {
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    // ---- the players of the game folder: the characters to be, and the bots to hire ---------------------

    /** Every DefaultName of the game's *.upl files, in file order. */
    static List<String> players(File root) {
        Set<String> names = new LinkedHashSet<String>();
        File[] files = new File(root, "System").listFiles();
        if (files != null) {
            java.util.Arrays.sort(files);
            for (File f : files) {
                if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".upl")) continue;
                BufferedReader in = null;
                try {
                    in = new BufferedReader(new InputStreamReader(new FileInputStream(f), "ISO-8859-1"));
                    String line;
                    while ((line = in.readLine()) != null) {
                        int a = line.indexOf("DefaultName=\"");
                        if (a < 0) continue;
                        int b = line.indexOf('"', a + 13);
                        if (b > a) names.add(line.substring(a + 13, b));
                    }
                } catch (Exception ignored) {
                } finally {
                    if (in != null) try { in.close(); } catch (Exception ignored) { }
                }
            }
        }
        return new ArrayList<String>(names);
    }

    /** The bots a team can hire, as the comma-separated list the bridge takes. */
    static String hireList(File root) {
        StringBuilder sb = new StringBuilder();
        for (String n : players(root)) sb.append(n).append(',');
        return sb.toString();
    }

    static String pretty(String level) {
        if (level == null) return "";
        int dash = level.indexOf('-');
        return (dash > 0 && dash < 5 ? level.substring(dash + 1) : level).replace('-', ' ').replace('_', ' ');
    }
}
