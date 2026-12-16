package com.ut2004.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The console menu: the game's menu for a pad or a finger, in place of the official one, which wants a mouse. Big
 * entries, the D-pad moves, A picks, left and right change a value, B goes back. It starts matches with the engine's
 * own {@code open <map>?Game=...} command ({@link GameActivity#nativeExec}), so what it offers is what the game plays.
 * The official menu stays available: an entry switches to it, and so does the Android settings menu.
 */
final class ConsoleMenu extends Dialog {
    interface Host {
        /** Back to the game: closes the official menu behind this one. */
        void resume();
        void exec(String command);
        void openAndroidSettings();
        /** Leaves the console menu for the official one, for good until the settings menu says otherwise. */
        void useOfficialMenu();
        void quitGame();
        File gameRoot();
        SharedPreferences prefs();
    }

    static final String PREF_ENABLED = "consoleMenu";
    private static final String PREF_TYPE = "consoleType", PREF_MAP = "consoleMap", PREF_BOTS = "consoleBots",
            PREF_SKILL = "consoleSkill";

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

    private static final int GOLD = 0xFFF2B82E, INK = 0xFFEAF1FF, MUTED = 0xFF8FA6C4, PANEL = 0xF0101B33;

    private final Activity activity;
    private final Host host;
    private final boolean french, inMatch;
    private final float density;
    private LinearLayout list;
    private TextView title, hint;
    private boolean quick;

    // The quick match choices.
    private int type, map, bots, skill;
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
        a.dimAmount = 0.72f;
        // The game behind the menu, blurred and dimmed (Android 12 and later; elsewhere it is only dimmed).
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            a.setBlurBehindRadius(34);
        }
        a.windowAnimations = 0;
        window.setAttributes(a);

        FrameLayout frame = new FrameLayout(activity);
        frame.setFitsSystemWindows(true);

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setStroke(dp(2), GOLD);
        bg.setCornerRadius(dp(10));
        panel.setBackground(bg);
        panel.setPadding(dp(26), dp(18), dp(26), dp(14));
        int width = Math.min(dp(620), activity.getResources().getDisplayMetrics().widthPixels - dp(40));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        frame.addView(panel, pl);

        TextView brand = new TextView(activity);
        brand.setText("UNREAL TOURNAMENT 2004");
        brand.setTextColor(GOLD);
        brand.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        brand.setGravity(Gravity.CENTER);
        panel.addView(brand);

        title = new TextView(activity);
        title.setTextColor(MUTED);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(2), 0, dp(10));
        panel.addView(title);

        // As tall as its rows, up to what the screen leaves under the title and above the hint.
        final int maxHeight = activity.getResources().getDisplayMetrics().heightPixels - dp(150);
        ScrollView scroll = new ScrollView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
            }
        };
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        hint = new TextView(activity);
        hint.setTextColor(MUTED);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, 0);
        panel.addView(hint);

        setContentView(frame);
        showMain();
    }

    // ---- screens --------------------------------------------------------------------------------

    private void showMain() {
        quick = false;
        title.setText(inMatch ? text("PAUSE", "PAUSED") : text("MENU PRINCIPAL", "MAIN MENU"));
        hint.setText(text("Croix : choisir   A : valider   B : retour", "D-pad: choose   A: select   B: back"));
        list.removeAllViews();
        if (inMatch) {
            entry(text("Reprendre la partie", "Resume the match"), true, new Runnable() {
                @Override public void run() { host.resume(); dismiss(); }
            });
        }
        entry(text("Partie rapide", "Quick match"), !inMatch, new Runnable() {
            @Override public void run() { showQuick(); }
        });
        if (inMatch) {
            entry(text("Quitter la partie", "Leave the match"), false, new Runnable() {
                @Override public void run() { host.exec("disconnect"); dismiss(); }
            });
        }
        entry(text("Réglages de l'appli", "App settings"), false, new Runnable() {
            @Override public void run() { dismiss(); host.openAndroidSettings(); }
        });
        entry(text("Menu officiel du jeu", "Official game menu"), false, new Runnable() {
            @Override public void run() { host.useOfficialMenu(); dismiss(); }
        });
        entry(text("Quitter le jeu", "Quit the game"), false, new Runnable() {
            @Override public void run() { dismiss(); host.quitGame(); }
        });
        focusFirst();
    }

    private void showQuick() {
        quick = true;
        title.setText(text("PARTIE RAPIDE", "QUICK MATCH"));
        hint.setText(text("Gauche / droite : changer   A : valider   B : retour", "Left / right: change   A: select   B: back"));
        list.removeAllViews();
        String[] typeNames = new String[TYPES.length];
        for (int i = 0; i < TYPES.length; i++) typeNames[i] = french ? TYPES[i][0] : TYPES[i][1];
        choice(text("Type de jeu", "Game type"), typeNames, type, new IntSink() {
            @Override public void set(int v) { type = v; loadMaps(null); showQuick(); selectRow(0); }
        });
        String[] mapNames = maps.isEmpty() ? new String[]{text("(aucune carte)", "(no map)")} : maps.toArray(new String[0]);
        choice(text("Carte", "Map"), prettyNames(mapNames), map, new IntSink() {
            @Override public void set(int v) { map = v; }
        });
        String[] botNames = new String[17];
        for (int i = 0; i <= 16; i++) botNames[i] = String.valueOf(i);
        choice(text("Bots", "Bots"), botNames, bots, new IntSink() {
            @Override public void set(int v) { bots = v; }
        });
        choice(text("Difficulté", "Skill"), french ? SKILLS_FR : SKILLS_EN, skill, new IntSink() {
            @Override public void set(int v) { skill = v; }
        });
        entry(text("Lancer la partie", "Start the match"), true, new Runnable() {
            @Override public void run() { startMatch(); }
        });
        entry(text("Retour", "Back"), false, new Runnable() {
            @Override public void run() { showMain(); }
        });
        focusFirst();
    }

    private void startMatch() {
        if (maps.isEmpty()) return;
        String[] t = TYPES[type];
        String mapName = maps.get(Math.max(0, Math.min(maps.size() - 1, map)));
        host.prefs().edit().putInt(PREF_TYPE, type).putString(PREF_MAP, mapName).putInt(PREF_BOTS, bots)
                .putInt(PREF_SKILL, skill).apply();
        // The map first (UGameEngine::Init and travel take it as the URL), then the game's options.
        host.exec("open " + mapName + "?Game=" + t[2] + "?bAutoNumBots=False?NumBots=" + bots
                + "?GameDifficulty=" + skill + ".0?bPlayerMustBeReady=False?QuickStart=True");
        dismiss();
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
    private static String[] prettyNames(String[] names) {
        String[] out = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            String n = names[i];
            int dash = n.indexOf('-');
            out[i] = (dash > 0 && dash < 5 ? n.substring(dash + 1) : n).replace('-', ' ').replace('_', ' ');
        }
        return out;
    }

    // ---- rows -----------------------------------------------------------------------------------

    private interface IntSink { void set(int value); }

    private StateListDrawable plate() {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(0xFF23497F);
        focused.setStroke(dp(2), GOLD);
        focused.setCornerRadius(dp(6));
        GradientDrawable idle = new GradientDrawable();
        idle.setColor(0xFF152847);
        idle.setCornerRadius(dp(6));
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{android.R.attr.state_pressed}, focused);
        s.addState(new int[]{}, idle);
        return s;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(activity);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setFocusable(true);
        r.setClickable(true);
        r.setBackground(plate());
        r.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.topMargin = dp(6);
        list.addView(r, lp);
        return r;
    }

    private TextView label(String s, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        t.setTypeface(Typeface.create("sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL));
        return t;
    }

    private void entry(String name, boolean accent, final Runnable action) {
        LinearLayout r = row();
        TextView t = label(name, accent ? GOLD : INK, accent);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { action.run(); }
        });
    }

    /** A row whose value changes with left and right (or a tap on its arrows). */
    private void choice(String name, final String[] values, final int initial, final IntSink sink) {
        final LinearLayout r = row();
        r.setTag("choice");
        TextView t = label(name, INK, false);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final int[] index = {Math.max(0, Math.min(values.length - 1, initial))};
        final TextView left = label("◀", GOLD, true), right = label("▶", GOLD, true);
        final TextView value = label(values[index[0]], GOLD, true);
        value.setGravity(Gravity.CENTER);
        left.setPadding(dp(12), dp(8), dp(12), dp(8));
        right.setPadding(dp(12), dp(8), dp(12), dp(8));
        r.addView(left);
        r.addView(value, new LinearLayout.LayoutParams(dp(210), ViewGroup.LayoutParams.WRAP_CONTENT));
        r.addView(right);
        final Runnable[] step = new Runnable[2]; // 0: previous, 1: next
        step[0] = new Runnable() { @Override public void run() { change(-1); } private void change(int d) {
            index[0] = (index[0] + d + values.length) % values.length; value.setText(values[index[0]]); sink.set(index[0]); } };
        step[1] = new Runnable() { @Override public void run() { change(1); } private void change(int d) {
            index[0] = (index[0] + d + values.length) % values.length; value.setText(values[index[0]]); sink.set(index[0]); } };
        left.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { step[0].run(); } });
        right.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { step[1].run(); } });
        r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { step[1].run(); } });
        r.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) { step[0].run(); return true; }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { step[1].run(); return true; }
                return false;
            }
        });
    }

    private void focusFirst() {
        if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
    }

    private void selectRow(int i) {
        if (i < list.getChildCount()) list.getChildAt(i).requestFocus();
    }

    // ---- pad ------------------------------------------------------------------------------------

    private void back() {
        if (quick) showMain();
        else if (inMatch) { host.resume(); dismiss(); }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        // In touch mode nothing has the focus yet: the first pad key only shows it, on the first entry.
        if (down && getCurrentFocus() == null && code != KeyEvent.KEYCODE_BUTTON_B && code != KeyEvent.KEYCODE_BACK
                && list != null && list.getChildCount() > 0) {
            View first = list.getChildAt(0);
            first.setFocusableInTouchMode(true);
            first.requestFocus();
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK) {
            if (!down && !event.isCanceled()) back();
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_A) {
            if (!down && !event.isCanceled()) {
                View f = getCurrentFocus();
                if (f != null) f.performClick();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_START || code == KeyEvent.KEYCODE_BUTTON_SELECT) return true;
        return super.dispatchKeyEvent(event);
    }

    private int axisDirection;
    private long lastAxis;

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK)
            return super.dispatchGenericMotionEvent(event);
        float x = event.getAxisValue(MotionEvent.AXIS_HAT_X), y = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
        if (Math.abs(x) < .5f && Math.abs(y) < .5f) { x = event.getAxisValue(MotionEvent.AXIS_X); y = event.getAxisValue(MotionEvent.AXIS_Y); }
        int key = Math.abs(y) >= Math.abs(x) && Math.abs(y) > .6f ? (y < 0 ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN)
                : Math.abs(x) > .6f ? (x < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT) : 0;
        if (key == 0) axisDirection = 0;
        else if (axisDirection != key || event.getEventTime() - lastAxis > 220) {
            axisDirection = key;
            lastAxis = event.getEventTime();
            dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
            dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
        }
        return true;
    }
}
