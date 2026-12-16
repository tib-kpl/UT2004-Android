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
        SharedPreferences prefs();
    }

    static final String PREF_ENABLED = "consoleMenu";
    private static final String PREF_TYPE = "consoleType", PREF_MAP = "consoleMap", PREF_BOTS = "consoleBots",
            PREF_SKILL = "consoleSkill", PREF_MAXPLAYERS = "consoleMaxPlayers", PREF_SCORE = "consoleScore",
            PREF_TIME = "consoleTime", PREF_PASSWORD = "consolePassword", PREF_ADDRESS = "consoleAddress",
            PREF_RECENT = "consoleRecent";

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

    private enum Screen { MAIN, QUICK, HOST, JOIN, SETTINGS, PLAYER, AUDIO, VIDEO, GAME }

    /** One line of the menu: what a tap or A does, and what left and right do. */
    private static final class Row {
        View view;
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

        // The touch way to the app's menu, where the official menu comes back: the screen's own gear is under this window.
        TextView gear = new TextView(activity);
        gear.setText("⚙");
        gear.setTextColor(0xCCFFFFFF);
        gear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        gear.setGravity(Gravity.CENTER);
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismiss(); host.openAndroidSettings(); }
        });
        FrameLayout.LayoutParams gearParams = new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP | Gravity.END);
        gearParams.topMargin = dp(10);
        gearParams.rightMargin = dp(14);
        frame.addView(gear, gearParams);

        setContentView(frame);
        show(Screen.MAIN);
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

    private void show(Screen s) {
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
                @Override public void run() { host.showOfficialMenuOnce(); dismiss(); }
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
                @Override public void run() { host.showOfficialMenuOnce(); dismiss(); }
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
        textRow(text("Adresse du serveur", "Server address"), PREF_ADDRESS, text("(ex. 192.168.1.20:7777)", "(e.g. 192.168.1.20:7777)"), true);
        textRow(text("Mot de passe", "Password"), PREF_PASSWORD, text("(aucun)", "(none)"), false);
        entry(text("Rejoindre", "Join"), true, new Runnable() {
            @Override public void run() { join(host.prefs().getString(PREF_ADDRESS, "")); }
        });
        for (final String address : recentAddresses()) {
            entry(address, false, new Runnable() { @Override public void run() { join(address); } });
        }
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
        hint.setText(text("A : saisir   B : retour   Le nom s'applique à la prochaine partie.", "A: type   B: back   The name applies to the next match."));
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

    private void join(String address) {
        address = address.trim();
        if (address.isEmpty()) return;
        SharedPreferences p = host.prefs();
        String password = p.getString(PREF_PASSWORD, "");
        host.exec("open " + address + (password.isEmpty() ? "" : "?password=" + password));
        rememberAddress(address);
        dismiss();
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
        }
        spinEmblem(rows.get(selected).emblem);
        final View v = rows.get(selected).view;
        scroll.post(new Runnable() {
            @Override public void run() {
                Rect r = new Rect();
                v.getDrawingRect(r);
                list.offsetDescendantRectToMyCoords(v, r);
                scroll.requestChildRectangleOnScreen(list, r, false);
            }
        });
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
        ui.removeCallbacks(rotateBackdrop);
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
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_BUTTON_SELECT:
                if (code == KeyEvent.KEYCODE_BUTTON_START) startHeld = down; else selectHeld = down;
                if (down && startHeld && selectHeld) {
                    startHeld = selectHeld = false;
                    dismiss();
                    host.openAndroidSettings();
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
