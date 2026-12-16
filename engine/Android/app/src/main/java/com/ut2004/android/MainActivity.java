package com.ut2004.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

/**
 * Launcher: which game folder the game runs from, and getting the game into it.
 *
 * The engine reads its game folder by path. Internal storage (app-private /data, {@code getFilesDir()},
 * fast, deleted with the app) needs no permission: "Choose the UT2004 folder" opens Android's folder
 * picker, which gives the app that folder only, and tr("Install / copy the game…", "Installer / copier le jeu…") copies it in (only what is
 * new or changed; with no folder chosen yet it opens the picker first). A UT2004 folder in the app's own
 * folder on a volume (Android/data/com.ut2004.android/files/UT2004) is read in place without permission
 * too; running in place from anywhere else on shared storage (/sdcard/UT2004, an SD card's UT2004) needs
 * All files access (Android 11 and later; the storage permission before that): starting from there
 * without it asks to allow it or to copy the game to internal storage instead. tr("Clear internal storage", "Vider le stockage interne")
 * deletes the internal copy; "Copy settings and saves" writes the internal copy's inis and saves back to
 * the chosen folder. The touch move stick's distances and gyro aiming (on or off, and its sensitivities:
 * {@link GyroAim}) are the player's too.
 *
 * The storage choice is conveyed to the separate ":game" process via an Intent extra
 * ({@link GameActivity#EXTRA_STORAGE_MODE}); default-mode SharedPreferences would not be multi-process
 * safe, so they only keep the launcher's own choices. Start game also runs by itself after a countdown
 * that runs only while the page is in view and that the first touch, key or pad button stops.
 *
 * All widgets are built programmatically (the app has no androidx/Material dep and no XML layouts),
 * the same pattern as GameActivity's touch overlay.
 */
public class MainActivity extends Activity {
    private static final String TAG = "UT2004";
    private static final int COUNTDOWN_SECS = 3;
    private static final int REQ_STORAGE_PERMISSION = 1;
    private static final int REQ_PICK_FOLDER = 2;
    static final String PREFS = "launcher";
    /** The game asked for a restart (language change): start it again once its process has ended. */
    static final String EXTRA_RESTART = "com.ut2004.android.RESTART";
    private static final String PREF_EXTERNAL = "runFromExternal";
    private static final String PREF_FOLDER = "folderUri";
    static final String PREF_MOVE_FULL_TILT = "moveFullTiltDp";
    static final String PREF_MOVE_DEAD_ZONE = "moveDeadZoneDp";
    static final String PREF_GYRO_AIM = "gyroAim";
    static final String PREF_GYRO_YAW = "gyroYawScale";
    static final String PREF_GYRO_PITCH = "gyroPitchScale";
    // The game's own settings and saves, relative to the game folder.
    private static final String[] SETTINGS_AND_SAVES = { "System/UT2004.ini", "System/User.ini", "Save" };

    private boolean launcherShown = false;
    private boolean opRunning = false;
    private boolean gameLaunched = false;
    private boolean startWhenAllowed = false;  // back from the access request with access: start the game
    private boolean copyAfterPick = false;     // a folder picked for a copy: copy it

    private Switch storageSwitch;
    private Button startButton, pickButton, copyButton, clearButton, exportButton;
    private TextView statusText, progressText;
    private ProgressBar progressBar;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean countdownActive = false;
    private int countdownRemaining = 0;
    private final Runnable countdownTick = new Runnable() {
        @Override public void run() {
            if (!countdownActive) return;
            countdownRemaining--;
            if (countdownRemaining <= 0) {
                countdownActive = false;
                launchGame();
            } else {
                startButton.setText(tr("Start game (", "Lancer le jeu (") + countdownRemaining + ")");
                ui.postDelayed(this, 1000L);
            }
        }
    };

    // Also written by the in-game menu, which runs in the game process: reread the file on every access.
    @SuppressWarnings("deprecation")
    private SharedPreferences prefs() { return getSharedPreferences(PREFS, MODE_MULTI_PROCESS); }

    // ---- first run and direct start ---------------------------------------------------------------

    /** The action of the "Settings" shortcut: the launcher stays up instead of starting the game. */
    static final String ACTION_SETTINGS = "com.ut2004.android.SETTINGS";

    private LinearLayout setupBox;

    /** The launcher's text in the device's language: French, else English. */
    private static String tr(String en, String fr) {
        return "fr".equals(Locale.getDefault().getLanguage()) ? fr : en;
    }

    /** True when the folder the switch points at holds the game. */
    private boolean gameReady() {
        return storageSwitch.isChecked() ? GameActivity.hasGameTree(GameActivity.resolveExternalRoot(this)) : GameActivity.hasGameTree(GameActivity.internalRoot(this));
    }

    private boolean settingsRequested() {
        Intent in = getIntent();
        return in != null && ACTION_SETTINGS.equals(in.getAction());
    }

    /** Shown while the game is missing: how to bring its files in. Gone once a folder holds them. */
    private void buildSetupBox(LinearLayout col) {
        setupBox = new LinearLayout(this);
        setupBox.setOrientation(LinearLayout.VERTICAL);
        setupBox.setPadding(dp(16), dp(14), dp(16), dp(14));
        setupBox.setBackgroundColor(0xFF1B2230);
        col.addView(setupBox, wide(ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView head = new TextView(this);
        head.setText(tr("Game files needed", "Fichiers du jeu requis"));
        head.setTextColor(0xFFE8B34A);
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        setupBox.addView(head);

        TextView body = new TextView(this);
        body.setText(tr("This app does not contain the game. Choose the UT2004 folder of your installation (it holds "
                + "System, Maps, Textures…): it is copied to internal storage, and from then on the game starts by "
                + "itself.",
                "Cette application ne contient pas le jeu. Choisis le dossier UT2004 de ton installation (il contient "
                + "System, Maps, Textures…) : il est copié dans le stockage interne, puis le jeu se lance tout seul "
                + "à chaque démarrage."));
        body.setTextColor(0xFFECEFF3);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        body.setPadding(0, dp(8), 0, dp(6));
        setupBox.addView(body);

        Button provide = new Button(this);
        provide.setText(tr("Choose the game folder and copy it", "Choisir le dossier du jeu et le copier"));
        provide.setAllCaps(false);
        provide.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        setupBox.addView(provide, wide(dp(56)));
        provide.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doCopyToInternal(); }
        });

        Button inPlace = new Button(this);
        inPlace.setText(tr("Or play from the folder in place (all files access)",
                "Ou jouer depuis le dossier sur place (accès à tous les fichiers)"));
        inPlace.setAllCaps(false);
        inPlace.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        setupBox.addView(inPlace, wide(dp(48)));
        inPlace.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                storageSwitch.setChecked(true);
                launchGame();
            }
        });
        provide.requestFocus();
    }

    /** Shows the first-run box while the game is missing; the start button is only for a game that is there. */
    private void updateSetupBox() {
        if (setupBox == null || storageSwitch == null) return;
        boolean ready = gameReady();
        setupBox.setVisibility(ready ? View.GONE : View.VISIBLE);
        startButton.setVisibility(ready ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_RESTART, false)) {
            // The old game process needs a moment to end before a new one can start.
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (launcherShown && gameReady()) {
                        launchGame();
                        if (gameLaunched) finish();
                    }
                }
            }, 3000L);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        gameLaunched = false; // returning from the game (or first show) -- re-arm Start
        if (!launcherShown) {
            showLauncher();
        } else {
            // Returning from the game (Back), the picker or the settings screen -- refresh, but don't auto-relaunch.
            cancelCountdown(true);
            refreshStatusAsync();
            if (startWhenAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startWhenAllowed = false;
                if (hasAllFilesAccess()) launchGame();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // The countdown runs only while the page is in view: not with the screen off or behind another app.
        cancelCountdown(true);
    }

    // ---- launcher UI ----------------------------------------------------------------------------

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private void showLauncher() {
        launcherShown = true;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0E1013);
        scroll.setFillViewport(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), dp(28), dp(24), dp(28));
        col.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(col);

        TextView title = new TextView(this);
        title.setText("UNREAL TOURNAMENT 2004");
        title.setTextColor(0xFFE8B34A);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(20));
        col.addView(title);

        buildSetupBox(col);

        startButton = new Button(this);
        startButton.setText(tr("Start game", "Lancer le jeu"));
        startButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        startButton.setAllCaps(false);
        col.addView(startButton, wide(dp(72)));
        startButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchGame(); }
        });

        // Storage picker: unchecked (left) = internal storage, checked (right) = the UT2004 folder in place.
        TextView pick = new TextView(this);
        pick.setText(tr("Run the game from:", "Lancer le jeu depuis :"));
        pick.setTextColor(0xFFB8BCC2);
        pick.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        pick.setPadding(0, dp(22), 0, dp(4));
        col.addView(pick);

        storageSwitch = new Switch(this);
        storageSwitch.setTextColor(0xFFECEFF3);
        storageSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        storageSwitch.setPadding(0, dp(2), 0, dp(2));
        storageSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton btn, boolean checked) {
                applyStorageSwitchText();
                prefs().edit().putBoolean(PREF_EXTERNAL, checked).apply();
            }
        });
        col.addView(storageSwitch);

        statusText = new TextView(this);
        statusText.setTextColor(0xFF9AA0A8);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        statusText.setPadding(0, dp(16), 0, dp(4));
        statusText.setText(tr("Checking storage…", "Vérification du stockage…"));
        col.addView(statusText);

        // The result of the last operation, under the status where it is seen without scrolling.
        progressText = new TextView(this);
        progressText.setTextColor(0xFFE8B34A);
        progressText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        progressText.setPadding(0, dp(8), 0, dp(4));
        progressText.setVisibility(View.GONE);
        col.addView(progressText);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        col.addView(progressBar, wide(dp(12)));

        pickButton = mkButton(col, tr("Choose the UT2004 folder…", "Choisir le dossier UT2004…"));
        pickButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFolder(); }
        });

        copyButton = mkButton(col, tr("Install / copy the game…", "Installer / copier le jeu…"));
        copyButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doCopyToInternal(); }
        });

        clearButton = mkButton(col, tr("Clear internal storage", "Vider le stockage interne"));
        clearButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doClearInternal(); }
        });

        exportButton = mkButton(col, tr("Copy settings and saves to the UT2004 folder", "Copier réglages et sauvegardes vers le dossier UT2004"));
        exportButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doExportSettings(); }
        });

        buildMoveStickRows(col);
        buildGyroRows(col);
        buildLanguageRow(col);
        buildRendererRow(col);

        TextView hint = new TextView(this);
        hint.setTextColor(0xFF6E747C);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        hint.setPadding(0, dp(26), 0, 0);
        hint.setText(tr("Choose the UT2004 folder (on the device or an SD card) and copy it to internal storage for the ", "Choisis le dossier UT2004 (sur l'appareil ou une carte SD) et copie-le dans le stockage interne pour des chargements ")
                + tr("fastest loading. Playing from the UT2004 folder directly needs access to all files.", "plus rapides. Jouer directement depuis le dossier UT2004 demande l'accès à tous les fichiers."));
        col.addView(hint);

        setContentView(scroll);
        // Out of touch mode, the first navigation key is consumed to leave it and never reaches
        // dispatchKeyEvent: leaving touch mode stops the countdown too.
        scroll.getViewTreeObserver().addOnTouchModeChangeListener(new ViewTreeObserver.OnTouchModeChangeListener() {
            @Override public void onTouchModeChanged(boolean inTouchMode) { if (!inTouchMode) cancelCountdown(true); }
        });

        // The last choice; the first time, internal storage when there is a copy there.
        storageSwitch.setChecked(prefs().getBoolean(PREF_EXTERNAL,
                !GameActivity.hasGameTree(GameActivity.internalRoot(this))));
        applyStorageSwitchText();

        updateSetupBox();
        refreshStatusAsync();
        // The game is there: it starts by itself in a moment (a touch or key opens the settings instead).
        // A newer release is offered first (the countdown only starts once the player has answered).
        // Once the game folder is known this page is not shown at start: the game starts at once. It comes up when
        // the game files are missing, from the "Settings" shortcut, and from the in-game menu's game data page.
        final boolean direct = gameReady() && !settingsRequested();
        if (direct) {
            launcherPage = scroll;
            setContentView(new View(this));
        }
        UpdateChecker.checkThen(this, UpdateChecker.currentBuild(), "UT2004", new Runnable() {
            @Override public void run() {
                if (!direct) return;
                // After a restart asked by the game (a language change) its old process still has to end.
                long wait = getIntent() != null && getIntent().getBooleanExtra(EXTRA_RESTART, false) ? 3000L : 0L;
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        launchGame();
                        if (gameLaunched) finish();
                        else if (launcherPage != null) setContentView(launcherPage); // it could not start: say why
                    }
                }, wait);
            }
        });
    }

    private View launcherPage;

    private Button mkButton(LinearLayout col, String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        col.addView(b, wide(dp(52)));
        return b;
    }

    private LinearLayout.LayoutParams wide(int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height);
        lp.topMargin = dp(6);
        return lp;
    }

    private void applyStorageSwitchText() {
        storageSwitch.setText(storageSwitch.isChecked() ? tr("UT2004 folder (slower)", "Dossier UT2004 (plus lent)") : tr("Internal storage (fast)", "Stockage interne (rapide)"));
    }

    // ---- the touch move stick -------------------------------------------------------------------

    private NumberRow fullTiltRow, deadZoneRow;

    private void buildMoveStickRows(LinearLayout col) {
        label(col, tr("Touch move stick", "Stick de déplacement tactile"), 14f, 0xFFB8BCC2, 20);
        fullTiltRow = new NumberRow(col, tr("Full speed at a drag of (dp)", "Vitesse maximale pour un glissé de (dp)"), PREF_MOVE_FULL_TILT,
                GameActivity.MOVE_FULL_TILT_MIN_DP, GameActivity.MOVE_FULL_TILT_MAX_DP, 1f, GameActivity.MOVE_FULL_TILT_DP) {
            @Override String describe(float v) {
                return String.format(Locale.US, tr("Full speed %.1f mm from where the finger is held", "Vitesse maximale à %.1f mm de l'endroit où le doigt est posé"), v * 25.4f / 160f);
            }
            @Override void changed(float v) { if (deadZoneRow != null) deadZoneRow.refit(); }
        };
        deadZoneRow = new NumberRow(col, tr("Dead zone (dp)", "Zone morte (dp)"), PREF_MOVE_DEAD_ZONE,
                0f, GameActivity.MOVE_DEAD_ZONE_MAX_DP, 0.5f, GameActivity.MOVE_DEAD_ZONE_DP) {
            @Override float limit(float v) { return GameActivity.moveDeadZone(v, fullTiltRow.value()); }
            @Override String describe(float v) {
                return String.format(Locale.US, tr("A finger resting within %.1f mm does not move (always below full speed)", "Un doigt posé à moins de %.1f mm ne déplace pas (toujours sous la vitesse maximale)"), v * 25.4f / 160f);
            }
        };
    }

    /** The touch move stick's full tilt as saved, in its range. */
    private float savedMoveFullTilt() {
        return GameActivity.moveFullTilt(prefs().getFloat(PREF_MOVE_FULL_TILT, GameActivity.MOVE_FULL_TILT_DP));
    }

    /** The touch move stick's dead zone as saved, in its range and below full tilt. */
    private float savedMoveDeadZone() {
        return GameActivity.moveDeadZone(prefs().getFloat(PREF_MOVE_DEAD_ZONE, GameActivity.MOVE_DEAD_ZONE_DP), savedMoveFullTilt());
    }

    // ---- gyro aiming ----------------------------------------------------------------------------

    private Switch gyroSwitch;

    private void buildGyroRows(LinearLayout col) {
        label(col, tr("Gyro aiming", "Visée gyroscopique"), 14f, 0xFFB8BCC2, 20);
        gyroSwitch = new Switch(this);
        gyroSwitch.setTextColor(0xFFECEFF3);
        gyroSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        gyroSwitch.setChecked(prefs().getBoolean(PREF_GYRO_AIM, false));
        gyroSwitch.setText(gyroSwitch.isChecked() ? tr("On", "Activée") : tr("Off", "Désactivée"));
        gyroSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                gyroSwitch.setText(checked ? tr("On", "Activée") : tr("Off", "Désactivée"));
                prefs().edit().putBoolean(PREF_GYRO_AIM, checked).apply();
            }
        });
        col.addView(gyroSwitch);
        label(col, tr("In play, turning or twisting the device turns the view, and tilting it looks up and down.", "En jeu, tourner ou pivoter l'appareil oriente la vue ; l'incliner regarde en haut et en bas."), 12f, 0xFF9AA0A8, 2);
        new NumberRow(col, tr("Horizontal sensitivity", "Sensibilité horizontale"), PREF_GYRO_YAW, GyroAim.SCALE_MIN, GyroAim.SCALE_MAX, 0.05f, GyroAim.SCALE_DEFAULT) {
            @Override String describe(float v) {
                return String.format(Locale.US, tr("The view turns %.2f degrees for each degree the device turns", "La vue tourne de %.2f degré pour chaque degré de rotation de l'appareil"), v);
            }
        };
        new NumberRow(col, tr("Vertical sensitivity", "Sensibilité verticale"), PREF_GYRO_PITCH, GyroAim.SCALE_MIN, GyroAim.SCALE_MAX, 0.05f, GyroAim.SCALE_DEFAULT) {
            @Override String describe(float v) {
                return String.format(Locale.US, tr("The view tilts %.2f degrees for each degree the device tilts", "La vue s'incline de %.2f degré pour chaque degré d'inclinaison de l'appareil"), v);
            }
        };
    }

    /**
     * A number setting: a slider over its steps, a field for the exact value and a line on what it does, saved as it
     * changes. limit() keeps a value inside bounds another setting sets; changed() tells the settings that depend on it.
     */
    private abstract class NumberRow {
        private final String pref;
        private final float min, max, step, def;
        private final SeekBar bar;
        private final EditText field;
        private final TextView note;
        private boolean updating = false;

        NumberRow(LinearLayout col, String title, String pref, float min, float max, float step, float def) {
            this.pref = pref;
            this.min = min;
            this.max = max;
            this.step = step;
            this.def = def;
            label(col, title, 13f, 0xFFB8BCC2, 10);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            col.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bar = new SeekBar(MainActivity.this);
            bar.setMax(Math.round((max - min) / step));
            row.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            field = new EditText(MainActivity.this);
            field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            field.setImeOptions(EditorInfo.IME_ACTION_DONE);
            field.setSingleLine(true);
            field.setTextColor(0xFFECEFF3);
            field.setGravity(Gravity.CENTER);
            row.addView(field, new LinearLayout.LayoutParams(dp(88), ViewGroup.LayoutParams.WRAP_CONTENT));
            note = label(col, "", 12f, 0xFF9AA0A8, 2);
            show(value(), true, true);

            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar b, int progress, boolean fromUser) {
                    if (fromUser && !updating) set(NumberRow.this.min + progress * NumberRow.this.step, false, true);
                }
                @Override public void onStartTrackingTouch(SeekBar b) { cancelCountdown(true); }
                @Override public void onStopTrackingTouch(SeekBar b) {}
            });
            field.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    if (updating) return;
                    float v;
                    try { v = Float.parseFloat(s.toString().trim()); } catch (NumberFormatException e) { v = -1f; }
                    if (v >= NumberRow.this.min && v <= NumberRow.this.max) set(v, true, false);
                    else note.setText(String.format(Locale.US, tr("Enter a value from %s to %s.", "Entre une valeur de %s à %s."),
                            format(NumberRow.this.min), format(NumberRow.this.max)));
                }
            });
        }

        float limit(float v) { return v; }
        abstract String describe(float v);
        void changed(float v) {}

        /** The saved value, in its range and its limit. */
        float value() { return limit(Math.max(min, Math.min(max, prefs().getFloat(pref, def)))); }

        /** Takes the saved value through limit() again: a setting it depends on moved. */
        void refit() {
            float v = value();
            prefs().edit().putFloat(pref, v).apply();
            show(v, true, true);
        }

        private void set(float v, boolean moveBar, boolean writeField) {
            float kept = limit(v);
            prefs().edit().putFloat(pref, kept).apply();
            show(kept, moveBar || kept != v, writeField || kept != v);
            changed(kept);
        }

        private void show(float v, boolean moveBar, boolean writeField) {
            updating = true;
            if (moveBar) bar.setProgress(Math.round((v - min) / step));
            if (writeField) field.setText(format(v));
            updating = false;
            note.setText(describe(v));
        }
    }

    /** Up to two decimals, without trailing zeros. */
    private static String format(float v) {
        String s = String.format(Locale.US, "%.2f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private TextView label(LinearLayout col, String text, float sp, int color, int top) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(top), 0, dp(4));
        col.addView(t);
        return t;
    }

    // ---- start + countdown ----------------------------------------------------------------------

    private void startCountdown() {
        countdownActive = true;
        countdownRemaining = COUNTDOWN_SECS;
        startButton.setText(tr("Start game (", "Lancer le jeu (") + countdownRemaining + ")");
        ui.postDelayed(countdownTick, 1000L);
    }

    /** Stops a running countdown; relabel also clears a count left on the button by a countdown that ran out. */
    private void cancelCountdown(boolean relabel) {
        if (countdownActive) {
            countdownActive = false;
            ui.removeCallbacks(countdownTick);
        }
        if (relabel && startButton != null) startButton.setText(tr("Start game", "Lancer le jeu"));
    }

    /** First touch anywhere cancels the auto-start countdown, then passes through so the tap still acts. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (countdownActive && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            cancelCountdown(true);
        }
        return super.dispatchTouchEvent(ev);
    }

    /** So does the first key or pad button. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        if (countdownActive && ev.getAction() == KeyEvent.ACTION_DOWN) cancelCountdown(true);
        return super.dispatchKeyEvent(ev);
    }

    private void launchGame() {
        if (opRunning || gameLaunched) return; // don't launch mid-copy, and never twice (countdown+tap race)
        String mode = storageSwitch.isChecked() ? GameActivity.MODE_EXTERNAL : GameActivity.MODE_INTERNAL;
        if (GameActivity.MODE_INTERNAL.equals(mode)) {
            // Internal selected but no local copy: tell the user rather than silently booting the UT2004
            // folder (resolveDataRoot still has that fallback as a defensive net for a cold recents relaunch).
            if (!GameActivity.hasGameTree(GameActivity.internalRoot(this))) {
                cancelCountdown(true);
                showMessage(tr("There's no game in internal storage yet. Copy it from the UT2004 folder first.", "Aucun jeu dans le stockage interne. Copie-le d'abord depuis le dossier UT2004."));
                return;
            }
        } else {
            File root = GameActivity.resolveExternalRoot(this);
            if (!GameActivity.hasGameTree(root)) {
                cancelCountdown(true);
                if (!hasAllFilesAccess()) askAllFilesAccess();
                else showMessage(tr("No game folder at ", "Aucun dossier de jeu dans ") + root + tr(" (it needs System/Core.u).", " (il faut System/Core.u)."));
                return;
            }
        }
        gameLaunched = true;
        cancelCountdown(false);
        float fullTilt = savedMoveFullTilt(), deadZone = savedMoveDeadZone();
        Log.i(TAG, "launching game, storage=" + mode + ", move stick " + fullTilt + "/" + deadZone + " dp");
        Intent i = new Intent(this, GameActivity.class);
        i.putExtra(GameActivity.EXTRA_STORAGE_MODE, mode);
        i.putExtra(GameActivity.EXTRA_MOVE_FULL_TILT_DP, fullTilt);
        i.putExtra(GameActivity.EXTRA_MOVE_DEAD_ZONE_DP, deadZone);
        i.putExtra(GyroAim.EXTRA_GYRO_AIM, prefs().getBoolean(PREF_GYRO_AIM, false));
        i.putExtra(GyroAim.EXTRA_GYRO_YAW_SCALE, GyroAim.scale(prefs().getFloat(PREF_GYRO_YAW, GyroAim.SCALE_DEFAULT)));
        i.putExtra(GyroAim.EXTRA_GYRO_PITCH_SCALE, GyroAim.scale(prefs().getFloat(PREF_GYRO_PITCH, GyroAim.SCALE_DEFAULT)));
        // Forward an extra engine command line (a travel URL) if this launcher was itself started
        // with one — see GameActivity.EXTRA_ARGS. GameActivity is not exported, so this hop is the
        // only route an `adb shell am start` has into the game process.
        String extraArgs = getIntent() != null
                ? getIntent().getStringExtra(GameActivity.EXTRA_ARGS) : null;
        // The renderer chosen below goes after them (an adb command line's own -*RENDERER switch comes first).
        String args = ((extraArgs != null ? extraArgs.trim() : "") + " " + prefs().getString(PREF_RENDERER, "")).trim();
        if (!args.isEmpty()) {
            i.putExtra(GameActivity.EXTRA_ARGS, args);
            Log.i(TAG, "forwarding engine arguments: " + args);
        }
        startActivity(i);
        // Deliberately not finish() -- Back from the game returns to this launcher.
    }

    // ---- access to the UT2004 folder in place ---------------------------------------------------

    /** All files access (Android 11 and later); the storage permission before that. */
    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Playing in place from the UT2004 folder needs All files access; copying the game to internal storage
     * does not. Allow access opens the system's page for it (the permission dialog before Android 11), and
     * the game starts when the player comes back with it on.
     */
    private void askAllFilesAccess() {
        new AlertDialog.Builder(this)
                .setTitle(tr("Allow access to all files?", "Autoriser l'accès à tous les fichiers ?"))
                .setMessage(tr("To play from the UT2004 folder, UT2004 needs access to all files. Or copy the game to ", "Pour jouer depuis le dossier UT2004, l'application a besoin de l'accès à tous les fichiers. Ou copie le jeu dans ")
                        + tr("internal storage — no access needed.", "le stockage interne : aucun accès requis."))
                .setNeutralButton(tr("Install / copy the game…", "Installer / copier le jeu…"), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { doCopyToInternal(); }
                })
                .setPositiveButton(tr("Allow access", "Autoriser"), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { requestAllFilesAccess(); }
                })
                .setNegativeButton(tr("Cancel", "Annuler"), null)
                .show();
    }

    private void requestAllFilesAccess() {
        startWhenAllowed = true;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            requestPermissions(new String[] {
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE }, REQ_STORAGE_PERMISSION);
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            Log.e(TAG, "per-app All-files-access settings unavailable; opening the global list", e);
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_STORAGE_PERMISSION) return;
        refreshStatusAsync();
        if (startWhenAllowed) {
            startWhenAllowed = false;
            if (hasAllFilesAccess()) launchGame();
        }
    }

    // ---- the folder picker ----------------------------------------------------------------------

    private Uri chosenFolder() {
        String s = prefs().getString(PREF_FOLDER, null);
        return s == null ? null : Uri.parse(s);
    }

    private void pickFolder() {
        cancelCountdown(true);
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        // Opens at /sdcard/UT2004 when it exists.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:UT2004"));
        }
        try {
            startActivityForResult(i, REQ_PICK_FOLDER);
        } catch (Exception e) {
            copyAfterPick = false;
            showMessage(tr("This device has no folder picker.", "Cet appareil n'a pas de sélecteur de dossier."));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_FOLDER) return;
        final boolean copy = copyAfterPick;
        copyAfterPick = false;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            Log.w(TAG, "no persistable permission for " + tree, e);
        }
        prefs().edit().putString(PREF_FOLDER, tree.toString()).apply();
        Log.i(TAG, "chosen folder " + tree);
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = Storage.isGameTree(getContentResolver(), tree);
                ui.post(new Runnable() { @Override public void run() {
                    if (!ok) showMessage(tr("That folder doesn't contain the game (no System/Core.u). Choose the UT2004 folder.", "Ce dossier ne contient pas le jeu (pas de System/Core.u). Choisis le dossier UT2004."));
                    else if (copy) doCopyToInternal();
                    else showMessage(tr("UT2004 folder chosen: ", "Dossier UT2004 choisi : ") + folderName(tree));
                    refreshStatusAsync();
                } });
            }
        }, "ut2004-check").start();
    }

    /** "UT2004 (shared storage)", "UT2004 (SD card 3434-D61F)": a tree's document id is volume:path. */
    private static String folderName(Uri tree) {
        String id = DocumentsContract.getTreeDocumentId(tree);
        int colon = id.indexOf(':');
        String vol = colon > 0 ? id.substring(0, colon) : "";
        String path = colon >= 0 ? id.substring(colon + 1) : id;
        return (path.isEmpty() ? "/" : path)
                + ("primary".equals(vol) ? tr(" (shared storage)", " (stockage partagé)") : vol.isEmpty() ? "" : tr(" (SD card ", " (carte SD ") + vol + ")");
    }

    // ---- storage operations ---------------------------------------------------------------------

    private File pendingDest;
    private boolean pendingToSd;

    /** The game's folder in this app's own folder on a removable SD card (no permission needed), or null. */
    private File sdAppFolder() {
        try {
            File[] dirs = getExternalFilesDirs(null);
            for (int i = 1; dirs != null && i < dirs.length; i++) {
                if (dirs[i] != null && Environment.isExternalStorageRemovable(dirs[i])) return new File(dirs[i], "UT2004");
            }
        } catch (Throwable t) {
            Log.w(TAG, "could not look for an SD card", t);
        }
        return null;
    }

    /** Brings the game in: asks where to install it when there is an SD card, then copies. */
    private void doCopyToInternal() {
        if (opRunning) return;
        cancelCountdown(true);
        if (pendingDest != null) { // back from the folder picker: the destination was already chosen
            File d = pendingDest;
            boolean sd = pendingToSd;
            pendingDest = null;
            startCopy(d, sd);
            return;
        }
        final File sd = sdAppFolder();
        if (sd == null) { startCopy(GameActivity.internalRoot(this), false); return; }
        long internalFree = Storage.freeBytes(getFilesDir());
        long sdFree = Storage.freeBytes(sd.getParentFile());
        new AlertDialog.Builder(this)
                .setTitle(tr("Install the game to…", "Installer le jeu dans…"))
                .setItems(new CharSequence[] {
                        tr("Internal memory, the app's own folder (fast) — ", "Mémoire interne, dossier de l'appli (rapide) — ")
                                + Storage.human(internalFree) + tr(" free", " libres"),
                        tr("SD card, the app's folder — ", "Carte SD, dossier de l'appli — ")
                                + Storage.human(sdFree) + tr(" free", " libres") },
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                if (which == 0) startCopy(GameActivity.internalRoot(MainActivity.this), false); else startCopy(sd, true);
                            }
                        })
                .setNegativeButton(tr("Cancel", "Annuler"), null)
                .show();
    }

    private void startCopy(final File dst, final boolean toSd) {
        if (opRunning) return;
        cancelCountdown(true);
        final Uri tree = chosenFolder();
        final File src = GameActivity.resolveExternalRoot(this);
        if (tree == null && !GameActivity.hasGameTree(src)) {
            // No folder yet: choose it, and the copy follows.
            pendingDest = dst;
            pendingToSd = toSd;
            copyAfterPick = true;
            pickFolder();
            return;
        }
        startOp(toSd ? tr("Copying to the SD card…", "Copie sur la carte SD…") : tr("Copying to internal storage…", "Copie dans le stockage interne…"));
        new Thread(new Runnable() {
            @Override public void run() {
                String err;
                if (tree != null) {
                    err = Storage.isGameTree(getContentResolver(), tree)
                            ? Storage.syncFromTree(getContentResolver(), tree, dst, throttledListener())
                            : tr("UT2004 can't read the chosen folder anymore. Choose the UT2004 folder again.", "UT2004 ne peut plus lire le dossier choisi. Choisis à nouveau le dossier UT2004.");
                } else {
                    err = Storage.syncTree(src, dst, throttledListener());
                }
                final String error = err;
                ui.post(new Runnable() { @Override public void run() {
                    // A finished copy is what the game runs from.
                    if (error == null) storageSwitch.setChecked(toSd);
                    finishOp(error == null ? tr("Copy complete.", "Copie terminée.") : error);
                    // The game is in: it starts by itself, as at every start from now on.
                    if (error == null && gameReady()) startCountdown();
                } });
            }
        }, "ut2004-copy").start();
    }

    private void doClearInternal() {
        if (opRunning) return;
        cancelCountdown(true);
        final File dst = GameActivity.internalRoot(this);
        if (!dst.exists()) { showMessage(tr("Internal storage has no game.", "Le stockage interne ne contient pas de jeu.")); return; }
        new AlertDialog.Builder(this)
                .setTitle(tr("Clear internal storage?", "Vider le stockage interne ?"))
                .setMessage(tr("Delete the internal copy at\n", "Supprimer la copie interne dans\n") + dst + "\n(" + Storage.human(Storage.dirSize(dst))
                        + tr("), its settings and saves included?", "), réglages et sauvegardes compris ?"))
                .setPositiveButton(tr("Delete", "Supprimer"), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        startOp(tr("Clearing internal storage…", "Nettoyage du stockage interne…"));
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final boolean ok = Storage.deleteTree(dst);
                                final String msg = ok ? tr("Internal storage cleared.", "Stockage interne vidé.") : tr("Some files could not be deleted.", "Certains fichiers n'ont pas pu être supprimés.");
                                ui.post(new Runnable() { @Override public void run() { finishOp(msg); } });
                            }
                        }, "ut2004-clear").start();
                    }
                })
                .setNegativeButton(tr("Cancel", "Annuler"), null)
                .show();
    }

    private void doExportSettings() {
        if (opRunning) return;
        cancelCountdown(true);
        final File internal = GameActivity.internalRoot(this);
        final Uri tree = chosenFolder();
        final File external = GameActivity.resolveExternalRoot(this);
        if (!GameActivity.hasGameTree(internal)) {
            showMessage(tr("Internal storage has no game to copy settings from.", "Aucun jeu en stockage interne dont copier les réglages."));
            return;
        }
        if (tree == null && !GameActivity.hasGameTree(external)) {
            showMessage(tr("Choose the UT2004 folder first.", "Choisis d'abord le dossier UT2004."));
            return;
        }
        startOp(tr("Copying settings and saves…", "Copie des réglages et sauvegardes…"));
        new Thread(new Runnable() {
            @Override public void run() {
                StringBuilder err = new StringBuilder();
                int files = 0;
                if (tree != null) {
                    files = Storage.exportToTree(getContentResolver(), tree, internal, SETTINGS_AND_SAVES, err);
                } else {
                    for (String rel : SETTINGS_AND_SAVES) {
                        File s = new File(internal, rel);
                        String e = null;
                        if (s.isDirectory()) e = Storage.syncTree(s, new File(external, rel), null);
                        else if (s.isFile()) e = Storage.copyFileInto(s, new File(external, rel));
                        else continue;
                        if (e != null) err.append(rel).append(": ").append(e).append('\n');
                        else files++;
                    }
                }
                final String msg = err.length() > 0 ? tr("Copied with errors:\n", "Copié avec des erreurs :\n") + err
                        : tr("Copied the settings and saves (", "Réglages et sauvegardes copiés (") + files + tr(") to ", ") vers ")
                            + (tree != null ? folderName(tree) : external.toString());
                ui.post(new Runnable() { @Override public void run() { finishOp(msg); } });
            }
        }, "ut2004-export").start();
    }

    private Storage.Listener throttledListener() {
        return new Storage.Listener() {
            long lastMs = 0L;
            @Override public void onProgress(long done, long total, long copied, String rel) {
                long now = SystemClock.uptimeMillis();
                if (now - lastMs < 150L && done < total) return; // throttle UI floods; always show the last
                lastMs = now;
                final int pct = total > 0 ? (int) (done * 100L / total) : 0;
                final String line = tr("Copied ", "Copié ") + Storage.human(copied) + "  •  " + rel;
                ui.post(new Runnable() { @Override public void run() { updateProgress(line, pct); } });
            }
        };
    }

    // ---- op UI state ----------------------------------------------------------------------------

    private void startOp(String label) {
        opRunning = true;
        setControlsEnabled(false);
        progressText.setVisibility(View.VISIBLE);
        progressText.setText(label);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setProgress(0);
    }

    private void updateProgress(String line, int pct) {
        progressText.setText(line);
        progressBar.setProgress(pct);
    }

    private void finishOp(String message) {
        opRunning = false;
        setControlsEnabled(true);
        progressBar.setVisibility(View.GONE);
        progressText.setVisibility(View.VISIBLE);
        progressText.setText(message);
        Log.i(TAG, "op done: " + message);
        refreshStatusAsync();
    }

    private void setControlsEnabled(boolean enabled) {
        startButton.setEnabled(enabled);
        pickButton.setEnabled(enabled);
        copyButton.setEnabled(enabled);
        clearButton.setEnabled(enabled);
        exportButton.setEnabled(enabled);
        storageSwitch.setEnabled(enabled);
    }

    // ---- status readout -------------------------------------------------------------------------

    private void refreshStatusAsync() {
        if (statusText == null) return;
        final Uri tree = chosenFolder();
        new Thread(new Runnable() {
            @Override public void run() {
                File internal = GameActivity.internalRoot(MainActivity.this);
                File external = GameActivity.resolveExternalRoot(MainActivity.this);
                long free = Storage.freeBytes(getFilesDir());
                boolean intReady = GameActivity.hasGameTree(internal);
                boolean extReady = GameActivity.hasGameTree(external);
                String chosen = tree == null ? tr("none", "aucun") : folderName(tree)
                        + (Storage.isGameTree(getContentResolver(), tree) ? "" : tr("  (no System/Core.u, or no access)", "  (pas de System/Core.u, ou pas d'accès)"));
                String inPlace = extReady ? Storage.human(Storage.dirSize(external)) + "  " + external
                        : hasAllFilesAccess() ? tr("no game folder at ", "aucun dossier de jeu dans ") + external
                        : tr("needs access to all files", "accès à tous les fichiers requis");
                final String s = tr("Internal storage free: ", "Stockage interne libre : ") + Storage.human(free) + '\n'
                        + tr("Internal copy: ", "Copie interne : ") + (intReady ? Storage.human(Storage.dirSize(internal)) + "  " + internal : tr("none", "aucun")) + '\n'
                        + tr("Chosen UT2004 folder: ", "Dossier UT2004 choisi : ") + chosen + '\n'
                        + tr("UT2004 folder, in place: ", "Dossier UT2004 sur place : ") + inPlace;
                ui.post(new Runnable() { @Override public void run() { statusText.setText(s); updateSetupBox(); } });
            }
        }, "ut2004-status").start();
    }

    /** Surface a message both persistently (in the progress area) and as a toast. */
    private void showMessage(String msg) {
        if (progressText != null) {
            progressBar.setVisibility(View.GONE);
            progressText.setVisibility(View.VISIBLE);
            progressText.setText(msg);
        }
        Log.i(TAG, msg);
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    // ---- the renderer ---------------------------------------------------------------------------

    private static final String PREF_RENDERER = "renderer";

    /**
     * The render devices of this build, as the engine's -*RENDERER switches. The first, no switch, leaves the choice
     * to the game: its default, or the device it last started with (a switch is remembered by the game).
     */
    private static final String[][] RENDERERS = {
            { "", tr("The game's choice", "Choix du jeu") },
            { "-GL4ESRENDERER", tr("GL4ES (OpenGL ES through gl4es)", "GL4ES (OpenGL ES via gl4es)") },
            { "-NULLRENDERER", tr("Null (draws nothing: for debugging)", "Null (n'affiche rien : débogage)") }
    };

    /** The game's language: automatic (the device's), or one the game folder has texts for. */
    private void buildLanguageRow(LinearLayout col) {
        label(col, tr("Game language", "Langue du jeu"), 14f, 0xFFB8BCC2, 20);
        // The storage switch is set later: the folder the game will run from is decided here the same way.
        boolean external = prefs().getBoolean(PREF_EXTERNAL, !GameActivity.hasGameTree(GameActivity.internalRoot(this)));
        File root = external ? GameActivity.resolveExternalRoot(this) : GameActivity.internalRoot(this);
        final java.util.List<String> codes = GameLanguage.available(root);
        RadioGroup group = new RadioGroup(this);
        String saved = prefs().getString(GameLanguage.PREF_LANGUAGE, null);
        int checked = -1;
        for (int k = -1; k < codes.size(); k++) {
            RadioButton b = new RadioButton(this);
            b.setId(View.generateViewId());
            b.setText(k < 0 ? tr("Automatic (device language)", "Automatique (langue de l'appareil)")
                    : GameLanguage.name(codes.get(k)));
            b.setTextColor(0xFFECEFF3);
            b.setTag(k < 0 ? "" : codes.get(k));
            group.addView(b);
            if (k < 0 ? saved == null : codes.get(k).equals(saved)) checked = b.getId();
        }
        if (checked == -1 && group.getChildCount() > 0) checked = group.getChildAt(0).getId();
        group.check(checked);
        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                cancelCountdown(true);
                View b = g.findViewById(id);
                String code = b == null ? "" : (String) b.getTag();
                if (code.isEmpty()) prefs().edit().remove(GameLanguage.PREF_LANGUAGE).apply();
                else prefs().edit().putString(GameLanguage.PREF_LANGUAGE, code).apply();
            }
        });
        col.addView(group);
        label(col, tr("The languages are the ones the game folder has texts for. Automatic follows Android's language, "
                + "English when the game does not have it.",
                "Les langues proposées sont celles dont le dossier du jeu a les textes. Automatique suit la langue "
                + "d'Android, l'anglais si le jeu ne l'a pas."), 12f, 0xFF9AA0A8, 2);
    }

    private void buildRendererRow(LinearLayout col) {
        label(col, tr("Renderer", "Moteur de rendu"), 14f, 0xFFB8BCC2, 20);
        RadioGroup group = new RadioGroup(this);
        String current = prefs().getString(PREF_RENDERER, "");
        int checked = -1;
        for (int k = 0; k < RENDERERS.length; k++) {
            RadioButton b = new RadioButton(this);
            b.setId(View.generateViewId());
            b.setText(RENDERERS[k][1]);
            b.setTextColor(0xFFECEFF3);
            b.setTag(RENDERERS[k][0]);
            group.addView(b);
            if (RENDERERS[k][0].equals(current)) checked = b.getId();
        }
        if (checked != -1) group.check(checked);
        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                cancelCountdown(true);
                View b = g.findViewById(id);
                if (b != null) prefs().edit().putString(PREF_RENDERER, (String) b.getTag()).apply();
            }
        });
        col.addView(group);
        label(col, tr("For a device whose GPU draws the game wrong with the usual renderer. The game keeps the renderer "
                + "it last started with, also with \"The game's choice\".",
                "Pour un appareil dont le GPU affiche mal le jeu avec le rendu habituel. Le jeu garde le rendu avec "
                + "lequel il a démarré en dernier, y compris avec « Choix du jeu »."), 12f, 0xFF9AA0A8, 2);
    }
}
