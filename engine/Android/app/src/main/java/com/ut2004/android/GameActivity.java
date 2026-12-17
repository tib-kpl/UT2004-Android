package com.ut2004.android;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.io.InputStream;
import java.util.Locale;

import org.libsdl.app.SDLActivity;

/**
 * UT2004 game process (SDL), launched by MainActivity in the ":game" process. Before SDL starts
 * SDL_main we set the engine's basedir env + cwd so it reads the game folder the launcher chose: the
 * app's internal copy, or a UT2004 folder on shared storage read in place.
 *
 * Touch input: after SDL builds its surface a full-screen {@link Ut2004TouchOverlayView} is laid
 * on top. It draws the on-screen controls and, during gameplay, feeds the engine through the JNI
 * funcs below (implemented in SDL2Drv/Src/SDL2Viewport.cpp). While a menu is up it disables itself
 * and lets touches fall through to SDL's touch->mouse tap-to-click. The switch is the engine's own
 * mouse state, published via {@link #nativeIsMenuVisible()}.
 */
public class GameActivity extends SDLActivity {
    private static final String TAG = "UT2004";
    private static boolean bridgeLoaded = false;

    // Storage-mode selection. MainActivity's launcher puts one of these on the launch Intent;
    // resolveDataRoot() reads it (before super.onCreate) to pick which tree to boot.
    //   internal = app-private /data (getFilesDir()/UT2004) -- fast, non-FUSE, but wiped on uninstall.
    //   external = the slow FUSE tree (/sdcard/UT2004 or a physical SD card) -- the complete game.
    static final String EXTRA_STORAGE_MODE = "com.ut2004.android.STORAGE_MODE";
    static final String MODE_INTERNAL = "internal";
    static final String MODE_EXTERNAL = "external";

    /**
     * Extra engine command line, whitespace-separated, placed before CPUSPEED: the Android
     * equivalent of the desktop command line (a travel URL such as
     * {@code ONS-Torlan?Game=Onslaught.ONSOnslaughtGame?...}), so a scripted run can start a map:
     *
     *   adb shell am start -n com.ut2004.android/.MainActivity \
     *       --es com.ut2004.android.ARGS 'ONS-Dria?Game=Onslaught.ONSOnslaughtGame?bAutoNumBots=True'
     *
     * MainActivity forwards it to this process; its 10-second auto-start countdown then needs no
     * touch, so the whole run is one adb command. GameActivity itself is not exported (manifest),
     * so the Intent goes to MainActivity; an `am start` aimed straight here is refused.
     */
    static final String EXTRA_ARGS = "com.ut2004.android.ARGS";

    /**
     * The touch move stick (the launcher's settings), in dp: full tilt at this drag from where the finger is held,
     * 4 to 60, and the dead zone for a resting finger, 0 to 10 and below full tilt. Absent: the defaults.
     */
    static final String EXTRA_MOVE_FULL_TILT_DP = "com.ut2004.android.MOVE_FULL_TILT_DP";
    static final String EXTRA_MOVE_DEAD_ZONE_DP = "com.ut2004.android.MOVE_DEAD_ZONE_DP";
    static final float MOVE_FULL_TILT_DP = 12f, MOVE_FULL_TILT_MIN_DP = 4f, MOVE_FULL_TILT_MAX_DP = 60f;
    static final float MOVE_DEAD_ZONE_DP = 3f, MOVE_DEAD_ZONE_MAX_DP = 10f;

    static float moveFullTilt(float dp) {
        return Math.max(MOVE_FULL_TILT_MIN_DP, Math.min(MOVE_FULL_TILT_MAX_DP, dp));
    }

    /** A dead zone in its range, and at least 1 dp below full tilt. */
    static float moveDeadZone(float dp, float fullTiltDp) {
        return Math.max(0f, Math.min(Math.min(MOVE_DEAD_ZONE_MAX_DP, fullTiltDp - 1f), dp));
    }

    /** App-private fast game root: {@code getFilesDir()/UT2004} (same path in both processes). */
    static File internalRoot(Context ctx) { return new File(ctx.getFilesDir(), "UT2004"); }

    /**
     * A dir is a usable game root iff its {@code System/} holds the engine's first package. A file, not
     * the directory: without All files access a folder elsewhere on shared storage can be listed while
     * its files cannot be read.
     */
    static boolean hasGameTree(File root) {
        return root != null && new File(new File(root, "System"), "Core.u").isFile();
    }

    static {
        // Load the tiny process-prep bridge in a static block (independent of SDL's own loader)
        // so nativePrepareProcess is resolvable the moment onCreate runs.
        try {
            System.loadLibrary("ut2004_android_bridge");
            bridgeLoaded = true;
        } catch (Throwable t) {
            Log.e(TAG, "failed to load ut2004_android_bridge", t);
        }
    }

    // android_bridge.cpp: setenv(UT2004_ANDROID_BASEDIR=<dataRoot>/System) + chdir there.
    private static native boolean nativePrepareProcess(String dataRoot, String homeDir);

    // Touch overlay <-> engine bridge (SDL2Viewport.cpp, __ANDROID__ guarded).
    // Resolvable once libUT2004.so is loaded via getLibraries().
    private static native boolean nativeIsMenuVisible();
    // Frames the engine drew per second over the last half second (SDL2Viewport.cpp), for the FPS overlay.
    static native float nativeGetFps();
    // The game's own menu is up / a match (not the entry level) is running / run a console command on the engine thread.
    static native boolean nativeIsGuiActive();
    static native boolean nativeInMatch();
    static native String nativeTopPage();
    static native void nativeExec(String command);
    /** The engine's own progress text (connecting, downloading, errors), one message per line. */
    static native String nativeProgress();
    /** A request to the campaign bridge (CampaignBridge.cpp): tab-separated words in, lines of text out. Blocks: never on the UI thread. */
    static native String nativeCampaign(String request);
    /** The engine's last "FailCode" (why a server refused the player), or an empty string; reset clears it. */
    static native String nativeFailCode(boolean reset);
    static native String nativeDisconnect();
    /** Asks the server at host:port for its name, map and players (about 2 s at most): "none", "dns" or "ok" then tab-separated fields. */
    static native String nativeProbe(String host, int port);
    /** The server list for the console menu (ServerBrowser.cpp): 0 = LAN, 1 = Internet. */
    static native void nativeBrowseStart(int mode);
    static native String nativeBrowseRows();
    static native void nativeBrowseStop();
    // Decodes the game texture "Package.Name" to a BMP file, on the engine thread (the map pictures of the console menu).
    static native void nativeExportTexture(String name, String path);
    private static native void nativeTouchAxis(int axis, float value);   // axis 0=strafe, 1=forward
    private static native void nativeTouchLook(float dx, float dy);      // raw pixel drag deltas
    private static native void nativeTouchButton(int button, boolean down);
    // Gyro aiming (GyroAim): the view's turn in degrees, to the right and up, which the engine adds up and applies in play.
    static native void nativeGyroLook(float yawDegrees, float pitchDegrees);

    // Semantic button ids -- keep in sync with EAndroidTouchButton in SDL2Viewport.cpp.
    private static final int BTN_FIRE = 0, BTN_ALTFIRE = 1, BTN_JUMP = 2, BTN_CROUCH = 3,
            BTN_NEXTWEAPON = 4, BTN_MENU = 5;

    private Ut2004TouchOverlayView touchOverlay;
    /** Start on the game's NoIntro map (the menu at once) instead of the logo and the intro film. */
    static final String PREF_SKIP_INTRO = "skipIntro";

    private GyroAim gyro;
    private FpsOverlay fpsOverlay;
    private SettingsChord chord;
    private GameSettingsMenu settingsMenu;
    private File dataRootDir;
    private final int[] chordDevice = new int[2];
    private final Handler chordHandler = new Handler(Looper.getMainLooper());
    private final Runnable chordFlush = new Runnable() {
        @Override public void run() { if (chord != null) chord.flush(); }
    };

    static final String PREF_UPSCALE = "upscaleMode";        // 0 system stretch, 1 bicubic, 2 bicubic + sharpening
    static final String PREF_FPS_CAP = "fpsCap";              // 0: none, else frames per second
    static final String PREF_SUSTAINED = "sustainedPerformance";
    static final String PREF_RENDER_SCALE = "renderScale";   // percent of the screen's size the game draws at (100: native)

    /** The game draws fewer pixels than the screen has (Android stretches them): faster on a weak GPU. Taken at each start. */
    private void applyRenderScale() {
        try {
            int percent = launcherPrefs().getInt(PREF_RENDER_SCALE, 100);
            if (percent >= 100 || percent < 30 || mSurface == null) return;
            if (launcherPrefs().getInt(PREF_UPSCALE, 0) > 0) return;   // the render device does the scaling
            android.util.DisplayMetrics m = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(m);
            int w = Math.max(320, m.widthPixels * percent / 100), h = Math.max(180, m.heightPixels * percent / 100);
            mSurface.getHolder().setFixedSize(w, h);
            Log.i(TAG, "render size: " + w + "x" + h + " (" + percent + "% of " + m.widthPixels + "x" + m.heightPixels + ")");
        } catch (Throwable t) {
            Log.w(TAG, "render scale", t);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Must run before super.onCreate(): super.onCreate() spins up the SDL thread that calls
        // SDL_main, and the engine's appBaseDir()/appInit() read the env + cwd set here.
        // A campaign is only "in progress" while this process runs (the profile is in the engine's memory).
        launcherPrefs().edit().putBoolean(ConsoleMenu.PREF_CAMPAIGN, false).apply();
        File dataRoot = resolveDataRoot();
        dataRootDir = dataRoot; // the engine thread reads the language from it as soon as super.onCreate starts it
        Storage.installSystemFiles(this, dataRoot);
        File homeDir = new File(getFilesDir(), "home");
        if (bridgeLoaded) {
            boolean ok = nativePrepareProcess(dataRoot.getAbsolutePath(), homeDir.getAbsolutePath());
            Log.i(TAG, "nativePrepareProcess(dataRoot=" + dataRoot + ") -> " + ok);
        } else {
            Log.e(TAG, "bridge not loaded; the engine will not find its data at " + dataRoot);
        }
        super.onCreate(savedInstanceState);
        applyRenderScale();
        // A steady clock instead of speeding up then throttling when the console gets hot (where the device supports it).
        try {
            if (launcherPrefs().getBoolean(PREF_SUSTAINED, false)
                    && android.os.Build.VERSION.SDK_INT >= 24 && getWindow() != null)
                getWindow().setSustainedPerformanceMode(true);
        } catch (Throwable t) {
            Log.w(TAG, "sustained performance mode", t);
        }

        // Keep the screen awake during play: a match can run for long stretches with no touch input
        // (spectating, watching bots). FLAG_KEEP_SCREEN_ON while this activity is foreground; cleared
        // automatically when it isn't. (In the background SDL's event pump parks the engine thread and ALAudio
        // pauses its OpenAL device; ULevel::Tick clamps the resume delta.)
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // A headset connected or taken off during a match: the sound follows (see AudioRouteWatcher).
        audioRoute = new AudioRouteWatcher(this);
        audioRoute.start();

        // The whole screen is the game's: the window draws under the system bars, with no bar backgrounds of its
        // own. Without FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS the window of this legacy theme paints a black band over
        // the navigation bar's place (the home line) even while SDL's immersive mode hides the bar.
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) getWindow().setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) getWindow().setDecorFitsSystemWindows(false);

        // Lay the touch controls on top of SDL's surface (mLayout is the content view).
        try {
            touchOverlay = new Ut2004TouchOverlayView(this);
            addContentView(touchOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            Log.i(TAG, "touch overlay installed");
        } catch (Throwable t) {
            Log.e(TAG, "touch overlay install failed", t);
        }
        // Over everything of the game, touch controls included, until the first menu is up.
        showLoader(false);
        gyro = GyroAim.fromIntent(this);
        try {
            fpsOverlay = new FpsOverlay(this);
            addContentView(fpsOverlay, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        } catch (Throwable t) {
            Log.e(TAG, "FPS overlay install failed", t);
        }
        chord = new SettingsChord(new SettingsChord.Sink() {
            @Override public void key(int button, boolean down) {
                long now = SystemClock.uptimeMillis();
                int code = button == 1 ? KeyEvent.KEYCODE_BUTTON_START : KeyEvent.KEYCODE_BUTTON_SELECT;
                GameActivity.super.dispatchKeyEvent(new KeyEvent(now, now, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP,
                        code, 0, 0, chordDevice[button], 0, 0, InputDevice.SOURCE_GAMEPAD));
            }
            @Override public void open() { openSettings(); }
        });
    }

    // ---- the loading screen ---------------------------------------------------------------------

    private android.widget.FrameLayout loader;
    private android.widget.TextView loaderText;
    private android.widget.TextView loaderDetail, loaderCancel;
    private long connectSince;
    private String progressSeen = "";       // what the engine last said while connecting or downloading, and when it changed
    private long progressChangedAt;
    private int joinToken;
    private boolean loading, loadingMap, loadingSawMenuClose, loaderHold;
    private long loadingSince;
    private String loadingServer, lastProgress = "";
    private String joinedServer, netNote = "";   // the server of the match now played over the network, and the engine's last words
    private boolean statsAnswered;          // the stats form was filled in for the join now under way

    /** The game takes a few seconds to start and to load a map: this tells the player to wait. */
    private void showLoader(boolean map) { showLoader(map, null); }

    /** server: the address being joined, when the wait is a connection and not a local map. */
    private void showLoader(boolean map, String server) {
        boolean french = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        loading = true;
        loadingMap = map;
        loadingSawMenuClose = false;
        loadingServer = server;
        lastProgress = "";
        loadingSince = SystemClock.uptimeMillis();
        if (loader == null) {
            loader = new android.widget.FrameLayout(this);
            loader.setBackgroundColor(0xFF0A1330);
            android.widget.LinearLayout box = new android.widget.LinearLayout(this);
            box.setOrientation(android.widget.LinearLayout.VERTICAL);
            box.setGravity(android.view.Gravity.CENTER);
            android.widget.ImageView logo = new android.widget.ImageView(this);
            logo.setImageResource(R.drawable.menu_logo_ut2004);
            logo.setAdjustViewBounds(true);
            float d = getResources().getDisplayMetrics().density;
            box.addView(logo, new android.widget.LinearLayout.LayoutParams((int) (260 * d), android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
            View bar = new SpinnerView(this, 0xFFE8B84A);
            android.widget.LinearLayout.LayoutParams bp = new android.widget.LinearLayout.LayoutParams((int) (48 * d), (int) (48 * d));
            bp.topMargin = (int) (20 * d);
            box.addView(bar, bp);
            loaderText = new android.widget.TextView(this);
            loaderText.setTextColor(0xFFE8B84A);
            loaderText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
            loaderText.setLetterSpacing(0.08f);
            android.widget.LinearLayout.LayoutParams tp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.topMargin = (int) (18 * d);
            box.addView(loaderText, tp);
            loaderDetail = new android.widget.TextView(this);
            loaderDetail.setTextColor(0xFF9FB4E0);
            loaderDetail.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
            loaderDetail.setGravity(android.view.Gravity.CENTER);
            android.widget.LinearLayout.LayoutParams dp2 = new android.widget.LinearLayout.LayoutParams(
                    (int) (560 * d), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            dp2.topMargin = (int) (10 * d);
            box.addView(loaderDetail, dp2);
            loaderCancel = new android.widget.TextView(this);
            loaderCancel.setTextColor(0xFFE8B84A);
            loaderCancel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
            loaderCancel.setLetterSpacing(0.1f);
            loaderCancel.setGravity(android.view.Gravity.CENTER);
            loaderCancel.setPadding((int) (28 * d), (int) (10 * d), (int) (28 * d), (int) (10 * d));
            android.graphics.drawable.GradientDrawable cancelShape = new android.graphics.drawable.GradientDrawable();
            cancelShape.setStroke((int) (2 * d), 0xFFE8B84A);
            cancelShape.setCornerRadius(6 * d);
            loaderCancel.setBackground(cancelShape);
            loaderCancel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cancelJoin(); }
            });
            android.widget.LinearLayout.LayoutParams cp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = (int) (18 * d);
            box.addView(loaderCancel, cp);
            loader.addView(box, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER));
            loader.setClickable(true);
            addContentView(loader, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        }
        loaderText.setText(server != null ? (french ? "CONNEXION AU SERVEUR…" : "CONNECTING TO THE SERVER…")
                : map ? (french ? "CHARGEMENT DE LA PARTIE…" : "LOADING THE MATCH…")
                : (french ? "DÉMARRAGE DU JEU…" : "STARTING THE GAME…"));
        loaderDetail.setText(server != null ? server : "");
        loaderCancel.setText(french ? "ANNULER   (B)" : "CANCEL   (B)");
        loaderCancel.setVisibility(server != null ? View.VISIBLE : View.GONE);
        connectSince = 0;
        progressSeen = "";
        progressChangedAt = 0;
        if (server != null) { try { nativeFailCode(true); } catch (Throwable t) { /* ignore */ } }
        loader.animate().cancel();
        loader.setAlpha(1f);
        loader.setVisibility(View.VISIBLE);
    }

    /**
     * After a match ends or is left, the game opens its own menu on the entry level: this screen hides it until the console
     * menu is up (no glimpse of the official menu). Not used when the console menu is off.
     */
    private void coverUntilConsoleMenu() {
        if (loading || !launcherPrefs().getBoolean(ConsoleMenu.PREF_ENABLED, false)) return;
        showLoader(false, null);
        boolean french = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        loaderText.setText(french ? "RETOUR AU MENU…" : "BACK TO THE MENU…");
        loaderHold = true;
    }

    private void hideLoader() {
        if (!loading) return;
        loading = false;
        loaderHold = false;
        if (loader != null) {
            loader.animate().alpha(0f).setDuration(350L).withEndAction(new Runnable() {
                @Override public void run() { if (!loading) loader.setVisibility(View.GONE); }
            }).start();
        }
    }

    /** Called with the engine's state every 200 ms: when the menu or the match is up, the loader goes. */
    private void updateLoader(boolean gui, boolean inMatch) {
        if (!loading) return;
        long waited = SystemClock.uptimeMillis() - loadingSince;
        if (loaderHold) {
            // Held until the console menu is up (or a match runs again, or something went wrong).
            // (the engine takes a moment to leave the match after "disconnect": inMatch is still true at first)
            if ((inMatch && waited > 3000L) || waited > 8000L || (waited > 300L && consoleMenu != null && consoleMenu.isShowing())) hideLoader();
            return;
        }
        // What the engine says it is doing (connecting, downloading a map, the reason it gave up).
        String progress = "";
        try { progress = nativeProgress(); } catch (Throwable t) { /* bridge not loaded */ }
        if (progress != null && !progress.isEmpty()) {
            lastProgress = progress;
            if (!progress.equals(progressSeen)) { progressSeen = progress; progressChangedAt = SystemClock.uptimeMillis(); }
            String slow = "";
            if (loadingServer != null && connectSince != 0 && SystemClock.uptimeMillis() - Math.max(connectSince, progressChangedAt) > 12000L) {
                // Some servers take a minute to answer (they check the game key first), then ask for maps and mods to download.
                boolean fr = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
                slow = "\n\n" + (fr ? "Ce serveur est lent à répondre : patientez ou appuyez sur B pour annuler."
                                    : "This server is slow to answer: wait, or press B to cancel.");
            }
            loaderDetail.setText((loadingServer != null ? loadingServer + "\n" : "") + progress + slow);
        }
        if (loadingServer != null && connectSince != 0 && !inMatch) {
            // The server's refusal is known the moment the engine logs it: no need to wait for its menu to come and go.
            String code = "";
            try { code = nativeFailCode(false); } catch (Throwable t) { /* ignore */ }
            if (code != null && !code.trim().isEmpty() && SystemClock.uptimeMillis() - connectSince > 600L) {
                String address = loadingServer;
                hideLoader();
                explainFailure(address, lastProgress);
                return;
            }
        }
        if (!loadingMap) {
            if (gui) hideLoader();                       // the first menu
        } else {
            if (!gui) loadingSawMenuClose = true;
            if (inMatch && waited > 800) {                                                    // in the match
                statsAnswered = false;
                if (loadingServer != null) {
                    joinedServer = loadingServer;
                    netNote = "";
                    try { nativeDisconnect(); } catch (Throwable t) { /* ignore */ }
                }
                hideLoader();
                // The console menu may have come back meanwhile (the game's own page was open): the match is running, it goes.
                if (loadingServer != null && consoleMenu != null && consoleMenu.isShowing()) { consoleMenu.dismiss(); consoleSuppressed = true; }
                // A join leaves the game's own menu open on top of the match: close it, the player wants to play.
                if (gui && loadingServer != null) {
                    consoleSuppressed = true;
                    consolePoll.postDelayed(new Runnable() {
                        @Override public void run() {
                            onNativeKeyDown(KeyEvent.KEYCODE_ESCAPE);
                            onNativeKeyUp(KeyEvent.KEYCODE_ESCAPE);
                        }
                    }, 400L);
                }
            }
            else if (gui && loadingSawMenuClose && waited > 1500) {                     // back to the menu: it did not work
                hideLoader();
                if (loadingServer != null) explainFailure(loadingServer, progress != null && !progress.isEmpty() ? progress : lastProgress);
            } else if (loadingServer != null && connectSince != 0 && SystemClock.uptimeMillis() - Math.max(connectSince, progressChangedAt) > 100000L) {
                // Some servers need a minute to answer; after 100 s there is nothing more to wait for.
                String address = loadingServer;
                abortConnection();
                hideLoader();
                consoleSuppressed = false;
                boolean fr = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
                showJoinFailure(address, fr ? "Le serveur n'a pas répondu en 100 secondes." : "The server did not answer within 100 seconds.",
                        lastProgress, true);
            }
        }
        if (waited > 900000L) hideLoader();   // a long download
    }

    /** The engine turned the player away: what it said, in plain words, and what to do about it. */
    private void explainFailure(final String address, String engineProgress) {
        final boolean fr = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        String raw = "";
        try { raw = nativeFailCode(true); } catch (Throwable t) { /* ignore */ }
        if (raw == null) raw = "";
        raw = raw.trim();
        int sp = raw.indexOf(' ');
        String code = (sp > 0 ? raw.substring(0, sp) : raw).toUpperCase(Locale.ROOT);
        String more = sp > 0 ? raw.substring(sp + 1).trim() : "";
        consoleSuppressed = false;
        if (!code.isEmpty()) {
            // The game's own page for this failure (password, stats, full) is open behind: close it, the console menu takes over.
            consolePoll.postDelayed(new Runnable() {
                @Override public void run() { onNativeKeyDown(KeyEvent.KEYCODE_ESCAPE); onNativeKeyUp(KeyEvent.KEYCODE_ESCAPE); }
            }, 200L);
        }
        if (code.equals("NEEDPW") || code.equals("WRONGPW")) {
            askPassword(address, code.equals("WRONGPW"));
            return;
        }
        if (code.equals("NEEDSTATS")) {
            if (statsAnswered) {
                // The account was given and the server still does not take it: say so instead of asking again in a loop.
                statsAnswered = false;
                showJoinFailure(address, fr ? "Le serveur n'a pas accepté votre compte de statistiques." : "The server did not accept your stats account.",
                        fr ? "Vérifiez le nom d'utilisateur et le mot de passe (Paramètres > Joueur), ou créez le compte sur ut2004stats.epicgames.com. "
                             + "Les comptes de statistiques d'origine ne fonctionnent plus sur certains serveurs : choisissez-en un qui n'en demande pas."
                           : "Check the user name and password (Settings > Player), or pick a server that does not ask for a stats account.", false);
                return;
            }
            askStats(address);
            return;
        }
        String headline, detail = "";
        boolean guess = false;
        if (code.equals("SERVERFULL")) {
            headline = fr ? "Le serveur est plein." : "The server is full.";
            detail = fr ? "Réessayez dans un instant, ou choisissez un autre serveur." : "Try again in a moment, or pick another server.";
        } else if (code.equals("NEEDSTATS")) {
            headline = fr ? "Ce serveur exige un compte de statistiques UT2004." : "This server requires a UT2004 stats account.";
            detail = fr ? "Renseignez votre nom d'utilisateur et mot de passe Stats dans le menu officiel (Android > Jeu > Passer au menu officiel, "
                          + "puis Paramètres > Joueur > Statistiques), ou choisissez un serveur qui n'en demande pas."
                        : "Enter your Stats user name and password in the official menu (Android > Game > Switch to the official menu, "
                          + "then Settings > Player > Stats), or pick a server that does not ask for one.";
        } else if (code.equals("LOCALBAN") || code.equals("SESSIONBAN")) {
            headline = fr ? "Vous êtes banni de ce serveur." : "You are banned from this server.";
            detail = fr ? "Son administrateur a interdit votre adresse ou votre session." : "Its administrator has banned your address or session.";
        } else if (code.equals("CHALLENGE")) {
            headline = fr ? "Le serveur a refusé votre clé de jeu." : "The server refused your game key.";
        } else if (!code.isEmpty()) {
            headline = fr ? "Le serveur a refusé la connexion (" + code + ")." : "The server refused the connection (" + code + ").";
            detail = more;
        } else {
            String said = engineProgress == null ? "" : engineProgress.trim();
            headline = said.isEmpty() ? (fr ? "Le serveur a refusé ou coupé la connexion." : "The server refused or dropped the connection.") : said;
            guess = true;
        }
        showJoinFailure(address, headline, detail, guess);
    }

    /** NEEDSTATS: the server wants a UT2004 stats account (user 4+ characters, password 6+): asks for it and tries again. */
    private void askStats(final String address) {
        final boolean fr = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        final android.content.SharedPreferences prefs = launcherPrefs();
        float d = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout form = new android.widget.LinearLayout(this);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        form.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        android.widget.TextView note = new android.widget.TextView(this);
        note.setText(fr ? "Ce serveur utilise les statistiques UT2004 : il faut un nom d'utilisateur (4 caractères ou plus) et un mot de passe "
                         + "(6 caractères ou plus). Ils sont gardés pour les prochaines parties ; ils se changent dans Paramètres > Joueur."
                        : "This server uses UT2004 stats: it needs a user name (4 characters or more) and a password (6 or more). "
                         + "They are kept for the next matches and can be changed under Settings > Player.");
        note.setTextColor(0xFFCCCCCC);
        form.addView(note);
        final android.widget.EditText user = new android.widget.EditText(this);
        user.setSingleLine(true);
        user.setHint(fr ? "Nom d'utilisateur" : "User name");
        user.setText(GameSettings.statsValue(prefs, dataRootDir, GameSettings.PREF_STATS_USER));
        form.addView(user);
        final android.widget.EditText pass = new android.widget.EditText(this);
        pass.setSingleLine(true);
        pass.setHint(fr ? "Mot de passe" : "Password");
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pass.setText(GameSettings.statsValue(prefs, dataRootDir, GameSettings.PREF_STATS_PASS));
        form.addView(pass);
        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(fr ? "Compte de statistiques UT2004" : "UT2004 stats account")
                .setView(form)
                .setPositiveButton(fr ? "Enregistrer et rejoindre" : "Save and join", null)
                .setNegativeButton(fr ? "Annuler" : "Cancel", null)
                .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override public void onShow(android.content.DialogInterface di) {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String u = user.getText().toString().trim().replace(" ", ""), p = pass.getText().toString().trim().replace(" ", "");
                        if (!GameSettings.statsValid(u, p)) {
                            user.setError(u.length() < 4 ? (fr ? "4 caractères au minimum" : "4 characters at least") : null);
                            pass.setError(p.length() < 6 ? (fr ? "6 caractères au minimum" : "6 characters at least") : null);
                            return;
                        }
                        prefs.edit().putString(GameSettings.PREF_STATS_USER, u).putString(GameSettings.PREF_STATS_PASS, p).apply();
                        for (String c : GameSettings.statsCommands(u, p)) nativeExec(c);
                        dialog.dismiss();
                        statsAnswered = true;
                        joinServer(address, prefs.getString(ConsoleMenu.PREF_PASSWORD, ""), -1, -1);
                    }
                });
            }
        });
        consolePoll.postDelayed(new Runnable() {
            @Override public void run() {
                try { dialog.show(); } catch (Throwable t) { Log.w(TAG, "stats dialog", t); }
            }
        }, 350L);
    }

    /** NEEDPW / WRONGPW: asks for the password and tries again. */
    private void askPassword(final String address, final boolean wrong) {
        final boolean fr = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        final android.widget.EditText edit = new android.widget.EditText(this);
        edit.setSingleLine(true);
        edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        edit.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        consolePoll.postDelayed(new Runnable() {
            @Override public void run() {
            try {
                new android.app.AlertDialog.Builder(GameActivity.this, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle(wrong ? (fr ? "Mot de passe incorrect" : "Wrong password") : (fr ? "Serveur protégé" : "Password required"))
                        .setMessage((fr ? "Mot de passe pour " : "Password for ") + address)
                        .setView(edit)
                        .setPositiveButton(fr ? "Rejoindre" : "Join", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                String pw = edit.getText().toString().trim();
                                launcherPrefs().edit().putString(ConsoleMenu.PREF_PASSWORD, pw).apply();
                                joinServer(address, pw, -1, -1);
                            }
                        })
                        .setNegativeButton(fr ? "Annuler" : "Cancel", null)
                        .show();
            } catch (Throwable t) {
                Log.w(TAG, "password dialog", t);
            }
            }
        }, 350L);
    }

    /** Why a join did not work: a headline, what the engine said, and (when it is only a guess) the usual causes. */
    private void showJoinFailure(String server, String headline, String detail, boolean usualCauses) {
        statsAnswered = false;
        boolean french = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        StringBuilder msg = new StringBuilder();
        msg.append(french ? "Impossible de rejoindre " : "Could not join ").append(server).append("\n\n").append(headline).append("\n\n");
        if (detail != null && !detail.trim().isEmpty()) msg.append(detail.trim()).append("\n\n");
        if (usualCauses) msg.append(french
                ? "Causes fréquentes : serveur plein ou arrêté, mot de passe absent ou incorrect (réglez-le dans « Mot de passe »), "
                  + "version du jeu différente (il faut la 3369), carte ou mod à télécharger, ou connexion bloquée par le réseau."
                : "Usual causes: server full or down, missing or wrong password (set it under Password), "
                  + "a different game version (3369 is needed), a map or mod to download, or a blocked network.");
        final String text = msg.toString();
        final String title = french ? "Connexion impossible" : "Connection failed";
        // A moment later: the A button that started the join may still be down, and its release would press OK at once.
        consolePoll.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    new android.app.AlertDialog.Builder(GameActivity.this, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                            .setTitle(title)
                            .setMessage(text)
                            .setPositiveButton("OK", null)
                            .show();
                } catch (Throwable t) {
                    Log.w(TAG, "join failure dialog", t);
                }
            }
        }, 350L);
    }

    /** A plain message over the menu, shown a moment later (the button that caused it may still be down). */
    private void showNotice(final String title, final String text) {
        consolePoll.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    new android.app.AlertDialog.Builder(GameActivity.this, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                            .setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
                } catch (Throwable t) {
                    Log.w(TAG, "notice dialog", t);
                }
            }
        }, 350L);
    }

    /** Stops the connection under way. The second "cancel" clears the engine's "Connecting" text, which the first leaves on the screen. */
    private void abortConnection() {
        nativeExec("cancel");
        consolePoll.postDelayed(new Runnable() {
            @Override public void run() { nativeExec("cancel"); }
        }, 400L);
    }

    /** The B button, or the Cancel button, while a connection is being made. */
    private void cancelJoin() {
        if (!loading || loadingServer == null) return;
        joinToken++;
        statsAnswered = false;
        abortConnection();
        hideLoader();
        consoleSuppressed = false;
    }

    /** Joins a server: a quick look at it first (is it there, is it full), then the connection with its progress on screen. */
    void joinServer(final String address, final String password, final int knownPlayers, final int knownMax) {
        final boolean fr = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        consoleSuppressed = true;
        if (consoleMenu != null && consoleMenu.isShowing()) consoleMenu.dismiss();
        showLoader(true, address);
        loaderDetail.setText(address + "\n" + (fr ? "Recherche du serveur…" : "Looking for the server…"));
        final int token = ++joinToken;
        new Thread(new Runnable() {
            @Override public void run() {
                String hostName = address;
                int port = 7777;
                int colon = address.lastIndexOf(':');
                if (colon > 0) {
                    hostName = address.substring(0, colon);
                    try { port = Integer.parseInt(address.substring(colon + 1).trim()); } catch (NumberFormatException e) { /* keep 7777 */ }
                }
                String answer = "ok";
                if (knownPlayers < 0) {
                    try { answer = nativeProbe(hostName, port); } catch (Throwable t) { answer = "ok"; }
                }
                final String result = answer == null ? "ok" : answer;
                final String shownHost = hostName;
                final int shownPort = port;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (token != joinToken || !loading) return;           // cancelled meanwhile
                        String[] f = result.split("\t");
                        int players = knownPlayers, max = knownMax;
                        String name = "", map = "";
                        if (f[0].equals("ok") && f.length >= 7) {
                            name = f[1];
                            map = f[2];
                            try { players = Integer.parseInt(f[4]); max = Integer.parseInt(f[5]); } catch (NumberFormatException e) { /* unknown */ }
                        }
                        if (f[0].equals("dns")) {
                            hideLoader();
                            consoleSuppressed = false;
                            showJoinFailure(address, fr ? "Adresse introuvable." : "Address not found.",
                                    fr ? "« " + shownHost + " » ne correspond à aucun serveur connu. Vérifiez le nom ou l'adresse IP."
                                       : shownHost + " is not a known host. Check the name or IP address.", false);
                        } else if (f[0].equals("none")) {
                            hideLoader();
                            consoleSuppressed = false;
                            showJoinFailure(address, fr ? "Le serveur ne répond pas." : "The server does not answer.",
                                    fr ? "Il est peut-être arrêté, l'adresse ou le port est incorrect (port de jeu " + shownPort + "), "
                                         + "ou un pare-feu ou le réseau bloque la connexion."
                                       : "It may be down, the address or port may be wrong (game port " + shownPort + "), "
                                         + "or a firewall or the network blocks the connection.", false);
                        } else if (max > 0 && players >= max) {
                            hideLoader();
                            consoleSuppressed = false;
                            showJoinFailure(address, fr ? "Le serveur est plein (" + players + "/" + max + ")." : "The server is full (" + players + "/" + max + ").",
                                    fr ? "Réessayez dans un instant, ou choisissez un autre serveur." : "Try again in a moment, or pick another server.", false);
                        } else {
                            loadingServer = address;
                            loaderDetail.setText((name.isEmpty() ? address : name) + (map.isEmpty() ? "" : "\n" + map)
                                    + (max > 0 ? "   " + players + "/" + max : ""));
                            connectSince = SystemClock.uptimeMillis();
                            loadingSince = connectSince;
                            loadingSawMenuClose = false;
                            nativeExec("open " + address + (password == null || password.isEmpty() ? "" : "?password=" + password));
                        }
                    }
                });
            }
        }, "join-probe").start();
    }

    // ---- the console menu -----------------------------------------------------------------------

    private ConsoleMenu consoleMenu;
    // Set once the player has answered the menu, until the game's own menu closes: it must not come straight back.
    private boolean consoleSuppressed, wasInMatch, pageOpened;
    private final Handler consolePoll = new Handler(Looper.getMainLooper());
    private final Runnable consoleTick = new Runnable() {
        @Override public void run() {
            try {
                pollConsoleMenu();
            } catch (Throwable t) {
                Log.e(TAG, "console menu poll failed", t);
            }
            consolePoll.postDelayed(this, 200L);
        }
    };

    @SuppressWarnings("deprecation")
    private android.content.SharedPreferences launcherPrefs() {
        return getSharedPreferences(MainActivity.PREFS, MODE_MULTI_PROCESS);
    }

    /** With the console menu on, it takes the place of the game's own menu each time that one comes up. */
    private void pollConsoleMenu() {
        boolean gui;
        try { gui = nativeIsGuiActive(); } catch (Throwable t) { return; }
        boolean matchNow;
        try { matchNow = nativeInMatch(); } catch (Throwable t) { matchNow = false; }
        updateLoader(gui, matchNow);
        // A match just ended (left, or lost): the game opens its menu on the entry level, and it is the console menu's turn again.
        if (joinedServer != null && matchNow) {
            // What the engine says while the match runs: when the server goes away, its words are the reason.
            String said = "";
            try { said = nativeProgress(); } catch (Throwable t) { /* ignore */ }
            if (said != null && !said.trim().isEmpty()) netNote = said.trim();
        }
        if (wasInMatch && !matchNow) {
            consoleSuppressed = false;
            coverUntilConsoleMenu();
            if (joinedServer != null) {
                // A match joined over the network is over: if the engine gave a reason (connection lost, kicked...), the player is told.
                String said = "";
                try { said = nativeDisconnect(); } catch (Throwable t) { /* ignore */ }
                if (said == null || said.trim().isEmpty()) said = netNote;
                final String address = joinedServer;
                joinedServer = null;
                if (said != null && !said.trim().isEmpty()) {
                    boolean fr = "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
                    showNotice(fr ? "Partie terminée" : "Match over", address + "\n\n" + said.trim());
                }
            }
        }
        wasInMatch = matchNow;
        if (!gui) { consoleSuppressed = false; pageOpened = false; return; }
        if (pageOpened) {
            // One of the game's own pages was opened from the console menu: back on its main menu, the console menu returns.
            String top = "";
            try { top = nativeTopPage(); } catch (Throwable t) { /* ignore */ }
            if (top != null && top.toLowerCase(Locale.ROOT).contains("mainmenu")) { pageOpened = false; consoleSuppressed = false; }
        }
        if (consoleSuppressed || !launcherPrefs().getBoolean(ConsoleMenu.PREF_ENABLED, false)) return;
        if ((consoleMenu != null && consoleMenu.isShowing()) || (settingsMenu != null && settingsMenu.isShowing())) return;
        boolean inMatch;
        try { inMatch = nativeInMatch(); } catch (Throwable t) { inMatch = false; }
        consoleMenu = new ConsoleMenu(this, new ConsoleMenu.Host() {
            @Override public void resume() {
                consoleSuppressed = true;
                // Escape closes the game's own menu behind this one; sent once the game window has the focus back.
                consolePoll.postDelayed(new Runnable() {
                    @Override public void run() {
                        onNativeKeyDown(KeyEvent.KEYCODE_ESCAPE);
                        onNativeKeyUp(KeyEvent.KEYCODE_ESCAPE);
                    }
                }, 250L);
            }
            @Override public void exec(String command) {
                consoleSuppressed = true;
                if (command.startsWith("androidmenu ")) pageOpened = true;
                if (command.equals("disconnect")) coverUntilConsoleMenu();
                if (command.startsWith("start ")) showLoader(true, null);
                if (command.startsWith("open ")) {
                    // "open DM-Map?..." is a local map; "open 1.2.3.4:7777?password=..." is a server (address without the password).
                    int cut = command.indexOf('?');
                    String target = (cut < 0 ? command.substring(5) : command.substring(5, cut)).trim();
                    // A server address has a dot or a colon and is made of digits, letters, dots, colons and dashes.
                    boolean server = (target.indexOf('.') > 0 || target.indexOf(':') > 0) && !target.toLowerCase(Locale.ROOT).endsWith(".ut2");
                    for (int i = 0; i < target.length() && server; i++) {
                        char c = target.charAt(i);
                        server = Character.isLetterOrDigit(c) || c == '.' || c == ':' || c == '-';
                    }
                    showLoader(true, server ? target : null);
                }
                nativeExec(command);
            }
            @Override public void openAndroidSettings() { openSettings(); }
            @Override public void useOfficialMenu() {
                launcherPrefs().edit().putBoolean(ConsoleMenu.PREF_ENABLED, false).apply();
                consoleSuppressed = true;
            }
            @Override public void showOfficialMenuOnce() { consoleSuppressed = true; }
            @Override public void quitGame() { nativeSendQuit(); }
            @Override public void joinServer(String address, String password, int players, int max) {
                GameActivity.this.joinServer(address, password, players, max);
            }
            @Override public void campaignStarted() {
                consoleSuppressed = true;
                showLoader(true, null);
            }
            @Override public File gameRoot() { return dataRootDir; }
            @Override public android.content.SharedPreferences prefs() { return launcherPrefs(); }
        }, inMatch);
        consoleMenu.show();
    }

    /** The in-game settings (Select + Start, or the touch gear). The menu's window takes the focus, which pauses SDL. */
    void openSettings() {
        if (settingsMenu != null && settingsMenu.isShowing()) return;
        if (touchOverlay != null) touchOverlay.releaseInputs();
        settingsMenu = EngineSettingsPanel.open(this, dataRootDir, new GameSettingsMenu.Result() {
            @Override public void complete(int action) {
                applySavedSettings();
                if (action == EngineSettingsPanel.RESTART) {
                    // The launcher starts the game again once this process has ended.
                    Intent again = new Intent(GameActivity.this, MainActivity.class);
                    again.putExtra(MainActivity.EXTRA_RESTART, true);
                    again.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(again);
                }
                if (action == EngineSettingsPanel.FILES) {
                    // The launcher's page for the game files, which does not start the game by itself.
                    Intent files = new Intent(GameActivity.this, MainActivity.class);
                    files.setAction(MainActivity.ACTION_SETTINGS);
                    files.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(files);
                }
                if (action == EngineSettingsPanel.QUIT || action == EngineSettingsPanel.RESTART
                        || action == EngineSettingsPanel.FILES) nativeSendQuit();
            }
        });
    }

    /** The menu's choices, taken into the running game. */
    @SuppressWarnings("deprecation")
    private void applySavedSettings() {
        android.content.SharedPreferences p = getSharedPreferences(MainActivity.PREFS, MODE_MULTI_PROCESS);
        float yaw = p.getFloat(MainActivity.PREF_GYRO_YAW, GyroAim.SCALE_DEFAULT);
        float pitch = p.getFloat(MainActivity.PREF_GYRO_PITCH, GyroAim.SCALE_DEFAULT);
        if (p.getBoolean(MainActivity.PREF_GYRO_AIM, false)) {
            if (gyro == null) gyro = GyroAim.create(this, yaw, pitch);
            gyro.setScales(yaw, pitch);
            gyro.start();
        } else if (gyro != null) {
            gyro.stop();
            gyro = null;
        }
        if (fpsOverlay != null) fpsOverlay.reload();
        if (touchOverlay != null) {
            float full = moveFullTilt(p.getFloat(MainActivity.PREF_MOVE_FULL_TILT, MOVE_FULL_TILT_DP));
            touchOverlay.setMoveStick(full, moveDeadZone(p.getFloat(MainActivity.PREF_MOVE_DEAD_ZONE, MOVE_DEAD_ZONE_DP), full));
        }
    }

    private AudioRouteWatcher audioRoute;

    @Override
    protected void onDestroy() {
        if (audioRoute != null) audioRoute.stop();
        super.onDestroy();
    }

    // The gyro is read while the game is in front.
    @Override
    protected void onResume() {
        super.onResume();
        if (gyro != null) gyro.start();
        consolePoll.removeCallbacks(consoleTick);
        consolePoll.postDelayed(consoleTick, 1000L);
    }

    @Override
    protected void onPause() {
        if (gyro != null) gyro.stop();
        consolePoll.removeCallbacks(consoleTick);
        super.onPause();
    }

    // A real pad's input hides the touch controls (Ut2004TouchOverlayView.onRealPadInput); SDL still gets every event.
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // While a connection is being made, B (or Back) cancels it.
        if (loading && loadingServer != null
                && (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B || event.getKeyCode() == KeyEvent.KEYCODE_BACK)) {
            if (event.getAction() == KeyEvent.ACTION_UP) cancelJoin();
            return true;
        }
        if (touchOverlay != null && isPadPress(event)) touchOverlay.onRealPadInput();
        int code = event.getKeyCode();
        if ((code == KeyEvent.KEYCODE_BUTTON_SELECT || code == KeyEvent.KEYCODE_BUTTON_START) && chord != null
                && (settingsMenu == null || !settingsMenu.isShowing())) {
            // Select + Start together open the settings; either alone reaches the game as before.
            boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
            if (!down || event.getRepeatCount() == 0) {
                int button = code == KeyEvent.KEYCODE_BUTTON_START ? 1 : 0;
                chordDevice[button] = event.getDeviceId();
                chord.key(button, event.getDeviceId(), down);
                if (down) chordHandler.postDelayed(chordFlush, 120L);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (touchOverlay != null && isPadPush(event)) touchOverlay.onRealPadInput();
        return super.dispatchGenericMotionEvent(event);
    }

    /** A game pad's button going down (a pad's own source, or a gamepad key code from any source). */
    static boolean isPadPress(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() != 0) return false;
        return e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK)
                || KeyEvent.isGamepadButton(e.getKeyCode());
    }

    private static final int[] PAD_AXES = {
        MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY,
        MotionEvent.AXIS_RZ, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_LTRIGGER,
        MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, MotionEvent.AXIS_BRAKE,
    };

    /** A pad's stick, trigger or hat pushed at least half way (a resting stick's drift stays below). */
    static boolean isPadPush(MotionEvent e) {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
        for (int axis : PAD_AXES) if (Math.abs(e.getAxisValue(axis)) >= 0.5f) return true;
        return false;
    }

    /**
     * Locate the UT2004 game tree, honoring the storage choice on the launch Intent
     * ({@link #EXTRA_STORAGE_MODE}, read before super.onCreate):
     *   - {@code internal} -> app-private {@link #internalRoot} if it holds a game tree, else fall
     *     through to the external auto-detect (graceful: an empty internal copy still boots off the card).
     *   - {@code external} -> {@link #resolveExternalRoot} (the complete, slow FUSE tree).
     *   - no extra (a cold recents relaunch) -> prefer a populated internal copy, else auto-detect.
     * A folder outside the app's own needs All files access, which MainActivity asks for before
     * starting the game from there.
     */
    private File resolveDataRoot() {
        String mode = getIntent() != null ? getIntent().getStringExtra(EXTRA_STORAGE_MODE) : null;
        File internal = internalRoot(this);
        if (MODE_INTERNAL.equals(mode)) {
            if (hasGameTree(internal)) {
                Log.i(TAG, "data root (internal /data, requested): " + internal);
                return internal;
            }
            Log.w(TAG, "internal storage requested but empty (" + internal + "); using external");
            return resolveExternalRoot(this);
        }
        if (MODE_EXTERNAL.equals(mode)) {
            return resolveExternalRoot(this);
        }
        // No extra (cold recents launch of the game process): prefer a populated internal copy.
        if (hasGameTree(internal)) {
            Log.i(TAG, "data root (internal /data, recents default): " + internal);
            return internal;
        }
        return resolveExternalRoot(this);
    }

    /**
     * The external (slow FUSE) game tree. Prefer internal primary storage (/sdcard/UT2004 -- emulator
     * + phones with room), else scan secondary volumes (a physical SD card): derive each volume root from
     * the app's external-files dirs and look for &lt;volume&gt;/UT2004, then the app-specific
     * &lt;...&gt;/files/UT2004 (the one place that needs no permission). Static so MainActivity's
     * launcher uses the exact same source for copy-to-internal and the external-size readout.
     */
    static File resolveExternalRoot(Context ctx) {
        File primary = new File(Environment.getExternalStorageDirectory(), "UT2004");
        if (hasGameTree(primary)) {
            Log.i(TAG, "external root (internal primary): " + primary);
            return primary;
        }
        File primaryRoms = new File(Environment.getExternalStorageDirectory(), "ROMS/PC/UT2004");
        if (hasGameTree(primaryRoms)) return primaryRoms;
        try {
            for (File appDir : ctx.getExternalFilesDirs(null)) {
                if (appDir == null) continue;
                // appDir = <volume>/Android/data/<pkg>/files ; the volume root is 4 levels up.
                File vol = appDir;
                for (int i = 0; i < 4 && vol != null; i++) vol = vol.getParentFile();
                if (vol != null) {
                    File atRoot = new File(vol, "UT2004");
                    if (hasGameTree(atRoot)) {
                        Log.i(TAG, "external root (secondary volume): " + atRoot);
                        return atRoot;
                    }
                }
                File inApp = new File(appDir, "UT2004");
                if (hasGameTree(inApp)) {
                    Log.i(TAG, "external root (app-specific dir): " + inApp);
                    return inApp;
                }
                // The layout of the handheld frontends: <volume>/ROMS/PC/UT2004.
                if (vol != null) {
                    File roms = new File(vol, "ROMS/PC/UT2004");
                    if (hasGameTree(roms)) {
                        Log.i(TAG, "external root (ROMS/PC): " + roms);
                        return roms;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "secondary-volume data-root scan failed", t);
        }
        Log.w(TAG, "no UT2004/System found on any volume; defaulting to " + primary);
        return primary;
    }

    @Override
    protected String[] getLibraries() {
        return new String[] {
            "SDL2",
            "UT2004",
        };
    }

    @Override
    protected String[] getArguments() {
        // Engine writes (UT2004.log, UT2004.ini, User.ini, config flush) land in the cwd
        // (<dataRoot>/System), the engine's default; "-usehomedir" would redirect them to $HOME (the
        // app's, set in the JNI bridge), which nothing on Android wants.
        //
        // CPUSPEED=3000: ARM has no rdtsc and /proc/cpuinfo has no "cpu MHz", so Core's CheckCpuSpeed
        // (UnUnix.cpp, the UE_NO_X86_INTRIN path) appErrors ("Please specify CPUSPEED=x on cmdline.")
        // without it. The web passes the same value. GSecondsPerCycle is pinned on that path anyway,
        // so the exact value is non-critical.
        //
        // Anything on EXTRA_ARGS goes first: UGameEngine::Init takes the first command-line token as
        // the travel URL (UnGame.cpp) and rejects a global option in that slot, falling back to
        // DefaultLocalMap, so the map has to be argv[1]. The web boot builds the same order.
        //
        // Split on whitespace: a UT2004 URL has none in it (options are '?'-separated), so this needs
        // no quoting rules of its own.
        String extra = getIntent() != null ? getIntent().getStringExtra(EXTRA_ARGS) : null;
        // The game's language: the saved choice, else the device's when the game has it, else English.
        String language = GameLanguage.argument(GameLanguage.effective(
                getSharedPreferences(MainActivity.PREFS, MODE_MULTI_PROCESS), GameLanguage.available(dataRootDir)));
        Log.i(TAG, "game language: " + language);
        // The options kept by the console menu and the player's name go back to the engine at every start.
        java.util.List<String> kept = new java.util.ArrayList<String>();
        kept.add(language);
        android.content.SharedPreferences launcher = getSharedPreferences(MainActivity.PREFS, MODE_MULTI_PROCESS);
        kept.addAll(GameSettings.launchArguments(launcher, GameSettings.ALL));
        String playerName = GameSettings.playerNameArgument(launcher);
        if (playerName != null) kept.add(playerName);
        kept.addAll(GameSettings.statsArguments(launcher));
        // Upscaling: the render device draws at the chosen percent and scales up (the surface stays native).
        int upscale = launcher.getInt(PREF_UPSCALE, 0), scale = launcher.getInt(PREF_RENDER_SCALE, 100);
        if (upscale > 0 && scale < 100) {
            kept.add("-ini:System:[GL4ESDrv.GL4ESRenderDevice]:UpscaleMode=" + upscale);
            kept.add("-ini:System:[GL4ESDrv.GL4ESRenderDevice]:UpscalePercent=" + scale);
        } else {
            kept.add("-ini:System:[GL4ESDrv.GL4ESRenderDevice]:UpscaleMode=0");
        }
        int fpsCap = launcher.getInt(PREF_FPS_CAP, 0);
        if (fpsCap > 0) kept.add("-ini:System:[Engine.Engine]:FrameRateCap=" + fpsCap);
        else kept.add("-ini:System:[Engine.Engine]:FrameRateCap=0");
        // The game opens on the Nvidia logo and its intro film; its NoIntro map goes straight to the menu.
        if (launcher.getBoolean(PREF_SKIP_INTRO, true) && new File(dataRootDir, "Maps/NoIntro.ut2").isFile())
            kept.add("-ini:System:[URL]:LocalMap=NoIntro.ut2");
        kept.add("CPUSPEED=3000");
        String[] parts = extra == null || extra.trim().isEmpty() ? new String[0] : extra.trim().split("\\s+");
        String[] out = new String[parts.length + kept.size()];
        System.arraycopy(parts, 0, out, 0, parts.length);
        for (int i = 0; i < kept.size(); i++) out[parts.length + i] = kept.get(i);
        Log.i(TAG, "extra engine arguments (first, so a travel URL is argv[1]): " + extra);
        return out;
    }

    /**
     * Full-screen touch controls, ported from the UTA (UT99-Android) overlay and rewired for UT2004.
     * Left half = analog move stick; right half = relative drag-look; circular FIRE/ALTFIRE/JUMP/
     * CROUCH/NEXT/MENU buttons. A second free touch on the right half becomes Fire while the first
     * keeps aiming. Disables itself (and passes touches through to SDL) while a menu is up. A real pad's input
     * hides the controls until the screen is touched: in play that touch only shows them, in a menu it is still
     * the menu's.
     */
    private static final class Ut2004TouchOverlayView extends View {
        private final GameActivity activity;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final SparseArray<TouchRole> roles = new SparseArray<TouchRole>();
        private final Bitmap iconFire, iconAltFire, iconJump, iconCrouch, iconNext, iconMenu;

        private long lastMenuReadMs;
        private boolean menuVisible = false;
        private float leftBaseX, leftBaseY, rightLastX, rightLastY, lx, ly;
        private boolean fireButton, altFire, jump, crouch, next, menu, fire;
        private int rightFireAssistCount = 0;
        // Hidden by a real pad's input until the screen is touched; revealing: the touch that showed them, until it lifts.
        private boolean padHidden = false, revealing = false;

        private enum TouchRole { LEFT_STICK, RIGHT_LOOK, RIGHT_FIRE_ASSIST, FIRE, ALTFIRE, JUMP, CROUCH, NEXT, MENU }

        // The move stick: full tilt this far from the held point (dp, the same on every screen), nothing within the
        // dead zone (a resting finger); past full tilt the held point follows the finger.
        private float moveFullTiltDp, moveDeadZoneDp;
        private final RectF gear = new RectF();

        void setMoveStick(float fullTiltDp, float deadZoneDp) {
            moveFullTiltDp = fullTiltDp;
            moveDeadZoneDp = deadZoneDp;
        }

        void releaseInputs() { releaseAll(); roles.clear(); }

        /** The settings gear, top right, in the size of the pad's round buttons. */
        private void layoutGear(float w, float h) {
            float s = Math.min(w, h);
            float pad = Math.max(10f, s * 0.020f);
            float r = Math.max(50f, s * 0.0705f) * 0.72f;
            gear.set(w - pad - 2f * r, pad, w - pad, pad + 2f * r);
        }

        private void drawGear(Canvas canvas) {
            float cx = gear.centerX(), cy = gear.centerY(), r = gear.width() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x66000000);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(0xCCFFFFFF);
            paint.setStrokeWidth(r * 0.12f);
            canvas.drawCircle(cx, cy, r * 0.38f, paint);
            canvas.drawCircle(cx, cy, r * 0.16f, paint);
            paint.setStrokeWidth(r * 0.2f);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4.0;
                canvas.drawLine(cx + (float) Math.cos(a) * r * 0.46f, cy + (float) Math.sin(a) * r * 0.46f,
                        cx + (float) Math.cos(a) * r * 0.64f, cy + (float) Math.sin(a) * r * 0.64f, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        Ut2004TouchOverlayView(GameActivity activity) {
            super(activity);
            this.activity = activity;
            Intent in = activity.getIntent();
            moveFullTiltDp = moveFullTilt(in != null ? in.getFloatExtra(EXTRA_MOVE_FULL_TILT_DP, MOVE_FULL_TILT_DP) : MOVE_FULL_TILT_DP);
            moveDeadZoneDp = moveDeadZone(in != null ? in.getFloatExtra(EXTRA_MOVE_DEAD_ZONE_DP, MOVE_DEAD_ZONE_DP) : MOVE_DEAD_ZONE_DP,
                    moveFullTiltDp);
            Log.i(TAG, String.format(Locale.US, "touch move stick: full tilt %.1f dp, dead zone %.1f dp", moveFullTiltDp, moveDeadZoneDp));
            setWillNotDraw(false);
            setFocusable(false);
            iconFire = loadIcon("touch_overlay/fire.png");
            iconAltFire = loadIcon("touch_overlay/alternate-fire.png");
            iconJump = loadIcon("touch_overlay/jump.png");
            iconCrouch = loadIcon("touch_overlay/crouch.png");
            iconNext = loadIcon("touch_overlay/next-weapon.png");
            iconMenu = loadIcon("touch_overlay/menu.png");
        }

        // Periodic invalidate while the overlay can be seen, so it shows/hides promptly when menu state flips.
        private final Runnable redrawRunnable = new Runnable() {
            @Override public void run() { invalidate(); postDelayed(this, 66L); }
        };

        @Override public void onVisibilityAggregated(boolean isVisible) {
            super.onVisibilityAggregated(isVisible);
            removeCallbacks(redrawRunnable);
            if (isVisible) postDelayed(redrawRunnable, 66L);
        }

        /** A real pad's button or stick (GameActivity): the controls hide until the screen is touched. */
        void onRealPadInput() {
            if (padHidden) return;
            padHidden = true;
            releaseAll();
            roles.clear();
            invalidate();
        }

        private Bitmap loadIcon(String assetPath) {
            try {
                InputStream in = activity.getAssets().open(assetPath);
                try { return BitmapFactory.decodeStream(in); }
                finally { in.close(); }
            } catch (Throwable t) {
                Log.w(TAG, "touch overlay missing icon " + assetPath, t);
                return null;
            }
        }

        private void refreshMenuState(boolean force) {
            long now = SystemClock.uptimeMillis();
            if (force || now - lastMenuReadMs > 120L) {
                lastMenuReadMs = now;
                try { menuVisible = nativeIsMenuVisible(); } catch (Throwable t) { menuVisible = false; }
            }
        }

        private boolean active(boolean force) { refreshMenuState(force); return !menuVisible; }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            refreshMenuState(false);
            if (padHidden || canvas == null) return;
            layoutGear(getWidth(), getHeight());
            drawGear(canvas);
            if (menuVisible) return;
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float s = Math.min(w, h);
            float pad = Math.max(10f, s * 0.020f);
            float r = Math.max(50f, s * 0.0705f);
            float gap = Math.max(12f, s * 0.018f);

            drawIconButton(canvas, pad + r * 0.72f, pad + r * 0.72f, r * 0.72f, iconMenu);
            float actionY1 = h * 0.42f + r * 2.0f;
            float actionY2 = actionY1 + r * 2.0f + gap;
            float nextY = actionY1 - r * 2.0f - gap;
            drawIconButton(canvas, w - pad - r, nextY, r, iconNext);
            drawIconButton(canvas, w - pad - r, actionY1, r, iconFire);
            drawIconButton(canvas, w - pad - r, actionY2, r, iconAltFire);

            float bottomY = h - pad - r;
            float bottomShiftLeft = r;
            drawIconButton(canvas, w - pad - r - bottomShiftLeft, bottomY, r, iconCrouch);
            drawIconButton(canvas, w - pad - r * 3.05f - gap - bottomShiftLeft, bottomY, r, iconJump);
        }

        private void drawIconButton(Canvas canvas, float cx, float cy, float r, Bitmap icon) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x06202020);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, r * 0.055f));
            paint.setColor(0x1AFFFFFF);
            canvas.drawCircle(cx, cy, r, paint);
            if (icon != null) {
                float iconR = r * 0.64f;
                rect.set(cx - iconR, cy - iconR, cx + iconR, cy + iconR);
                paint.setStyle(Paint.Style.FILL);
                paint.setAlpha(40);
                canvas.drawBitmap(icon, null, rect, paint);
                paint.setAlpha(255);
            }
        }

        private boolean hasActiveRightLookPointer() {
            for (int i = 0; i < roles.size(); ++i)
                if (roles.valueAt(i) == TouchRole.RIGHT_LOOK) return true;
            return false;
        }

        private TouchRole resolveRole(float x, float y) {
            TouchRole role = hitRole(x, y);
            // Second free touch on the right half = Fire while the original pointer keeps aiming.
            if (role == TouchRole.RIGHT_LOOK && x >= getWidth() * 0.5f && hasActiveRightLookPointer())
                return TouchRole.RIGHT_FIRE_ASSIST;
            return role;
        }

        private TouchRole hitRole(float x, float y) {
            float w = getWidth(), h = getHeight(), s = Math.min(w, h);
            float pad = Math.max(10f, s * 0.020f), r = Math.max(50f, s * 0.0705f), gap = Math.max(12f, s * 0.018f);
            if (insideCircle(x, y, pad + r * 0.72f, pad + r * 0.72f, r * 1.10f)) return TouchRole.MENU;
            float actionY1 = h * 0.42f + r * 2.0f, actionY2 = actionY1 + r * 2.0f + gap, nextY = actionY1 - r * 2.0f - gap;
            if (insideCircle(x, y, w - pad - r, nextY, r * 1.35f)) return TouchRole.NEXT;
            if (insideCircle(x, y, w - pad - r, actionY1, r * 1.35f)) return TouchRole.FIRE;
            if (insideCircle(x, y, w - pad - r, actionY2, r * 1.35f)) return TouchRole.ALTFIRE;
            float bottomY = h - pad - r, bottomShiftLeft = r;
            if (insideCircle(x, y, w - pad - r - bottomShiftLeft, bottomY, r * 1.35f)) return TouchRole.CROUCH;
            if (insideCircle(x, y, w - pad - r * 3.05f - gap - bottomShiftLeft, bottomY, r * 1.35f)) return TouchRole.JUMP;
            return x < w * 0.5f ? TouchRole.LEFT_STICK : TouchRole.RIGHT_LOOK;
        }

        private boolean insideCircle(float x, float y, float cx, float cy, float r) {
            float dx = x - cx, dy = y - cy;
            return dx * dx + dy * dy <= r * r;
        }

        /** The move stick's axes: the drag's direction, its tilt from the dead zone's edge to full tilt. */
        private void moveStick(float x, float y, boolean down) {
            float density = getResources().getDisplayMetrics().density;
            float full = moveFullTiltDp * density, dead = moveDeadZoneDp * density;
            float dx = x - leftBaseX, dy = y - leftBaseY, len = (float) Math.hypot(dx, dy);
            if (len > full) {
                float k = (len - full) / len;
                leftBaseX += dx * k;
                leftBaseY += dy * k;
                dx -= dx * k;
                dy -= dy * k;
                len = full;
            }
            float m = down && len > dead ? (len - dead) / (full - dead) : 0f;
            lx = m > 0f ? dx / len * m : 0f;
            ly = m > 0f ? dy / len * m : 0f;
            nativeTouchAxis(0, lx);
            nativeTouchAxis(1, ly);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event == null) return false;
            int action = event.getActionMasked(), index = event.getActionIndex();
            int pointerId = (index >= 0 && index < event.getPointerCount()) ? event.getPointerId(index) : -1;
            TouchRole existingRole = pointerId >= 0 ? roles.get(pointerId) : null;

            if (revealing) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) revealing = false;
                return true;
            }
            if (padHidden) {
                if (action == MotionEvent.ACTION_DOWN) {
                    padHidden = false;
                    invalidate();
                    if (!active(true)) return false;
                    revealing = true;
                    return true;
                }
                return active(false);
            }

            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                layoutGear(getWidth(), getHeight());
                if (gear.contains(event.getX(index), event.getY(index))) { activity.openSettings(); return true; }
                // Fresh native menu query per new pointer; never consume a menu tap (pass to SDL).
                if (!active(true)) { releaseAll(); roles.clear(); return false; }
                TouchRole role = resolveRole(event.getX(index), event.getY(index));
                roles.put(pointerId, role);
                if (role == TouchRole.LEFT_STICK) { leftBaseX = event.getX(index); leftBaseY = event.getY(index); }
                else if (role == TouchRole.RIGHT_LOOK) { rightLastX = event.getX(index); rightLastY = event.getY(index); }
                if (role == TouchRole.RIGHT_FIRE_ASSIST) addRightFireAssist();
                else updateRole(role, event.getX(index), event.getY(index), true);
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (roles.size() == 0 && !active(true)) return false;
                for (int i = 0; i < event.getPointerCount(); ++i) {
                    TouchRole role = roles.get(event.getPointerId(i));
                    if (role != null && role != TouchRole.RIGHT_FIRE_ASSIST)
                        updateRole(role, event.getX(i), event.getY(i), true);
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) { releaseAll(); roles.clear(); return true; }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                if (existingRole != null) {
                    if (existingRole == TouchRole.RIGHT_FIRE_ASSIST) removeRightFireAssist();
                    else updateRole(existingRole, event.getX(index), event.getY(index), false);
                    roles.remove(pointerId);
                    return true;
                }
                if (!active(true)) return false;
            }
            return roles.size() > 0;
        }

        private void syncFire() {
            boolean want = fireButton || rightFireAssistCount > 0;
            if (fire != want) { fire = want; nativeTouchButton(BTN_FIRE, want); }
        }
        private void addRightFireAssist() { rightFireAssistCount++; syncFire(); }
        private void removeRightFireAssist() { if (rightFireAssistCount > 0) rightFireAssistCount--; syncFire(); }

        private void updateRole(TouchRole role, float x, float y, boolean down) {
            switch (role) {
                case LEFT_STICK:
                    moveStick(x, y, down);
                    break;
                case RIGHT_LOOK:
                    if (down) {
                        float dx = x - rightLastX, dy = y - rightLastY;
                        rightLastX = x; rightLastY = y;
                        // Raw pixel deltas -> mouse-look (native folds them onto IK_MouseX/Y).
                        if (dx != 0f || dy != 0f) nativeTouchLook(dx, dy);
                    }
                    break;
                case RIGHT_FIRE_ASSIST: break;
                case FIRE:    setFireButton(down); break;
                case ALTFIRE: if (altFire != down) { altFire = down; nativeTouchButton(BTN_ALTFIRE, down); } break;
                case JUMP:    if (jump != down)    { jump = down;    nativeTouchButton(BTN_JUMP, down); } break;
                case CROUCH:  if (crouch != down)  { crouch = down;  nativeTouchButton(BTN_CROUCH, down); } break;
                case NEXT:    if (next != down)    { next = down;    if (down) nativeTouchButton(BTN_NEXTWEAPON, true); } break;
                case MENU:    if (menu != down)    { menu = down;    nativeTouchButton(BTN_MENU, down); } break;
            }
        }

        private void setFireButton(boolean down) {
            if (fireButton != down) { fireButton = down; syncFire(); }
        }

        private void releaseAll() {
            if (lx != 0f || ly != 0f) { lx = ly = 0f; nativeTouchAxis(0, 0f); nativeTouchAxis(1, 0f); }
            if (fire || fireButton || rightFireAssistCount > 0) {
                fire = false; fireButton = false; rightFireAssistCount = 0; nativeTouchButton(BTN_FIRE, false);
            }
            if (altFire) { altFire = false; nativeTouchButton(BTN_ALTFIRE, false); }
            if (jump)    { jump = false;    nativeTouchButton(BTN_JUMP, false); }
            if (crouch)  { crouch = false;  nativeTouchButton(BTN_CROUCH, false); }
            if (menu)    { menu = false;    nativeTouchButton(BTN_MENU, false); }
            next = false;
        }
    }
}
