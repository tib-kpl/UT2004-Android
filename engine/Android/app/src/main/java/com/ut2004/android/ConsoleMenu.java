package com.ut2004.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The console menu: the game's menu for a pad or a finger, in place of the official one, which wants a mouse. Big
 * entries; the D-pad (or the left stick) moves the selection, A picks, left and right change a value, B goes back; a
 * tap does the same. The selection is the menu's own (not Android's focus): a pad's D-pad arrives as axes, which
 * Android turns into focus moves only outside touch mode. Matches start with the engine's own {@code open <map>?...}
 * command ({@link GameActivity#nativeExec}), options go to the running game with {@code set} and are kept for the
 * next starts ({@link GameSettings}). What needs the game's own screens (the campaign, the community pages, the server
 * browser) opens the official menu, which stays available all along.
 */
final class ConsoleMenu extends Dialog {
    interface Host {
        /** Back to the game: closes the official menu behind this one. */
        void resume();
        void exec(String command);
        void openAndroidSettings();
        /** Leaves the console menu for the official one, for good until the settings menu says otherwise. */
        void useOfficialMenu();
        /** Shows the official menu this time; the console menu comes back the next time it opens. */
        void showOfficialMenuOnce();
        void quitGame();
        File gameRoot();
        /** A campaign match is starting: the loading screen. */
        void campaignStarted();
        /** Joins a server: tests it, shows the connection and says why when it does not work. players/max: -1 when unknown. */
        void joinServer(String address, String password, int players, int max);
        SharedPreferences prefs();
    }

    static final String PREF_ENABLED = "consoleMenu", PREF_PASSWORD = "consolePassword";
    private static final String PREF_TYPE = "consoleType", PREF_MAP = "consoleMap", PREF_BOTS = "consoleBots",
            PREF_SKILL = "consoleSkill", PREF_MAXPLAYERS = "consoleMaxPlayers", PREF_SCORE = "consoleScore",
            PREF_TIME = "consoleTime", PREF_ADDRESS = "consoleAddress",
            PREF_RECENT = "consoleRecent", PREF_FAVS = "consoleFavorites";

    /** Match type: label (fr, en), the engine's game class and the prefix of the maps it plays. */
    private static final String[][] TYPES = {
        {"Deathmatch", "Deathmatch", "XGame.xDeathMatch", "DM-"},
        {"Deathmatch par équipes", "Team Deathmatch", "XGame.xTeamGame", "DM-"},
        {"Capture du drapeau", "Capture the Flag", "XGame.xCTFGame", "CTF-"},
        {"Bombing Run", "Bombing Run", "XGame.xBombingRun", "BR-"},
        {"Double Domination", "Double Domination", "XGame.xDoubleDom", "DOM-"},
        {"Assaut", "Assault", "UT2k4Assault.ASGameInfo", "AS-"},
        {"Onslaught", "Onslaught", "Onslaught.ONSOnslaughtGame", "ONS-"},
        {"Dernier survivant", "Last Man Standing", "XGame.xLastManStandingGame", "DM-"},
    };
    private static final String[] SKILLS_FR = {"Novice", "Moyen", "Expérimenté", "Habile", "Adepte", "Maître", "Inhumain", "Divin"};
    private static final String[] SKILLS_EN = {"Novice", "Average", "Experienced", "Skilled", "Adept", "Masterful", "Inhuman", "Godlike"};
    private static final int[] MAX_PLAYERS = {2, 4, 6, 8, 10, 12, 16, 20, 24, 32};
    private static final int[] SCORES = {0, 5, 10, 15, 20, 25, 30, 40, 50, 75, 100};
    private static final int[] MINUTES = {0, 5, 10, 15, 20, 30, 45, 60};

    private static final int GOLD = 0xFFF2B82E, INK = 0xFFEAF1FF, MUTED = 0xFF8FA6C4, PANEL = 0xF0101B33;

    static final String PREF_CAMPAIGN = "consoleCampaign", PREF_TOUR_NAME = "consoleTourName", PREF_TOUR_TEAM = "consoleTourTeam";

    private enum Screen { MAIN, QUICK, HOST, JOIN, BROWSE, SOLO, TUTORIALS, TOUR, TOUR_NEW, TOUR_DELETE, TOUR_HUB, TOUR_REPLAY, SETTINGS, PLAYER, AUDIO, VIDEO, GAME }

    /** One line of the menu: what a tap or A does, and what left and right do. */
    private static final class Row {
        View view;
        String key;
        ImageView emblem;
        Runnable click, left, right;
    }

    private final Activity activity;
    private final Host host;
    private final boolean french, inMatch;
    private final float density;
    private final List<Row> rows = new ArrayList<Row>();
    private LinearLayout list;
    private ScrollView scroll;
    private ImageView shotView, shotBack, previewView;
    private TextView previewName;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private int shotTries;
    private TextView title, hint;
    private Screen screen = Screen.MAIN;
    private int selected;

    // The match choices, shared by the quick match and the hosted one.
    private int type, map, bots, skill, maxPlayers, score, minutes;
    private List<String> maps = new ArrayList<String>();

    ConsoleMenu(Activity activity, Host host, boolean inMatch) {
        super(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        this.activity = activity;
        this.host = host;
        this.inMatch = inMatch;
        french = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        density = activity.getResources().getDisplayMetrics().density;
        setCancelable(false);
        setCanceledOnTouchOutside(false);
        SharedPreferences p = host.prefs();
        type = Math.max(0, Math.min(TYPES.length - 1, p.getInt(PREF_TYPE, 0)));
        bots = Math.max(0, Math.min(16, p.getInt(PREF_BOTS, 4)));
        skill = Math.max(0, Math.min(SKILLS_EN.length - 1, p.getInt(PREF_SKILL, 2)));
        maxPlayers = Math.max(0, Math.min(MAX_PLAYERS.length - 1, p.getInt(PREF_MAXPLAYERS, 6)));
        score = Math.max(0, Math.min(SCORES.length - 1, p.getInt(PREF_SCORE, 0)));
        minutes = Math.max(0, Math.min(MINUTES.length - 1, p.getInt(PREF_TIME, 0)));
        loadMaps(p.getString(PREF_MAP, null));
    }

    private String text(String fr, String en) { return french ? fr : en; }

    private int dp(float v) { return Math.round(v * density); }

    // ---- window ---------------------------------------------------------------------------------

    @Override protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        WindowManager.LayoutParams a = window.getAttributes();
        a.dimAmount = 0.2f;
        a.windowAnimations = 0;
        // The game behind the menu, blurred and dimmed (Android 12 and later; elsewhere it is only dimmed).
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            a.setBlurBehindRadius(20);
        }
        window.setAttributes(a);

        FrameLayout frame = new FrameLayout(activity);
        frameRef = frame;

        // The picture of the chosen map fills the screen (blurred on Android 12 and later) ...
        shotBack = backdropView();
        shotView = backdropView();
        frame.addView(shotBack, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(shotView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ... under a translucent steel-blue veil, darker on the menu's side so the text always reads.
        View veil = new View(activity);
        veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xF0081530, 0xDD0C2248, 0x8C123A70}));
        frame.addView(veil, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setPadding(dp(36), dp(14), dp(30), dp(12));
        frame.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Left: the game's logo, the screen's name, the entries, the hint.
        LinearLayout left = new LinearLayout(activity);
        left.setOrientation(LinearLayout.VERTICAL);
        content.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.62f));
        leftPane = left;

        ImageView logo = new ImageView(activity);
        logo.setImageResource(R.drawable.menu_logo_ut2004);
        logo.setAdjustViewBounds(true);
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        left.addView(logo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(86)));

        title = new TextView(activity);
        title.setTextColor(GOLD);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setLetterSpacing(0.12f);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setPadding(0, dp(2), 0, dp(4));
        left.addView(title);

        scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setDefaultFocusHighlightEnabled(false);
        list.setClipChildren(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setDefaultFocusHighlightEnabled(false);
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        left.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        hint = new TextView(activity);
        hint.setTextColor(MUTED);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setPadding(0, dp(6), 0, 0);
        left.addView(hint);

        // Right: the map's picture, sharp, with its name, on the match screens.
        LinearLayout right = new LinearLayout(activity);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER);
        right.setPadding(dp(26), 0, 0, 0);
        content.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.38f));
        rightPane = right;

        previewView = new ImageView(activity);
        previewView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable frameShape = new GradientDrawable();
        frameShape.setColor(0x33000000);
        frameShape.setStroke(dp(2), GOLD);
        frameShape.setCornerRadius(dp(6));
        previewView.setBackground(frameShape);
        previewView.setClipToOutline(true);
        previewView.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(6));
            }
        });
        right.addView(previewView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(128)));

        previewName = new TextView(activity);
        previewName.setTextColor(INK);
        previewName.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        previewName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        previewName.setGravity(Gravity.CENTER);
        previewName.setPadding(0, dp(8), 0, 0);
        right.addView(previewName);

        scoresBox = new LinearLayout(activity);
        scoresBox.setOrientation(LinearLayout.VERTICAL);
        scoresScroll = new ScrollView(activity);
        scoresScroll.addView(scoresBox, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scoresScroll.setVisibility(View.GONE);
        right.addView(scoresScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // The touch way to the app's menu, where the official menu comes back: the screen's own gear is under this window.
        TextView gear = new TextView(activity);
        gear.setText("⚙");
        gear.setTextColor(0xCCFFFFFF);
        gear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        gear.setGravity(Gravity.CENTER);
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.openAndroidSettings(); }
        });
        FrameLayout.LayoutParams gearParams = new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP | Gravity.END);
        gearParams.topMargin = dp(10);
        gearParams.rightMargin = dp(14);
        frame.addView(gear, gearParams);

        setContentView(frame);
        show(!inMatch && host.prefs().getBoolean(PREF_CAMPAIGN, false) ? Screen.TOUR_HUB : Screen.MAIN);
        ui.postDelayed(rotateBackdrop, BACKDROP_MS);
        // Out of touch mode from the start: otherwise Android spends the first key a pad sends on leaving it.
        frame.post(new Runnable() {
            @Override public void run() { if (!rows.isEmpty()) rows.get(0).view.requestFocusFromTouch(); }
        });
    }

    // ---- screens --------------------------------------------------------------------------------

    // Where the selection was on each screen, so Back returns to the entry the player came from.
    private final int[] lastSelected = new int[Screen.values().length];
    private boolean backing;

    private LinearLayout leftPane, rightPane;

    private void show(Screen s) {
        screenToken++;
        // The server list takes the whole width; the other screens leave the right side to the map picture.
        boolean wide = s == Screen.BROWSE;
        ((LinearLayout.LayoutParams) leftPane.getLayoutParams()).weight = wide ? 1f : 0.62f;
        rightPane.setVisibility(wide ? View.GONE : View.VISIBLE);
        leftPane.requestLayout();
        if (screen == Screen.BROWSE && s != Screen.BROWSE) stopBrowse();
        lastSelected[screen.ordinal()] = selected;
        int restore = backing ? lastSelected[s.ordinal()] : 0;
        backing = false;
        screen = s;
        rows.clear();
        list.removeAllViews();
        selected = 0;
        hint.setText(text("Croix : choisir   A : valider   B : retour", "D-pad: choose   A: select   B: back"));
        switch (s) {
            case MAIN: buildMain(); break;
            case QUICK: buildMatch(false); break;
            case HOST: buildMatch(true); break;
            case JOIN: buildJoin(); break;
            case BROWSE: buildBrowse(); break;
            case SOLO: buildSolo(); break;
            case TUTORIALS: buildTutorials(); break;
            case TOUR: buildTour(false); break;
            case TOUR_DELETE: buildTour(true); break;
            case TOUR_NEW: buildTourNew(); break;
            case TOUR_HUB: buildTourHub(); break;
            case TOUR_REPLAY: buildTourReplay(); break;
            case SETTINGS: buildSettings(); break;
            case PLAYER: buildPlayer(); break;
            case AUDIO: buildSettingsPage(text("AUDIO", "AUDIO"),
                    new GameSettings.Setting[]{GameSettings.MUSIC, GameSettings.SOUND, GameSettings.AMBIENT, GameSettings.ANNOUNCER}); break;
            case VIDEO: buildSettingsPage(text("AFFICHAGE", "DISPLAY"),
                    new GameSettings.Setting[]{GameSettings.BRIGHTNESS, GameSettings.TEXTURES, GameSettings.ANISOTROPY,
                        GameSettings.DECALS, GameSettings.CORONAS, GameSettings.PROJECTORS, GameSettings.WEATHER}); break;
            case GAME: buildSettingsPage(text("JEU", "GAME"),
                    new GameSettings.Setting[]{GameSettings.FOV, GameSettings.HUD_SCALE, GameSettings.GORE}); break;
        }
        select(Math.min(restore, rows.size() - 1));
        updateShot();
    }

    private void buildMain() {
        title.setText(inMatch ? text("PARTIE EN COURS", "MATCH IN PROGRESS") : text("MENU PRINCIPAL", "MAIN MENU"));
        hint.setText(inMatch ? text("Croix : choisir   A : valider   B : reprendre la partie", "D-pad: choose   A: select   B: resume the match")
                : text("Croix : choisir   A : valider", "D-pad: choose   A: select"));
        if (!inMatch) {
            entry(text("Solo", "Single Player"), false, new Runnable() {
                @Override public void run() { show(Screen.SOLO); }
            });
            entry(text("Rejoindre une partie", "Join Game"), false, new Runnable() {
                @Override public void run() { show(Screen.JOIN); }
            });
            entry(text("Héberger une partie", "Host Game"), false, new Runnable() {
                @Override public void run() { show(Screen.HOST); }
            });
            entry(text("Action immédiate", "Instant Action"), false, new Runnable() {
                @Override public void run() { show(Screen.QUICK); }
            });
            entry(text("Communauté", "Community"), false, new Runnable() {
                @Override public void run() { host.exec("androidmenu !GUI2K4.UT2K4ModsAndDemos"); dismiss(); }
            });
        }
        entry(text("Paramètres", "Settings"), false, new Runnable() {
            @Override public void run() { show(Screen.SETTINGS); }
        });
        if (inMatch) {
            entry(text("Quitter la partie", "Leave the match"), false, new Runnable() {
                @Override public void run() { host.exec("disconnect"); dismiss(); }
            });
        }
        entry(text("Quitter UT2004", "Quit UT2004"), false, new Runnable() {
            @Override public void run() { dismiss(); host.quitGame(); }
        });
    }

    /** Quick match (a local game against bots) or hosted match (also a server others join). */
    private void buildMatch(final boolean hosted) {
        title.setText(hosted ? text("HÉBERGER UNE PARTIE", "HOST GAME") : text("ACTION IMMÉDIATE", "INSTANT ACTION"));
        hint.setText(text("Gauche / droite : changer   A : valider   B : retour", "Left / right: change   A: select   B: back"));
        String[] typeNames = new String[TYPES.length];
        for (int i = 0; i < TYPES.length; i++) typeNames[i] = french ? TYPES[i][0] : TYPES[i][1];
        choice(text("Type de jeu", "Game type"), typeNames, type, new IntSink() {
            @Override public void set(int v) { type = v; loadMaps(null); show(hosted ? Screen.HOST : Screen.QUICK); }
        });
        String[] mapNames = maps.isEmpty() ? new String[]{text("(aucune carte)", "(no map)")} : prettyNames(maps);
        choice(text("Carte", "Map"), mapNames, map, new IntSink() {
            @Override public void set(int v) { map = v; updateShot(); }
        });
        choice(text("Bots", "Bots"), numbers(0, 16, 1, ""), bots, new IntSink() {
            @Override public void set(int v) { bots = v; }
        });
        choice(text("Difficulté", "Skill"), french ? SKILLS_FR : SKILLS_EN, skill, new IntSink() {
            @Override public void set(int v) { skill = v; }
        });
        if (hosted) {
            choice(text("Joueurs maximum", "Maximum players"), numbers(MAX_PLAYERS), maxPlayers, new IntSink() {
                @Override public void set(int v) { maxPlayers = v; }
            });
            choice(text("Limite de score", "Score limit"), withZero(SCORES, text("Aucune", "None"), ""), score, new IntSink() {
                @Override public void set(int v) { score = v; }
            });
            choice(text("Limite de temps", "Time limit"), withZero(MINUTES, text("Aucune", "None"), " min"), minutes, new IntSink() {
                @Override public void set(int v) { minutes = v; }
            });
            textRow(text("Mot de passe", "Password"), PREF_PASSWORD, text("(aucun)", "(none)"), false);
        }
        entry(hosted ? text("Héberger la partie", "Host the match") : text("Lancer la partie", "Start the match"), true,
                new Runnable() { @Override public void run() { startMatch(hosted); } });
    }

    private void buildJoin() {
        title.setText(text("REJOINDRE UNE PARTIE", "JOIN GAME"));
        hint.setText(text("A : choisir ou saisir   B : retour", "A: pick or type   B: back"));
        entry(text("Serveurs Internet", "Internet servers"), false, new Runnable() {
            @Override public void run() { browseInternet = true; show(Screen.BROWSE); }
        });
        entry(text("Serveurs du réseau local", "Local network servers"), false, new Runnable() {
            @Override public void run() { browseInternet = false; show(Screen.BROWSE); }
        });
        textRow(text("Adresse du serveur", "Server address"), PREF_ADDRESS, text("(ex. 192.168.1.20:7777)", "(e.g. 192.168.1.20:7777)"), true);
        textRow(text("Mot de passe", "Password"), PREF_PASSWORD, text("(aucun)", "(none)"), false);
        entry(text("Rejoindre", "Join"), true, new Runnable() {
            @Override public void run() { join(host.prefs().getString(PREF_ADDRESS, "")); }
        });
        for (final String address : recentAddresses()) {
            entry(address, false, new Runnable() { @Override public void run() { join(address); } });
        }
    }

    // ---- solo ------------------------------------------------------------------------------------

    private static final String[][] TUTORIALS = {
        // title fr, title en, map, the game it teaches
        {"Deathmatch", "Deathmatch", "TUT-DM"},
        {"Domination", "Double Domination", "TUT-DOM"},
        {"Capture du drapeau", "Capture the Flag", "TUT-CTF"},
        {"Bombing Run", "Bombing Run", "TUT-BR"},
        {"Onslaught", "Onslaught", "TUT-ONS"},
    };

    private boolean mapExists(String name) {
        return new File(new File(host.gameRoot(), "Maps"), name + ".ut2").isFile();
    }

    private void buildSolo() {
        title.setText(text("SOLO", "SINGLE PLAYER"));
        hint.setText(text("Croix : choisir   A : valider   B : retour", "D-pad: choose   A: select   B: back"));
        entry(text("Tournoi : profil et campagne", "Tournament: profile and campaign"), false, new Runnable() {
            @Override public void run() { show(Screen.TOUR); }
        });
        entry(text("Didacticiels", "Tutorials"), false, new Runnable() {
            @Override public void run() { show(Screen.TUTORIALS); }
        });
        entry(text("Action immédiate", "Instant Action"), false, new Runnable() {
            @Override public void run() { show(Screen.QUICK); }
        });
    }

    private void buildTutorials() {
        title.setText(text("DIDACTICIELS", "TUTORIALS"));
        hint.setText(text("A : lancer le didacticiel   B : retour   Ils apprennent les commandes et les règles du mode.",
                "A: start the tutorial   B: back   They teach the controls and the rules of the mode."));
        for (final String[] t : TUTORIALS) {
            String map = t[2];
            if (map.equals("TUT-DOM") && !mapExists("TUT-DOM") && mapExists("TUT-DOM2")) map = "TUT-DOM2";
            if (!mapExists(map)) continue;
            final String chosen = map;
            entry(french ? t[0] : t[1], false, new Runnable() {
                @Override public void run() {
                    host.exec("start " + chosen + ".ut2?quickstart=true?TeamScreen=false");
                    dismiss();
                }
            });
        }
        if (rows.isEmpty()) {
            entry(text("(aucun didacticiel dans ce dossier de jeu)", "(no tutorial in this game folder)"), false, new Runnable() {
                @Override public void run() { back(); }
            });
        }
    }

    // ---- the scores of the match in progress ----------------------------------------------------

    private LinearLayout scoresBox;
    private ScrollView scoresScroll;
    private final Runnable scoresPoll = new Runnable() {
        @Override public void run() {
            if (!(inMatch && screen == Screen.MAIN)) return;
            loadScores();
            ui.postDelayed(this, 3000L);
        }
    };

    /** The board of the match, on the right of the in-match menu, refreshed while the menu is up. */
    private void loadScores() {
        campaign("scores", new Answer() {
            @Override public void got(String answer) {
                if (scoresBox == null) return;
                scoresBox.removeAllViews();
                List<String[]> players = new ArrayList<String[]>();
                String[] teams = new String[2];
                boolean teamGame = false;
                for (String line : answer.split("\n")) {
                    String[] f = line.split("\t", -1);
                    if (f[0].equals("game") && f.length >= 7) {
                        teamGame = f[2].equals("1");
                        int goal = (int) scoreNum(f[3]), limit = (int) scoreNum(f[4]), left = (int) scoreNum(f[5]);
                        scoreLine(f[1].isEmpty() ? text("Partie", "Match") : f[1], "", GOLD, true);
                        if (goal > 0) scoreLine(text("Objectif", "Goal"), "" + goal, 0xFF9FB4E0, false);
                        if (limit > 0) scoreLine(text("Temps restant", "Time left"), (left / 60) + ":" + (left % 60 < 10 ? "0" : "") + (left % 60), 0xFF9FB4E0, false);
                    } else if (f[0].equals("team") && f.length >= 4) {
                        int t = (int) scoreNum(f[1]);
                        if (t >= 0 && t < 2) teams[t] = f[2] + "\t" + (int) scoreNum(f[3]);
                    } else if (f[0].equals("player") && f.length >= 10) {
                        players.add(f);
                    }
                }
                if (players.isEmpty() && scoresBox.getChildCount() == 0) {
                    scoreLine(text("Pas de scores pour le moment.", "No scores right now."), "", 0xFF9FB4E0, false);
                    return;
                }
                java.util.Collections.sort(players, new java.util.Comparator<String[]>() {
                    @Override public int compare(String[] x, String[] y) { return Double.compare(scoreNum(y[2]), scoreNum(x[2])); }
                });
                if (teamGame) {
                    for (int t = 0; t < 2; t++) {
                        if (teams[t] == null) continue;
                        String[] tf = teams[t].split("\t");
                        int color = t == 0 ? 0xFFE08A7A : 0xFF7FA8E8;
                        scoreLine((t == 0 ? text("Rouge", "Red") : text("Bleu", "Blue")), tf.length > 1 ? tf[1] : "", color, true);
                        for (String[] p : players) if ((int) scoreNum(p[5]) == t && !p[7].equals("1")) playerLine(p);
                    }
                    for (String[] p : players) if ((int) scoreNum(p[5]) < 0 && !p[7].equals("1")) playerLine(p);
                } else {
                    for (String[] p : players) if (!p[7].equals("1")) playerLine(p);
                }
            }
        });
    }

    private static double scoreNum(String s) {
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private void playerLine(String[] p) {
        boolean me = p[9].equals("1");
        scoreLine((me ? "\u25B6 " : "") + p[1], (int) scoreNum(p[2]) + "   " + (int) scoreNum(p[4]) + "/" + (int) scoreNum(p[3]), me ? GOLD : INK, false);
    }

    private void scoreLine(String left, String right, int color, boolean head) {
        LinearLayout line = new LinearLayout(activity);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding(0, dp(head ? 8 : 2), 0, dp(2));
        TextView l = new TextView(activity);
        l.setText(left);
        l.setTextColor(color);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, head ? 16 : 14);
        if (head) l.setTypeface(null, Typeface.BOLD);
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        line.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!right.isEmpty()) {
            TextView r = new TextView(activity);
            r.setText(right);
            r.setTextColor(color);
            r.setTextSize(TypedValue.COMPLEX_UNIT_SP, head ? 16 : 14);
            if (head) r.setTypeface(null, Typeface.BOLD);
            r.setSingleLine(true);
            r.setGravity(Gravity.END);
            line.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        scoresBox.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // ---- the campaign -----------------------------------------------------------------------------

    private interface Answer { void got(String answer); }

    /** A request to the campaign bridge, off the UI thread; the answer comes back on it, unless the screen has changed meanwhile. */
    private void campaign(final String request, final Answer then) {
        final int token = screenToken;
        new Thread(new Runnable() {
            @Override public void run() {
                String a;
                try { a = GameActivity.nativeCampaign(request); } catch (Throwable t) { a = "error\tbridge\n"; }
                final String answer = a;
                if (then != null) ui.post(new Runnable() {
                    @Override public void run() { if (token == screenToken) then.got(answer); }
                });
            }
        }, "campaign").start();
    }

    private int screenToken;
    private int tourDifficulty = 2, tourCharacter;
    private List<String> tourPlayers;

    /** A line of information that does nothing when chosen. */
    private void infoRow(String name, String value, int color, Runnable action) {
        Row r = row();
        LinearLayout v = (LinearLayout) r.view;
        TextView n = label(name, INK, false);
        n.setMaxLines(1);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (value != null && !value.isEmpty()) {
            TextView t = label(value, color, true);
            t.setGravity(Gravity.END);
            t.setMaxLines(1);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            v.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f));
        }
        r.click = action;
    }

    private void note(String text) {
        Row r = row();
        ((LinearLayout) r.view).addView(label(text, 0xFF9FB4E0, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void failure(String title, String message) {
        new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK).setTitle(title).setMessage(message)
                .setPositiveButton("OK", null).show();
    }

    private void waiting(String what) {
        rows.clear();
        list.removeAllViews();
        note(what);
        select(0);
    }

    /** The profiles of the disk: to load one (or, when deleting, to delete one), and the way to make a new one. */
    private void buildTour(final boolean deleting) {
        title.setText(deleting ? text("SUPPRIMER UN PROFIL", "DELETE A PROFILE") : text("TOURNOI : PROFILS", "TOURNAMENT: PROFILES"));
        hint.setText(text("A : choisir   B : retour", "A: choose   B: back"));
        note(text("Lecture des profils…", "Reading the profiles…"));
        campaign("profiles", new Answer() {
            @Override public void got(String answer) {
                rows.clear();
                list.removeAllViews();
                if (!deleting) {
                    entry(text("Nouveau profil", "New profile"), true, new Runnable() {
                        @Override public void run() { show(Screen.TOUR_NEW); }
                    });
                }
                int count = 0;
                for (final String name : answer.split("\n")) {
                    if (name.trim().isEmpty() || name.startsWith("error")) continue;
                    count++;
                    entry(name.trim(), false, new Runnable() {
                        @Override public void run() { if (deleting) confirmDelete(name.trim()); else loadProfile(name.trim()); }
                    });
                }
                if (count == 0 && deleting) note(text("Aucun profil.", "No profile."));
                if (!deleting && count > 0) {
                    entry(text("Supprimer un profil…", "Delete a profile…"), false, new Runnable() {
                        @Override public void run() { show(Screen.TOUR_DELETE); }
                    });
                }
                if (!deleting && count == 0) note(text("Aucun profil : créez-en un pour commencer le tournoi.", "No profile yet: make one to start the tournament."));
                select(0);
            }
        });
    }

    private void confirmDelete(final String name) {
        new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(text("Supprimer le profil", "Delete the profile"))
                .setMessage(text("Supprimer « " + name + " » et toute sa progression ?", "Delete \"" + name + "\" and all its progress?"))
                .setPositiveButton(text("Supprimer", "Delete"), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        campaign("delete\t" + name, new Answer() { @Override public void got(String a) { show(Screen.TOUR_DELETE); } });
                    }
                })
                .setNegativeButton(text("Annuler", "Cancel"), null).show();
    }

    private void loadProfile(String name) {
        waiting(text("Chargement du profil…", "Loading the profile…"));
        campaign("load\t" + name, new Answer() {
            @Override public void got(String answer) {
                Campaign.State s = Campaign.parse(answer);
                if (!s.profile) {
                    show(Screen.TOUR);
                    failure(text("Profil impossible à charger", "Could not load the profile"),
                            text("Le jeu n'a pas pu l'ouvrir (", "The game could not open it (") + s.error + ").");
                    return;
                }
                host.prefs().edit().putBoolean(PREF_CAMPAIGN, true).apply();
                show(Screen.TOUR_HUB);
            }
        });
    }

    /** Name, team, level and character, then the profile is made and the tournament opens on its first ladder. */
    private void buildTourNew() {
        title.setText(text("NOUVEAU PROFIL", "NEW PROFILE"));
        hint.setText(text("A : saisir ou changer   B : retour", "A: type or change   B: back"));
        String player = host.prefs().getString(GameSettings.PREF_PLAYER_NAME, "");
        if (host.prefs().getString(PREF_TOUR_NAME, "").isEmpty()) host.prefs().edit().putString(PREF_TOUR_NAME, player.isEmpty() ? "Player" : player).apply();
        if (host.prefs().getString(PREF_TOUR_TEAM, "").isEmpty()) host.prefs().edit().putString(PREF_TOUR_TEAM, "Team").apply();
        textRow(text("Nom du joueur", "Player name"), PREF_TOUR_NAME, "Player", true);
        textRow(text("Nom de l'équipe", "Team name"), PREF_TOUR_TEAM, "Team", false);
        choice(text("Difficulté", "Difficulty"), french ? Campaign.DIFFICULTIES_FR : Campaign.DIFFICULTIES_EN, tourDifficulty, new IntSink() {
            @Override public void set(int v) { tourDifficulty = v; }
        });
        if (tourPlayers == null) {
            tourPlayers = Campaign.players(host.gameRoot());
            tourCharacter = Math.max(0, tourPlayers.indexOf("Gorge"));
        }
        if (!tourPlayers.isEmpty()) {
            choice(text("Personnage", "Character"), tourPlayers.toArray(new String[0]), tourCharacter, new IntSink() {
                @Override public void set(int v) { tourCharacter = v; }
            });
        }
        entry(text("Créer le profil", "Create the profile"), true, new Runnable() {
            @Override public void run() { createProfile(); }
        });
    }

    private void createProfile() {
        String name = host.prefs().getString(PREF_TOUR_NAME, "Player").trim().replace(" ", "_");
        String team = host.prefs().getString(PREF_TOUR_TEAM, "Team").trim();
        if (name.isEmpty()) name = "Player";
        if (team.isEmpty()) team = "Team";
        if (name.length() > 16) name = name.substring(0, 16);
        if (team.length() > 16) team = team.substring(0, 16);
        String character = tourPlayers == null || tourPlayers.isEmpty() ? "Gorge" : tourPlayers.get(tourCharacter);
        waiting(text("Création du profil…", "Making the profile…"));
        campaign("create\t" + name + "\t" + team + "\t" + tourDifficulty + "\t" + character + "\t" + Campaign.TEAM_SYMBOL, new Answer() {
            @Override public void got(String answer) {
                Campaign.State s = Campaign.parse(answer);
                if (!s.profile) {
                    show(Screen.TOUR_NEW);
                    failure(text("Profil non créé", "Profile not made"), s.error.equals("exists")
                            ? text("Un profil porte déjà ce nom : changez le nom du joueur.", "A profile already has that name: change the player name.")
                            : text("Le jeu n'a pas pu le créer (", "The game could not make it (") + s.error + ").");
                    return;
                }
                host.prefs().edit().putBoolean(PREF_CAMPAIGN, true).apply();
                show(Screen.TOUR_HUB);
            }
        });
    }

    private String money(int v) { return "$" + v; }

    private FrameLayout frameRef;

    /** What each ladder was like the last time the hub was shown ("L" locked, "O" open, "D" done), per profile: the changes are announced. */
    private void announceChanges(Campaign.State s) {
        String key = "tourSeen_" + s.name;
        String before = host.prefs().getString(key, null);
        boolean first = before == null;
        if (first) before = "";
        StringBuilder now = new StringBuilder();
        List<String> news = new ArrayList<String>();
        String[] names = french ? Campaign.LADDERS_FR : Campaign.LADDERS_EN;
        for (Campaign.Ladder l : s.ladders) {
            char c = l.rung < 0 ? 'L' : (l.length > 0 && l.rung >= l.length) ? 'D' : 'O';
            now.append(l.id).append(c).append(';');
            if (first) continue;
            char was = 'L';
            for (String part : before.split(";")) if (part.startsWith(l.id + "") && part.length() == (l.id + "").length() + 1) was = part.charAt(part.length() - 1);
            String name = l.id < names.length ? names[l.id] : "Ladder " + l.id;
            if (was == 'L' && c != 'L') news.add(text("NOUVEAU : ", "NEW: ") + name + text(" débloqué", " unlocked"));
            else if (was == 'O' && c == 'D') news.add(name + text(" terminé", " completed"));
        }
        host.prefs().edit().putString(key, now.toString()).apply();
        if (!news.isEmpty()) banner(news);
    }

    /** A gold banner that pops in, stays a few seconds and leaves. */
    private void banner(List<String> lines) {
        if (frameRef == null) return;
        final android.widget.LinearLayout box = new android.widget.LinearLayout(activity);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(36), dp(18), dp(36), dp(18));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xEE0B1A3F);
        bg.setStroke(dp(3), GOLD);
        bg.setCornerRadius(dp(12));
        box.setBackground(bg);
        for (String line : lines) {
            TextView t = new TextView(activity);
            t.setText(line);
            t.setTextColor(GOLD);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 26);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            t.setGravity(Gravity.CENTER);
            box.addView(t);
        }
        frameRef.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.TOP));
        ((FrameLayout.LayoutParams) box.getLayoutParams()).topMargin = dp(120);
        box.setAlpha(0f);
        box.setScaleX(0.5f);
        box.setScaleY(0.5f);
        box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(450L)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start();
        // a gold pulse while it stays
        android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofFloat(box, "scaleX", 1f, 1.05f, 1f);
        pulse.setStartDelay(700L);
        pulse.setDuration(700L);
        pulse.setRepeatCount(3);
        pulse.start();
        box.postDelayed(new Runnable() {
            @Override public void run() {
                box.animate().alpha(0f).translationY(-dp(40)).setDuration(500L).withEndAction(new Runnable() {
                    @Override public void run() { if (frameRef != null) frameRef.removeView(box); }
                }).start();
            }
        }, 4800L);
    }

    /** Where the player stands, the last match, and a row per ladder: the unlocked ones play their next match. */
    private void buildTourHub() {
        title.setText(text("TOURNOI", "TOURNAMENT"));
        hint.setText(text("A : jouer le prochain match   B : changer de profil", "A: play the next match   B: change profile"));
        note(text("Lecture du profil…", "Reading the profile…"));
        campaign("status", new Answer() {
            @Override public void got(String answer) {
                final Campaign.State s = Campaign.parse(answer);
                rows.clear();
                list.removeAllViews();
                if (!s.profile) {
                    host.prefs().edit().putBoolean(PREF_CAMPAIGN, false).apply();
                    show(Screen.TOUR);
                    return;
                }
                announceChanges(s);
                infoRow(s.name + " — " + s.team, text("Fonds ", "Funds ") + money(s.balance), GOLD, null);
                infoRow(s.difficulty >= 0 && s.difficulty < Campaign.DIFFICULTIES_FR.length
                                ? (french ? Campaign.DIFFICULTIES_FR : Campaign.DIFFICULTIES_EN)[s.difficulty] : "" + s.difficulty,
                        s.wins + text(" victoires / ", " wins / ") + s.matches + text(" matchs", " matches"), 0xFF9FB4E0, null);
                if (s.hasLast) {
                    infoRow(text("Dernier match", "Last match"),
                            (s.lastWon ? text("victoire", "won") : text("défaite", "lost")) + "  " + Campaign.pretty(s.lastMap)
                                    + (s.lastEnemy.isEmpty() || s.lastEnemy.indexOf('.') >= 0 ? "" : " vs " + s.lastEnemy) + "  "
                                    + (s.lastChange >= 0 ? "+" : "") + money(s.lastChange), s.lastWon ? GOLD : 0xFFE08A7A, null);
                }
                String[] names = french ? Campaign.LADDERS_FR : Campaign.LADDERS_EN;
                final List<Campaign.Ladder> replayable = new ArrayList<Campaign.Ladder>();
                // The next match is the one of the ladder played last, while it has matches left; else of the first open ladder.
                int lastPlayed = host.prefs().getInt("tourLast_" + s.name, -1);
                Campaign.Ladder next = null;
                for (Campaign.Ladder l : s.ladders) {
                    boolean open = l.rung >= 0 && !(l.length > 0 && l.rung >= l.length);
                    if (!open) continue;
                    if (next == null || l.id == lastPlayed) next = l;
                    if (l.id == lastPlayed) break;
                }
                tourProfile = s.name;
                if (next != null) {
                    String what = Campaign.pretty(next.level) + (next.enemy.isEmpty() || next.enemy.indexOf('.') >= 0 ? "" : " vs " + next.enemy);
                    final Campaign.Ladder go = next;
                    infoRow(text("▶ Prochain match", "▶ Next match"), what, GOLD, new Runnable() {
                        @Override public void run() { playLadder(go); }
                    });
                    nextRow = rows.size() - 1;
                } else {
                    nextRow = -1;
                    infoRow(text("Prochain match", "Next match"), text("aucun (reste verrouillé)", "none (rest is locked)"),
                            0xFFE08A7A, null);
                }
                for (final Campaign.Ladder l : s.ladders) {
                    String name = l.id < names.length ? names[l.id] : "Ladder " + l.id;
                    if (l.rung < 0) {
                        infoRow(name, text("verrouillé", "locked"), 0xFF6F7FA8, null);
                        continue;
                    }
                    final boolean done = l.length > 0 && l.rung >= l.length;
                    if (l.rung > 0) replayable.add(l);
                    String value = done ? text("terminé", "completed")
                            : text("match ", "match ") + (l.rung + 1) + "/" + l.length + "  " + Campaign.pretty(l.level)
                                    + (l.prize > 0 ? "  " + money(l.entryFee) + " → " + money(l.prize) : "");
                    infoRow(l == next ? "▶ " + name : name, value, done ? 0xFF9FB4E0 : GOLD, done ? null : new Runnable() {
                        @Override public void run() { playLadder(l); }
                    });
                }
                final int replayFrom = rows.size();      // the replay rows start here: the focus goes to the next match before them
                for (final Campaign.Ladder l : replayable) {
                    String name = l.id < names.length ? names[l.id] : "Ladder " + l.id;
                    infoRow(text("Rejouer : ", "Replay: ") + name, text("matchs déjà gagnés", "matches already won"), 0xFF9FB4E0, new Runnable() {
                        @Override public void run() { replayLadder = l; show(Screen.TOUR_REPLAY); }
                    });
                }
                if (s.roster.size() > 0) {
                    StringBuilder sb = new StringBuilder();
                    for (String m : s.roster) { if (sb.length() > 0) sb.append(", "); sb.append(m); }
                    infoRow(text("Équipe", "Team roster"), sb.toString(), 0xFF9FB4E0, null);
                }
                // The focus: the next match; failing that the replay rows.
                int first = nextRow;
                if (first < 0) for (int i = replayFrom; i < rows.size(); i++) if (rows.get(i).click != null) { first = i; break; }
                if (first < 0) first = 0;
                select(first);
            }
        });
    }

    private Campaign.Ladder replayLadder;
    private String tourProfile = "";
    private int nextRow = -1;

    /** The matches of a ladder already played: one can be played again (the ladder does not move on for it). */
    private void buildTourReplay() {
        final Campaign.Ladder l = replayLadder;
        String[] names = french ? Campaign.LADDERS_FR : Campaign.LADDERS_EN;
        title.setText(text("REJOUER : ", "REPLAY: ") + (l != null && l.id < names.length ? names[l.id].toUpperCase(Locale.ROOT) : ""));
        hint.setText(text("A : rejouer ce match   B : retour   Un match rejoué ne fait pas avancer l'échelle.",
                "A: play it again   B: back   A replayed match does not move the ladder on."));
        if (l == null) { show(Screen.TOUR_HUB); return; }
        note(text("Lecture des matchs…", "Reading the matches…"));
        campaign("rungs\t" + l.id, new Answer() {
            @Override public void got(String answer) {
                rows.clear();
                list.removeAllViews();
                for (String line : answer.split("\n")) {
                    final String[] f = line.split("\t", -1);
                    if (f.length < 8 || !f[0].equals("rung")) continue;
                    final int rung = Integer.parseInt(f[1].trim());
                    String value = Campaign.pretty(f[2]) + (f[4].isEmpty() || f[4].indexOf('.') >= 0 ? "" : " vs " + f[4]);
                    infoRow((rung + 1) + "/" + l.length, value, GOLD, new Runnable() {
                        @Override public void run() { playLadder(l, rung); }
                    });
                }
                if (rows.isEmpty()) note(text("Aucun match à rejouer.", "No match to play again."));
                int first = 0;
                for (int i = 0; i < rows.size(); i++) if (rows.get(i).click != null) { first = i; break; }
                select(first);
            }
        });
    }

    private void playLadder(Campaign.Ladder l) { playLadder(l, -1); }

    private void playLadder(Campaign.Ladder l, int rung) {
        waiting(text("Préparation du match…", "Preparing the match…"));
        if (rung < 0 && !tourProfile.isEmpty()) host.prefs().edit().putInt("tourLast_" + tourProfile, l.id).apply();
        campaign("play\t" + l.id + "\t" + Campaign.hireList(host.gameRoot()) + (rung >= 0 ? "\t" + rung : ""), new Answer() {
            @Override public void got(String answer) {
                String[] f = answer.trim().split("\t");
                if (f[0].equals("ok")) {
                    host.prefs().edit().putBoolean(PREF_CAMPAIGN, true).apply();
                    dismiss();
                    host.campaignStarted();
                    return;
                }
                show(Screen.TOUR_HUB);
                String why = f.length > 1 ? f[1] : "";
                if (why.equals("funds")) failure(text("Fonds insuffisants", "Not enough funds"),
                        text("Ce match coûte " + (f.length > 2 ? "$" + f[2] : "plus") + " d'inscription : gagnez d'abord d'autres matchs.",
                                "This match costs " + (f.length > 2 ? "$" + f[2] : "more") + " to enter: win some other matches first."));
                else failure(text("Match impossible", "Could not start the match"), text("Le jeu a refusé de le lancer (", "The game refused to start it (") + why + ").");
            }
        });
    }

    // ---- the server list -------------------------------------------------------------------------

    private boolean browseInternet;
    private String browseSeen = "";
    private String browseKey;		// the server the selection is on (ip:port), kept across refreshes

    private final Runnable browsePoll = new Runnable() {
        @Override public void run() {
            if (screen != Screen.BROWSE) return;
            String data = "";
            try { data = GameActivity.nativeBrowseRows(); } catch (Throwable t) { /* bridge not loaded */ }
            if (data != null && !data.equals(browseSeen)) { browseSeen = data; fillBrowse(data); }
            ui.postDelayed(this, 600L);
        }
    };

    private void stopBrowse() {
        ui.removeCallbacks(browsePoll);
        try { GameActivity.nativeBrowseStop(); } catch (Throwable t) { /* ignore */ }
    }

    private void startBrowse() {
        browseSeen = "";
        browseKey = null;
        try { GameActivity.nativeBrowseStart(browseInternet ? 1 : 0); } catch (Throwable t) { /* ignore */ }
        ui.removeCallbacks(browsePoll);
        browsePoll.run();
    }

    private void buildBrowse() {
        title.setText(browseInternet ? text("SERVEURS INTERNET", "INTERNET SERVERS") : text("SERVEURS DU RÉSEAU LOCAL", "LOCAL NETWORK SERVERS"));
        hint.setText(text("Haut / bas : choisir   A : rejoindre   B : retour", "Up / down: choose   A: join   B: back"));
        entry(text("Actualiser", "Refresh"), true, new Runnable() { @Override public void run() { startBrowse(); } });
        startBrowse();
    }

    /** Rebuilds the list below the Refresh row from the engine's text: state line, then one tab-separated server per line. */
    private void fillBrowse(String data) {
        if (screen != Screen.BROWSE) return;
        String[] lines = data.split("\n");
        // the selection, by server
        if (selected > 0 && selected < rows.size() && rows.get(selected).key != null) browseKey = rows.get(selected).key;
        while (rows.size() > 1) { list.removeViewAt(list.getChildCount() - 1); rows.remove(rows.size() - 1); }
        String[] head = lines[0].split("\t", 2);
        String state = head[0], detail = head.length > 1 ? head[1] : "";
        if (state.equals("run") || state.equals("error") || lines.length <= 1) {
            Row r = row();
            LinearLayout v = (LinearLayout) r.view;
            v.addView(label(state.equals("run") ? (detail.isEmpty() ? text("Recherche…", "Searching…") : detail)
                    : state.equals("error") ? detail : text("Aucun serveur trouvé", "No server found"),
                    state.equals("error") ? 0xFFE08A7A : 0xFF9FB4E0, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        int restore = 0;
        // The favorites first (the list keeps its order within each group: most players, then best ping).
        final java.util.Set<String> favs = favorites();
        List<String> ordered = new ArrayList<String>();
        for (int i = 1; i < lines.length; i++) {
            String[] g = lines[i].split("\t", -1);
            if (g.length >= 9 && favs.contains(g[6] + ":" + g[7])) ordered.add(lines[i]);
        }
        for (int i = 1; i < lines.length; i++) {
            String[] g = lines[i].split("\t", -1);
            if (!(g.length >= 9 && favs.contains(g[6] + ":" + g[7]))) ordered.add(lines[i]);
        }
        for (int i = 0; i < ordered.size(); i++) {
            final String[] f = ordered.get(i).split("\t", -1);
            if (f.length < 9) continue;
            final String address = f[6] + ":" + f[7];
            Row r = row();
            r.key = address;
            LinearLayout v = (LinearLayout) r.view;
            TextView name = label((favs.contains(address) ? "\u2605 " : "") + f[0], favs.contains(address) ? GOLD : INK, false);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            v.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView map = label(f[1], 0xFF9FB4E0, false);
            map.setMaxLines(1);
            map.setEllipsize(android.text.TextUtils.TruncateAt.END);
            v.addView(map, new LinearLayout.LayoutParams(dp(250), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView players = label(f[3] + "/" + f[4], GOLD, true);
            players.setGravity(Gravity.END);
            v.addView(players, new LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView ping = label(f[5] + " ms", GOLD, true);
            ping.setGravity(Gravity.END);
            v.addView(ping, new LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT));
            final int seen = parseInt(f[3]), cap = parseInt(f[4]);
            r.click = new Runnable() { @Override public void run() { join(address, seen, cap); } };
            if (address.equals(browseKey)) restore = rows.size() - 1;
        }
        hint.setText(detailLine(state, detail));
        select(Math.min(restore, rows.size() - 1));
    }

    private java.util.Set<String> favorites() {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        for (String a : host.prefs().getString(PREF_FAVS, "").split("\n")) if (!a.trim().isEmpty()) out.add(a.trim());
        return out;
    }

    /** X on a server of the list: adds it to the favorites, or takes it out. */
    private void toggleFavorite() {
        if (screen != Screen.BROWSE || selected < 0 || selected >= rows.size()) return;
        String key = rows.get(selected).key;
        if (key == null) return;
        java.util.Set<String> favs = favorites();
        if (!favs.remove(key)) favs.add(key);
        StringBuilder sb = new StringBuilder();
        for (String a : favs) sb.append(a).append('\n');
        host.prefs().edit().putString(PREF_FAVS, sb.toString()).apply();
        browseKey = key;
        selected = 0;
        fillBrowse(browseSeen);
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return -1; }
    }

    private String detailLine(String state, String detail) {
        String keys = text("Haut / bas : choisir   A : rejoindre   X : favori   B : retour", "Up / down: choose   A: join   X: favorite   B: back");
        return detail.isEmpty() || state.equals("error") ? keys : detail + "   —   " + keys;
    }

    private void buildSettings() {
        title.setText(text("PARAMÈTRES", "SETTINGS"));
        entry(text("Joueur", "Player"), false, new Runnable() { @Override public void run() { show(Screen.PLAYER); } });
        entry(text("Affichage", "Display"), false, new Runnable() { @Override public void run() { show(Screen.VIDEO); } });
        entry(text("Audio", "Audio"), false, new Runnable() { @Override public void run() { show(Screen.AUDIO); } });
        entry(text("Jeu", "Game"), false, new Runnable() { @Override public void run() { show(Screen.GAME); } });
    }

    private void buildPlayer() {
        title.setText(text("JOUEUR", "PLAYER"));
        textRow(text("Nom du joueur", "Player name"), GameSettings.PREF_PLAYER_NAME, text("(par défaut)", "(default)"), true);
        buildSettingsRows(new GameSettings.Setting[]{GameSettings.FOV});
        // The UT2004 stats account some servers require: shown with what the game's own menu may already have saved.
        statsRow(text("Statistiques UT2004 : utilisateur", "UT2004 stats: user name"), GameSettings.PREF_STATS_USER, 4);
        statsRow(text("Statistiques UT2004 : mot de passe", "UT2004 stats: password"), GameSettings.PREF_STATS_PASS, 6);
        hint.setText(text("A : saisir   B : retour   Le nom s'applique à la prochaine partie. Le compte de statistiques sert aux serveurs qui l'exigent.",
                "A: type   B: back   The name applies to the next match. The stats account is for servers that require it."));
    }

    private void buildSettingsPage(String name, GameSettings.Setting[] settings) {
        title.setText(name);
        buildSettingsRows(settings);
        hint.setText(text("Gauche / droite : changer   B : retour   Certains réglages s'appliquent à la prochaine carte.",
                "Left / right: change   B: back   Some settings apply on the next map."));
    }

    private void buildSettingsRows(GameSettings.Setting[] settings) {
        for (final GameSettings.Setting s : settings) {
            choice(french ? s.fr : s.en, french ? s.namesFr : s.namesEn, GameSettings.index(host.prefs(), host.gameRoot(), s),
                    new IntSink() {
                        @Override public void set(int v) {
                            String value = s.values[v];
                            GameSettings.keep(host.prefs(), s, value);
                            for (String command : GameSettings.liveCommands(s, value)) host.exec(command);
                        }
                    });
        }
    }

    // ---- the map picture ------------------------------------------------------------------------

    /** Shows the picture of the chosen map behind the menu: from the cache, or asked of the engine and picked up. */
    private void updateShot() {
        ui.removeCallbacks(shotPoll);
        ui.removeCallbacks(scoresPoll);
        boolean board = inMatch && screen == Screen.MAIN;
        scoresScroll.setVisibility(board ? View.VISIBLE : View.GONE);
        if (board) {
            scoresBox.removeAllViews();
            ui.post(scoresPoll);
            previewView.setVisibility(View.GONE);
            previewName.setVisibility(View.GONE);
            return;
        }
        boolean match = (screen == Screen.QUICK || screen == Screen.HOST) && !maps.isEmpty();
        previewView.setImageDrawable(null);
        previewView.setVisibility(match ? View.VISIBLE : View.GONE);
        previewName.setVisibility(match ? View.VISIBLE : View.GONE);
        // On a match screen the picture follows the chosen map; elsewhere it is the current backdrop (see rotateBackdrop).
        if (!match && shotName != null && backdropShown) return;
        shotName = backdropMap(match);
        if (shotName == null) return;
        if (match) previewName.setText(prettyNames(java.util.Collections.singletonList(shotName))[0]);
        requestShot();
    }

    private boolean backdropShown;

    private void requestShot() {
        File file = MapShots.cacheFile(activity, shotName);
        if (!file.isFile()) {
            // The engine reads the picture from the map's own LevelSummary.
            try { GameActivity.nativeExportTexture("summary:" + shotName, file.getAbsolutePath()); } catch (Throwable t) { return; }
        }
        shotTries = 0;
        shotPoll.run();
    }

    private ImageView backdropView() {
        ImageView v = new ImageView(activity);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setAlpha(0f);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(14f, 14f, android.graphics.Shader.TileMode.CLAMP));
        }
        return v;
    }

    /** Shows a picture by fading it in over the current one (about a second and a half: gentle, not a flash). */
    private void setBackdrop(Bitmap bitmap) {
        final ImageView in = shotBack, out = shotView;
        in.setImageBitmap(bitmap);
        in.animate().cancel();
        out.animate().cancel();
        in.setAlpha(0f);
        in.animate().alpha(1f).setDuration(1500L).start();
        out.animate().alpha(0f).setDuration(1500L).start();
        shotView = in;
        shotBack = out;
        backdropShown = true;
    }

    private List<String> allMaps;

    /** Every playable map of the game folder, for the changing backdrop. */
    private List<String> playableMaps() {
        if (allMaps != null) return allMaps;
        List<String> out = new ArrayList<String>();
        String[] names = new File(host.gameRoot(), "Maps").list();
        if (names != null) {
            for (String n : names) {
                String l = n.toLowerCase(Locale.ROOT);
                if (l.endsWith(".ut2") && (l.startsWith("dm-") || l.startsWith("ctf-") || l.startsWith("br-")
                        || l.startsWith("dom-") || l.startsWith("as-") || l.startsWith("ons-")))
                    out.add(n.substring(0, n.length() - 4));
            }
        }
        return allMaps = out;
    }

    private static final long BACKDROP_MS = 12000L;
    private final java.util.Random random = new java.util.Random();

    /** Every so often, away from the match screens, another map's picture fades in behind the menu. */
    private final Runnable rotateBackdrop = new Runnable() {
        @Override public void run() {
            ui.postDelayed(this, BACKDROP_MS);
            if (screen == Screen.QUICK || screen == Screen.HOST) return;
            List<String> all = playableMaps();
            if (all.size() < 2) return;
            String next;
            do { next = all.get(random.nextInt(all.size())); } while (next.equals(shotName));
            shotName = next;
            requestShot();
        }
    };

    private String shotName;

    private String backdropMap(boolean match) {
        if (match) return maps.get(Math.max(0, Math.min(maps.size() - 1, map)));
        String last = host.prefs().getString(PREF_MAP, null);
        if (last != null && new File(new File(host.gameRoot(), "Maps"), last + ".ut2").isFile()) return last;
        return maps.isEmpty() ? null : maps.get(0);
    }

    private final Runnable shotPoll = new Runnable() {
        @Override public void run() {
            if (shotName == null) return;
            File file = MapShots.cacheFile(activity, shotName);
            if (file.isFile() && file.length() > 54) {
                Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bitmap != null) {
                    setBackdrop(bitmap);
                    if (previewView.getVisibility() == View.VISIBLE) previewView.setImageBitmap(bitmap);
                    return;
                }
            }
            // The engine writes it on its next tick: look again a few times.
            if (++shotTries < 60) ui.postDelayed(this, 250L);
        }
    };

    // ---- starting a match -----------------------------------------------------------------------

    private void startMatch(boolean hosted) {
        if (maps.isEmpty()) return;
        String[] t = TYPES[type];
        String mapName = maps.get(Math.max(0, Math.min(maps.size() - 1, map)));
        SharedPreferences p = host.prefs();
        p.edit().putInt(PREF_TYPE, type).putString(PREF_MAP, mapName).putInt(PREF_BOTS, bots).putInt(PREF_SKILL, skill)
                .putInt(PREF_MAXPLAYERS, maxPlayers).putInt(PREF_SCORE, score).putInt(PREF_TIME, minutes).apply();
        // The map first (the engine takes it as the URL), then the game's options.
        StringBuilder url = new StringBuilder("open ").append(mapName).append("?Game=").append(t[2])
                .append("?bAutoNumBots=False?NumBots=").append(bots)
                .append("?GameDifficulty=").append(skill).append(".0?bPlayerMustBeReady=False?QuickStart=True");
        if (hosted) {
            url.append("?listen?MaxPlayers=").append(MAX_PLAYERS[maxPlayers]);
            if (SCORES[score] > 0) url.append("?GoalScore=").append(SCORES[score]);
            if (MINUTES[minutes] > 0) url.append("?TimeLimit=").append(MINUTES[minutes]);
            String password = p.getString(PREF_PASSWORD, "");
            if (!password.isEmpty()) url.append("?GamePassword=").append(password);
        }
        host.exec(url.toString());
        dismiss();
    }

    private void join(String address) { join(address, -1, -1); }

    private void join(String address, int players, int max) {
        address = address.trim();
        if (address.isEmpty()) return;
        SharedPreferences p = host.prefs();
        String password = p.getString(PREF_PASSWORD, "");
        rememberAddress(address);
        dismiss();
        host.joinServer(address, password, players, max);
    }

    private List<String> recentAddresses() {
        List<String> out = new ArrayList<String>();
        for (String a : host.prefs().getString(PREF_RECENT, "").split("\n")) if (!a.trim().isEmpty()) out.add(a.trim());
        return out;
    }

    private void rememberAddress(String address) {
        List<String> all = recentAddresses();
        all.remove(address);
        all.add(0, address);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(5, all.size()); i++) sb.append(all.get(i)).append('\n');
        host.prefs().edit().putString(PREF_RECENT, sb.toString()).apply();
    }

    /** The maps this game type plays: the .ut2 files of the game folder's Maps with its prefix, in name order. */
    private void loadMaps(String preferred) {
        List<String> found = new ArrayList<String>();
        String[] names = new File(host.gameRoot(), "Maps").list();
        String prefix = TYPES[type][3].toLowerCase(Locale.ROOT);
        if (names != null) {
            for (String n : names) {
                String lower = n.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".ut2") && lower.startsWith(prefix)) found.add(n.substring(0, n.length() - 4));
            }
        }
        java.util.Collections.sort(found, String.CASE_INSENSITIVE_ORDER);
        maps = found;
        map = preferred != null ? Math.max(0, maps.indexOf(preferred)) : 0;
    }

    /** DM-1on1-Albatross -> 1on1 Albatross, for display; the real name goes to the engine. */
    private static String[] prettyNames(List<String> names) {
        String[] out = new String[names.size()];
        for (int i = 0; i < out.length; i++) {
            String n = names.get(i);
            int dash = n.indexOf('-');
            out[i] = (dash > 0 && dash < 5 ? n.substring(dash + 1) : n).replace('-', ' ').replace('_', ' ');
        }
        return out;
    }

    private static String[] numbers(int from, int to, int step, String unit) {
        List<String> out = new ArrayList<String>();
        for (int v = from; v <= to; v += step) out.add(v + unit);
        return out.toArray(new String[0]);
    }

    private static String[] numbers(int[] values) {
        String[] out = new String[values.length];
        for (int i = 0; i < out.length; i++) out[i] = String.valueOf(values[i]);
        return out;
    }

    private static String[] withZero(int[] values, String zero, String unit) {
        String[] out = new String[values.length];
        for (int i = 0; i < out.length; i++) out[i] = values[i] == 0 ? zero : values[i] + unit;
        return out;
    }

    // ---- rows -----------------------------------------------------------------------------------

    private interface IntSink { void set(int value); }

    private StateListDrawable plate() {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable on = new GradientDrawable();
        on.setColor(0xFF23497F);
        on.setStroke(dp(2), GOLD);
        on.setCornerRadius(dp(6));
        GradientDrawable idle = new GradientDrawable();
        idle.setColor(0x80102A52);
        idle.setCornerRadius(dp(6));
        s.addState(new int[]{android.R.attr.state_selected}, on);
        s.addState(new int[]{android.R.attr.state_pressed}, on);
        s.addState(new int[]{}, idle);
        return s;
    }

    private Row row() {
        final Row r = new Row();
        LinearLayout v = new LinearLayout(activity);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setBackground(plate());
        v.setPadding(dp(8), 0, dp(18), 0);
        v.setClipChildren(false);
        v.setDefaultFocusHighlightEnabled(false);
        // The game's emblem, which turns on the selected row (the slot is kept on the others so the text never moves).
        ImageView emblem = new ImageView(activity);
        emblem.setImageResource(R.drawable.ic_launcher_foreground);
        emblem.setScaleType(ImageView.ScaleType.FIT_CENTER);
        emblem.setCameraDistance(dp(900) * 1f);
        emblem.setVisibility(View.INVISIBLE);
        emblem.setScaleX(1.5f);
        emblem.setScaleY(1.5f);
        LinearLayout.LayoutParams emblemParams = new LinearLayout.LayoutParams(dp(44), dp(44));
        emblemParams.rightMargin = dp(34);
        v.addView(emblem, emblemParams);
        r.emblem = emblem;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(5);
        list.addView(v, lp);
        r.view = v;
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                select(rows.indexOf(r));
                if (r.click != null) r.click.run();
            }
        });
        rows.add(r);
        return r;
    }

    private TextView label(String s, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        t.setMaxLines(2);
        t.setTypeface(Typeface.create("sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL));
        return t;
    }

    private void entry(String name, boolean accent, Runnable action) {
        Row r = row();
        ((LinearLayout) r.view).addView(label(name, accent ? GOLD : INK, accent),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.click = action;
    }

    /** A row whose value changes with left and right (or a tap on its arrows). */
    private void choice(String name, final String[] values, int initial, final IntSink sink) {
        final Row r = row();
        LinearLayout v = (LinearLayout) r.view;
        v.addView(label(name, INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final int[] index = {Math.max(0, Math.min(values.length - 1, initial))};
        final TextView left = label("◀", GOLD, true), right = label("▶", GOLD, true);
        final TextView value = label(values[index[0]], GOLD, true);
        value.setGravity(Gravity.CENTER);
        left.setPadding(dp(12), dp(8), dp(12), dp(8));
        right.setPadding(dp(12), dp(8), dp(12), dp(8));
        v.addView(left);
        if (android.os.Build.VERSION.SDK_INT >= 26) value.setAutoSizeTextTypeUniformWithConfiguration(10, 17, 1, TypedValue.COMPLEX_UNIT_SP);
        v.addView(value, new LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT));
        v.addView(right);
        final Runnable previous = new Runnable() {
            @Override public void run() {
                index[0] = (index[0] + values.length - 1) % values.length;
                value.setText(values[index[0]]);
                sink.set(index[0]);
            }
        };
        final Runnable next = new Runnable() {
            @Override public void run() {
                index[0] = (index[0] + 1) % values.length;
                value.setText(values[index[0]]);
                sink.set(index[0]);
            }
        };
        left.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { select(rows.indexOf(r)); previous.run(); }
        });
        right.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { select(rows.indexOf(r)); next.run(); }
        });
        r.click = next;
        r.left = previous;
        r.right = next;
    }

    /** A row that shows a saved text and opens Android's keyboard to change it. */
    private void textRow(final String name, final String pref, final String empty, final boolean noSpaces) {
        final Row r = row();
        LinearLayout v = (LinearLayout) r.view;
        v.addView(label(name, INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = label("", GOLD, true);
        value.setGravity(Gravity.END);
        value.setSingleLine(true);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.addView(value, new LinearLayout.LayoutParams(dp(170), ViewGroup.LayoutParams.WRAP_CONTENT));
        refreshText(value, pref, empty);
        r.click = new Runnable() {
            @Override public void run() {
                final EditText edit = new EditText(activity);
                edit.setSingleLine(true);
                edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
                edit.setInputType(InputType.TYPE_CLASS_TEXT);
                edit.setText(host.prefs().getString(pref, ""));
                edit.setSelection(edit.getText().length());
                new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle(name)
                        .setView(edit)
                        .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                String t = edit.getText().toString().trim();
                                if (noSpaces) t = t.replace(" ", "");
                                host.prefs().edit().putString(pref, t).apply();
                                refreshText(value, pref, empty);
                                // The name takes effect in the running game too.
                                if (pref.equals(GameSettings.PREF_PLAYER_NAME) && !t.isEmpty()) host.exec("setname " + t);
                            }
                        })
                        .setNegativeButton(text("Annuler", "Cancel"), null)
                        .show();
            }
        };
    }

    /** A stats-account field: user name or password, with a minimum length; applied to the running game when it is valid. */
    private void statsRow(final String name, final String pref, final int minimum) {
        final Row r = row();
        LinearLayout v = (LinearLayout) r.view;
        v.addView(label(name, INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final boolean secret = pref.equals(GameSettings.PREF_STATS_PASS);
        final TextView value = label("", GOLD, true);
        value.setGravity(Gravity.END);
        value.setSingleLine(true);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.addView(value, new LinearLayout.LayoutParams(dp(170), ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable show = new Runnable() {
            @Override public void run() {
                String t = GameSettings.statsValue(host.prefs(), host.gameRoot(), pref);
                value.setText(t.isEmpty() ? text("(non défini)", "(not set)") : secret ? "••••••" : t);
            }
        };
        show.run();
        r.click = new Runnable() {
            @Override public void run() {
                final EditText edit = new EditText(activity);
                edit.setSingleLine(true);
                edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
                edit.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT);
                edit.setText(GameSettings.statsValue(host.prefs(), host.gameRoot(), pref));
                edit.setSelection(edit.getText().length());
                new AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle(name)
                        .setMessage(text(minimum + " caractères au minimum, sans espace.", minimum + " characters at least, no spaces."))
                        .setView(edit)
                        .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                String t = edit.getText().toString().trim().replace(" ", "");
                                if (!t.isEmpty() && t.length() < minimum) return;     // too short: the game would refuse it
                                host.prefs().edit().putString(pref, t).apply();
                                show.run();
                                String u = GameSettings.statsValue(host.prefs(), host.gameRoot(), GameSettings.PREF_STATS_USER);
                                String p = GameSettings.statsValue(host.prefs(), host.gameRoot(), GameSettings.PREF_STATS_PASS);
                                for (String c : GameSettings.statsCommands(u, p)) host.exec(c);
                            }
                        })
                        .setNegativeButton(text("Annuler", "Cancel"), null)
                        .show();
            }
        };
    }

    private void refreshText(TextView value, String pref, String empty) {
        String t = host.prefs().getString(pref, "");
        boolean password = pref.equals(PREF_PASSWORD);
        value.setText(t.isEmpty() ? empty : (password ? "••••••" : t));
    }

    // ---- selection and pad ----------------------------------------------------------------------

    private void select(int i) {
        if (rows.isEmpty()) return;
        selected = Math.max(0, Math.min(rows.size() - 1, i));
        for (int k = 0; k < rows.size(); k++) {
            Row row = rows.get(k);
            row.view.setSelected(k == selected);
            row.emblem.setVisibility(k == selected ? View.VISIBLE : View.INVISIBLE);
            scrollLongText(row.view, k == selected);
        }
        spinEmblem(rows.get(selected).emblem);
        final View v = rows.get(selected).view;
        scroll.post(new Runnable() {
            @Override public void run() {
                // The rows may have been rebuilt since (the server list refills while it is shown): then this one is gone.
                if (v.getParent() != list) return;
                Rect r = new Rect();
                v.getDrawingRect(r);
                list.offsetDescendantRectToMyCoords(v, r);
                scroll.requestChildRectangleOnScreen(list, r, false);
            }
        });
    }

    /** A one-line text that is cut off ("…") scrolls on the selected row, so it can be read in full. */
    private void scrollLongText(View row, boolean on) {
        if (!(row instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) row;
        for (int c = 0; c < g.getChildCount(); c++) {
            View v = g.getChildAt(c);
            if (!(v instanceof TextView) || ((TextView) v).getMaxLines() != 1) continue;
            TextView t = (TextView) v;
            t.setEllipsize(on ? android.text.TextUtils.TruncateAt.MARQUEE : android.text.TextUtils.TruncateAt.END);
            if (on) { t.setMarqueeRepeatLimit(-1); t.setHorizontallyScrolling(true); t.setSelected(true); }
            else t.setHorizontallyScrolling(false);
        }
    }

    private android.animation.ObjectAnimator spin;

    /** Turns the emblem about its vertical axis, forever, on the selected row only. */
    private void spinEmblem(ImageView emblem) {
        if (spin != null) spin.cancel();
        for (Row row : rows) row.emblem.setRotationY(0f);
        spin = android.animation.ObjectAnimator.ofFloat(emblem, View.ROTATION_Y, 0f, 360f);
        spin.setDuration(2400L);
        spin.setInterpolator(new android.view.animation.LinearInterpolator());
        spin.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        spin.start();
    }

    @Override public void dismiss() {
        if (spin != null) spin.cancel();
        ui.removeCallbacks(shotPoll);
        ui.removeCallbacks(scoresPoll);
        ui.removeCallbacks(rotateBackdrop);
        if (screen == Screen.BROWSE) stopBrowse();
        super.dismiss();
    }

    private void back() {
        backing = true;
        switch (screen) {
            case MAIN:
                backing = false;
                if (inMatch) { host.resume(); dismiss(); }
                break;
            case PLAYER: case AUDIO: case VIDEO: case GAME: show(Screen.SETTINGS); break;
            case BROWSE: show(Screen.JOIN); break;
            case TUTORIALS: show(Screen.SOLO); break;
            case TOUR: show(Screen.SOLO); break;
            case TOUR_NEW: case TOUR_DELETE: show(Screen.TOUR); break;
            case TOUR_REPLAY: show(Screen.TOUR_HUB); break;
            case TOUR_HUB:
                host.prefs().edit().putBoolean(PREF_CAMPAIGN, false).apply();
                campaign("close", null);
                show(Screen.TOUR);
                break;
            default: show(Screen.MAIN); break;
        }
    }

    /** A move from the D-pad, the stick or the keys. */
    private void navigate(int code) {
        if (rows.isEmpty()) return;
        Row r = rows.get(selected);
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: select((selected + rows.size() - 1) % rows.size()); break;
            case KeyEvent.KEYCODE_DPAD_DOWN: select((selected + 1) % rows.size()); break;
            case KeyEvent.KEYCODE_DPAD_LEFT: if (r.left != null) r.left.run(); break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (r.right != null) r.right.run(); break;
            default: break;
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) navigate(code);
                return true;
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (down && event.getRepeatCount() == 0 && !rows.isEmpty()) {
                    Row r = rows.get(selected);
                    if (r.click != null) r.click.run();
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BACK:
                if (down && event.getRepeatCount() == 0) back();
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                if (down && event.getRepeatCount() == 0) toggleFavorite();
                return true;
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_BUTTON_SELECT:
                if (code == KeyEvent.KEYCODE_BUTTON_START) startHeld = down; else selectHeld = down;
                if (down && startHeld && selectHeld) {
                    startHeld = selectHeld = false;
                    host.openAndroidSettings();   // this menu stays behind: no flash of the official one
                }
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }

    private boolean startHeld, selectHeld;
    private int axisDirection;
    private long lastAxis;

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK)
            return super.dispatchGenericMotionEvent(event);
        float x = event.getAxisValue(MotionEvent.AXIS_HAT_X), y = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
        if (Math.abs(x) < .5f && Math.abs(y) < .5f) { x = event.getAxisValue(MotionEvent.AXIS_X); y = event.getAxisValue(MotionEvent.AXIS_Y); }
        int key = Math.abs(y) >= Math.abs(x) && Math.abs(y) > .6f ? (y < 0 ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN)
                : Math.abs(x) > .6f ? (x < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT) : 0;
        if (key == 0) {
            axisDirection = 0;
        } else if (axisDirection != key || event.getEventTime() - lastAxis > 260) {
            axisDirection = key;
            lastAxis = event.getEventTime();
            navigate(key);
        }
        return true;
    }
}
