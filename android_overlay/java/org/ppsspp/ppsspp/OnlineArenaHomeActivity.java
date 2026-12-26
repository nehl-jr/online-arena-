package org.ppsspp.ppsspp;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.documentfile.provider.DocumentFile;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class OnlineArenaHomeActivity extends AppCompatActivity {
    public static final String LOCKED_SERVER_HOST = "__OA_SERVER_HOST__";

    private static final String PREFS_NAME = "online_arena_prefs";
    private static final String KEY_TREE_URIS = "tree_uris";
    private static final String KEY_NICKNAME = "nickname";
    private static final String KEY_TOUCH_SCALE = "touch_scale";
    private static final String KEY_GPU_BACKEND = "gpu_backend";
    private static final String KEY_RESOLUTION = "internal_res";
    private static final String KEY_SOUND_ENABLED = "sound_enabled";

    private ViewFlipper viewFlipper;
    private LinearLayout gamesContainer;
    private TextView gameCountText;
    private TextView serverPill;

    // Lobby views
    private ImageView lobbyThumb;
    private TextView lobbyTitle;
    private TextView lobbyFileInfo;

    // Settings views
    private SeekBar seekTouchScale;
    private TextView touchScaleLabel;
    private Button btnVulkan;
    private Button btnOpengl;
    private Button btnRes1x;
    private Button btnRes2x;
    private Button btnRes3x;
    private Button btnAudioToggle;
    private TextView lockedServerText;
    private EditText editNickname;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private SharedPreferences prefs;
    private GameEntry selectedGame;

    private float touchScale = 1.22f;
    private String gpuBackend = "VULKAN";
    private int resolutionScale = 2;
    private boolean soundEnabled = true;

    private final ActivityResultLauncher<Uri> folderPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri != null) {
                    try {
                        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                        getContentResolver().takePersistableUriPermission(uri, flags);
                    } catch (SecurityException e) {
                        try {
                            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (SecurityException ignored) {
                        }
                    }
                    saveTreeUri(uri);
                    scanGames();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_online_arena_home);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        touchScale = prefs.getFloat(KEY_TOUCH_SCALE, 1.22f);
        gpuBackend = prefs.getString(KEY_GPU_BACKEND, "VULKAN");
        resolutionScale = prefs.getInt(KEY_RESOLUTION, 2);
        soundEnabled = prefs.getBoolean(KEY_SOUND_ENABLED, true);

        bindViews();
        loadSettingsUi();
        scanGames();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    @Override
    public void onBackPressed() {
        if (viewFlipper.getDisplayedChild() != 0) {
            viewFlipper.setDisplayedChild(0);
            return;
        }
        super.onBackPressed();
    }

    private void bindViews() {
        viewFlipper = findViewById(R.id.oa_view_flipper);
        gamesContainer = findViewById(R.id.oa_games_container);
        gameCountText = findViewById(R.id.oa_game_count);
        serverPill = findViewById(R.id.oa_server_pill);

        lobbyThumb = findViewById(R.id.oa_lobby_thumb);
        lobbyTitle = findViewById(R.id.oa_lobby_title);
        lobbyFileInfo = findViewById(R.id.oa_lobby_file_info);

        seekTouchScale = findViewById(R.id.oa_seek_touch_scale);
        touchScaleLabel = findViewById(R.id.oa_touch_scale_label);
        btnVulkan = findViewById(R.id.oa_btn_backend_vulkan);
        btnOpengl = findViewById(R.id.oa_btn_backend_opengl);
        btnRes1x = findViewById(R.id.oa_btn_res_1x);
        btnRes2x = findViewById(R.id.oa_btn_res_2x);
        btnRes3x = findViewById(R.id.oa_btn_res_3x);
        btnAudioToggle = findViewById(R.id.oa_btn_audio_toggle);
        lockedServerText = findViewById(R.id.oa_locked_server_text);
        editNickname = findViewById(R.id.oa_edit_nickname);

        serverPill.setText("🔒 INDIA SERVER");
        lockedServerText.setText("🔒 Relay: " + LOCKED_SERVER_HOST);

        findViewById(R.id.oa_btn_add_folder).setOnClickListener(v -> folderPickerLauncher.launch(null));
        findViewById(R.id.oa_btn_switch_folder).setOnClickListener(v -> folderPickerLauncher.launch(null));
        findViewById(R.id.oa_btn_settings).setOnClickListener(v -> {
            loadSettingsUi();
            viewFlipper.setDisplayedChild(2);
        });
        findViewById(R.id.oa_btn_lobby_back).setOnClickListener(v -> viewFlipper.setDisplayedChild(0));
        findViewById(R.id.oa_btn_settings_back).setOnClickListener(v -> viewFlipper.setDisplayedChild(0));

        findViewById(R.id.oa_btn_public_arena).setOnClickListener(v -> {
            if (selectedGame != null) {
                launchGame(selectedGame, true, 10000);
            }
        });
        findViewById(R.id.oa_btn_private_room).setOnClickListener(v -> {
            if (selectedGame != null) {
                promptPrivateRoomPin(selectedGame);
            }
        });
        findViewById(R.id.oa_btn_play_offline).setOnClickListener(v -> {
            if (selectedGame != null) {
                launchGame(selectedGame, false, 10000);
            }
        });

        findViewById(R.id.oa_btn_fighting_pro).setOnClickListener(v -> {
            touchScale = 1.32f;
            seekTouchScale.setProgress(Math.round((touchScale - 0.80f) * 100f));
            touchScaleLabel.setText(String.format(Locale.US, "%.2fx", touchScale));
            saveSettingsToPrefsAndIni();
            Toast.makeText(this, "Fighting Pro touch preset applied (1.32x)", Toast.LENGTH_SHORT).show();
        });

        seekTouchScale.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                touchScale = 0.80f + (progress / 100.0f);
                touchScaleLabel.setText(String.format(Locale.US, "%.2fx", touchScale));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                saveSettingsToPrefsAndIni();
            }
        });

        btnVulkan.setOnClickListener(v -> {
            gpuBackend = "VULKAN";
            updateSettingsButtons();
            saveSettingsToPrefsAndIni();
        });
        btnOpengl.setOnClickListener(v -> {
            gpuBackend = "OPENGL";
            updateSettingsButtons();
            saveSettingsToPrefsAndIni();
        });
        btnRes1x.setOnClickListener(v -> {
            resolutionScale = 1;
            updateSettingsButtons();
            saveSettingsToPrefsAndIni();
        });
        btnRes2x.setOnClickListener(v -> {
            resolutionScale = 2;
            updateSettingsButtons();
            saveSettingsToPrefsAndIni();
        });
        btnRes3x.setOnClickListener(v -> {
            resolutionScale = 3;
            updateSettingsButtons();
            saveSettingsToPrefsAndIni();
        });
        btnAudioToggle.setOnClickListener(v -> {
            soundEnabled = !soundEnabled;
            updateSettingsButtons();
            saveSettingsToPrefsAndIni();
        });
        findViewById(R.id.oa_btn_save_settings).setOnClickListener(v -> {
            saveSettingsToPrefsAndIni();
            Toast.makeText(this, "Arena settings saved", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.oa_btn_open_ppsspp_settings).setOnClickListener(v -> {
            saveSettingsToPrefsAndIni();
            startActivity(new Intent(this, PpssppActivity.class));
        });
    }

    private void loadSettingsUi() {
        int progress = Math.max(0, Math.min(80, Math.round((touchScale - 0.80f) * 100f)));
        seekTouchScale.setProgress(progress);
        touchScaleLabel.setText(String.format(Locale.US, "%.2fx", touchScale));
        editNickname.setText(prefs.getString(KEY_NICKNAME, "Player"));
        updateSettingsButtons();
    }

    private void updateSettingsButtons() {
        styleToggle(btnVulkan, "VULKAN".equals(gpuBackend));
        styleToggle(btnOpengl, "OPENGL".equals(gpuBackend));
        styleToggle(btnRes1x, resolutionScale == 1);
        styleToggle(btnRes2x, resolutionScale == 2);
        styleToggle(btnRes3x, resolutionScale == 3);
        btnAudioToggle.setText(soundEnabled ? "Audio: ON" : "Audio: OFF");
        styleToggle(btnAudioToggle, soundEnabled);
    }

    private void styleToggle(Button btn, boolean active) {
        if (active) {
            btn.setBackgroundResource(R.drawable.oa_bg_btn_emerald);
            btn.setTextColor(ContextCompat.getColor(this, R.color.oa_obsidian));
        } else {
            btn.setBackgroundResource(R.drawable.oa_bg_btn_slate);
            btn.setTextColor(ContextCompat.getColor(this, R.color.oa_silver));
        }
    }

    private void saveTreeUri(Uri uri) {
        Set<String> set = new LinkedHashSet<>(prefs.getStringSet(KEY_TREE_URIS, Collections.emptySet()));
        set.add(uri.toString());
        prefs.edit().putStringSet(KEY_TREE_URIS, set).apply();
    }

    private void scanGames() {
        Set<String> uriStrings = new LinkedHashSet<>(prefs.getStringSet(KEY_TREE_URIS, Collections.emptySet()));
        if (uriStrings.isEmpty()) {
            renderEmptyLibrary();
            return;
        }
        gameCountText.setText("Scanning...");
        executor.execute(() -> {
            List<GameEntry> found = new ArrayList<>();
            for (String s : uriStrings) {
                try {
                    Uri treeUri = Uri.parse(s);
                    DocumentFile root = DocumentFile.fromTreeUri(this, treeUri);
                    if (root != null && root.isDirectory()) {
                        scanDirectory(root, found, 0);
                    }
                } catch (Exception ignored) {
                }
            }
            Collections.sort(found, (a, b) -> a.title.compareToIgnoreCase(b.title));
            runOnUiThread(() -> renderGameCards(found));
        });
    }

    private void scanDirectory(DocumentFile dir, List<GameEntry> out, int depth) {
        if (depth > 2 || out.size() >= 64) {
            return;
        }
        DocumentFile[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (DocumentFile f : children) {
            if (f.isDirectory()) {
                scanDirectory(f, out, depth + 1);
            } else {
                String name = f.getName();
                if (name == null) {
                    continue;
                }
                String lower = name.toLowerCase(Locale.US);
                if (lower.endsWith(".iso") || lower.endsWith(".cso")) {
                    String title = name.substring(0, name.length() - 4).replace('_', ' ');
                    String ext = lower.endsWith(".cso") ? "CSO" : "ISO";
                    out.add(new GameEntry(f.getUri(), title, name, ext, f.length()));
                }
            }
        }
    }

    private void renderEmptyLibrary() {
        gamesContainer.removeAllViews();
        gameCountText.setText("No folders added");

        LinearLayout emptyCard = new LinearLayout(this);
        emptyCard.setOrientation(LinearLayout.VERTICAL);
        emptyCard.setGravity(Gravity.CENTER);
        emptyCard.setBackgroundResource(R.drawable.oa_bg_card);
        emptyCard.setPadding(dp(28), dp(24), dp(28), dp(24));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(340), dp(190));
        emptyCard.setLayoutParams(lp);

        TextView title = new TextView(this);
        title.setText("Add Your PSP Games Folder");
        title.setTextColor(ContextCompat.getColor(this, R.color.oa_silver));
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        emptyCard.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Tap + ADD FOLDER above to scan your .ISO or .CSO backups.\nCovers are extracted automatically.");
        sub.setTextColor(ContextCompat.getColor(this, R.color.oa_silver_dim));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(8), 0, dp(14));
        emptyCard.addView(sub);

        Button pickBtn = new Button(this);
        pickBtn.setText("+ ADD FOLDER");
        pickBtn.setTextColor(ContextCompat.getColor(this, R.color.oa_obsidian));
        pickBtn.setBackgroundResource(R.drawable.oa_bg_btn_emerald);
        pickBtn.setTypeface(null, Typeface.BOLD);
        pickBtn.setPadding(dp(18), 0, dp(18), 0);
        pickBtn.setOnClickListener(v -> folderPickerLauncher.launch(null));
        emptyCard.addView(pickBtn);

        gamesContainer.addView(emptyCard);
    }

    private void renderGameCards(List<GameEntry> games) {
        gamesContainer.removeAllViews();
        if (games.isEmpty()) {
            renderEmptyLibrary();
            return;
        }
        gameCountText.setText(games.size() + (games.size() == 1 ? " GAME" : " GAMES"));

        for (GameEntry game : games) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.oa_bg_card);
            card.setPadding(dp(12), dp(12), dp(12), dp(12));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(dp(210), dp(215));
            cardLp.setMarginEnd(dp(14));
            card.setLayoutParams(cardLp);

            ImageView thumb = new ImageView(this);
            thumb.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112)));
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(ContextCompat.getColor(this, R.color.oa_obsidian));
            card.addView(thumb);

            TextView fallback = new TextView(this);
            fallback.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112)));
            fallback.setGravity(Gravity.CENTER);
            fallback.setText("OA • " + game.ext);
            fallback.setTextColor(ContextCompat.getColor(this, R.color.oa_emerald));
            fallback.setTextSize(16);
            fallback.setTypeface(null, Typeface.BOLD);
            fallback.setBackgroundColor(ContextCompat.getColor(this, R.color.oa_obsidian));
            fallback.setVisibility(View.VISIBLE);
            thumb.setVisibility(View.GONE);
            card.addView(fallback);

            TextView titleView = new TextView(this);
            titleView.setText(game.title);
            titleView.setTextColor(ContextCompat.getColor(this, R.color.oa_silver));
            titleView.setTextSize(14);
            titleView.setTypeface(null, Typeface.BOLD);
            titleView.setMaxLines(2);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setPadding(0, dp(10), 0, dp(4));
            card.addView(titleView);

            TextView metaView = new TextView(this);
            metaView.setText(game.ext + " • " + formatSize(game.sizeBytes));
            metaView.setTextColor(ContextCompat.getColor(this, R.color.oa_emerald));
            metaView.setTextSize(11);
            metaView.setTypeface(null, Typeface.BOLD);
            card.addView(metaView);

            card.setOnClickListener(v -> openGameLobby(game));
            gamesContainer.addView(card);

            executor.execute(() -> {
                Bitmap bmp = IsoThumbnailExtractor.loadOrExtract(this, game.uri, game.fileName);
                if (bmp != null) {
                    game.thumbnail = bmp;
                    runOnUiThread(() -> {
                        thumb.setImageBitmap(bmp);
                        thumb.setVisibility(View.VISIBLE);
                        fallback.setVisibility(View.GONE);
                        if (selectedGame == game) {
                            lobbyThumb.setImageBitmap(bmp);
                        }
                    });
                }
            });
        }
    }

    private void openGameLobby(GameEntry game) {
        selectedGame = game;
        lobbyTitle.setText(game.title);
        lobbyFileInfo.setText(game.ext + " • " + formatSize(game.sizeBytes) + " • Relay: " + LOCKED_SERVER_HOST);
        if (game.thumbnail != null) {
            lobbyThumb.setImageBitmap(game.thumbnail);
        } else {
            lobbyThumb.setImageDrawable(null);
        }
        viewFlipper.setDisplayedChild(1);
    }

    private void promptPrivateRoomPin(GameEntry game) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        input.setHint("4-digit PIN (e.g. 4281)");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.GRAY);

        new AlertDialog.Builder(this)
                .setTitle("Private Room 🔒")
                .setMessage("Enter a 4-digit Friend PIN. Players with the same PIN join the same private port offset (10000 + PIN).")
                .setView(input)
                .setPositiveButton("JOIN ROOM", (dialog, which) -> {
                    String pinStr = input.getText().toString().trim();
                    if (pinStr.length() != 4) {
                        Toast.makeText(this, "Enter a valid 4-digit PIN", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    int pin = Integer.parseInt(pinStr);
                    launchGame(game, true, 10000 + pin);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void launchGame(GameEntry game, boolean online, int portOffset) {
        writeIniForLaunch(online, portOffset);
        Intent intent = new Intent(this, PpssppActivity.class);
        intent.setData(game.uri);
        intent.putExtra(PpssppActivity.SHORTCUT_EXTRA_KEY, game.uri.toString());
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(intent);
    }

    private void saveSettingsToPrefsAndIni() {
        String nick = editNickname.getText().toString().trim();
        if (nick.isEmpty()) {
            nick = "Player";
        }
        prefs.edit()
                .putString(KEY_NICKNAME, nick)
                .putFloat(KEY_TOUCH_SCALE, touchScale)
                .putString(KEY_GPU_BACKEND, gpuBackend)
                .putInt(KEY_RESOLUTION, resolutionScale)
                .putBoolean(KEY_SOUND_ENABLED, soundEnabled)
                .apply();
        writeIniForLaunch(true, 10000);
    }

    private void writeIniForLaunch(boolean online, int portOffset) {
        String nick = prefs.getString(KEY_NICKNAME, "Player");
        String scaleStr = String.format(Locale.US, "%.2f", touchScale);

        Map<String, Map<String, String>> updates = new LinkedHashMap<>();
        Map<String, String> net = new LinkedHashMap<>();
        net.put("EnableWlan", online ? "True" : "False");
        net.put("EnableAdhocServer", "False");
        net.put("proAdhocServer", LOCKED_SERVER_HOST);
        net.put("PortOffset", String.valueOf(portOffset));
        net.put("AdhocServerRelayMode", "0");
        updates.put("Network", net);

        Map<String, String> sys = new LinkedHashMap<>();
        sys.put("NickName", nick);
        updates.put("SystemParam", sys);

        Map<String, String> ctrl = new LinkedHashMap<>();
        ctrl.put("ActionButtonScale", scaleStr);
        ctrl.put("DPadScale", scaleStr);
        ctrl.put("AnalogStickScale", scaleStr);
        ctrl.put("LKeyScale", scaleStr);
        ctrl.put("RKeyScale", scaleStr);
        updates.put("Control", ctrl);
        updates.put("TouchControls.Landscape", new LinkedHashMap<>(ctrl));

        Map<String, String> gfx = new LinkedHashMap<>();
        gfx.put("GraphicsBackend", gpuBackend);
        gfx.put("InternalResolution", String.valueOf(resolutionScale));
        updates.put("Graphics", gfx);

        Map<String, String> snd = new LinkedHashMap<>();
        snd.put("Enable", soundEnabled ? "True" : "False");
        updates.put("Sound", snd);

        File extFiles = getExternalFilesDir(null);
        if (extFiles != null) {
            updateIniFile(new File(extFiles, "PSP/SYSTEM/ppsspp.ini"), updates);
        }
        File legacyPsp = new File(Environment.getExternalStorageDirectory(), "PSP/SYSTEM/ppsspp.ini");
        if (legacyPsp.getParentFile() != null && legacyPsp.getParentFile().canWrite()) {
            updateIniFile(legacyPsp, updates);
        }
    }

    private void updateIniFile(File iniFile, Map<String, Map<String, String>> updates) {
        try {
            File parent = iniFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            Map<String, Map<String, String>> sections = new LinkedHashMap<>();
            if (iniFile.isFile()) {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(new FileInputStream(iniFile), StandardCharsets.UTF_8))) {
                    String currentSection = "";
                    String line;
                    while ((line = br.readLine()) != null) {
                        String trimmed = line.trim();
                        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                            currentSection = trimmed.substring(1, trimmed.length() - 1);
                            sections.computeIfAbsent(currentSection, k -> new LinkedHashMap<>());
                        } else if (!trimmed.isEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith(";")) {
                            int eq = trimmed.indexOf('=');
                            if (eq > 0) {
                                String k = trimmed.substring(0, eq).trim();
                                String v = trimmed.substring(eq + 1).trim();
                                sections.computeIfAbsent(currentSection, s -> new LinkedHashMap<>()).put(k, v);
                            }
                        }
                    }
                }
            }

            for (Map.Entry<String, Map<String, String>> secEntry : updates.entrySet()) {
                Map<String, String> target = sections.computeIfAbsent(secEntry.getKey(), k -> new LinkedHashMap<>());
                target.putAll(secEntry.getValue());
            }

            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Map<String, String>> secEntry : sections.entrySet()) {
                if (!secEntry.getKey().isEmpty()) {
                    sb.append('[').append(secEntry.getKey()).append("]\n");
                }
                for (Map.Entry<String, String> kv : secEntry.getValue().entrySet()) {
                    sb.append(kv.getKey()).append(" = ").append(kv.getValue()).append('\n');
                }
            }
            try (FileOutputStream fos = new FileOutputStream(iniFile)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) {
            return "Ready";
        }
        double mb = bytes / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.0f MB", mb);
    }

    private static final class GameEntry {
        final Uri uri;
        final String title;
        final String fileName;
        final String ext;
        final long sizeBytes;
        Bitmap thumbnail;

        GameEntry(Uri uri, String title, String fileName, String ext, long sizeBytes) {
            this.uri = uri;
            this.title = title;
            this.fileName = fileName;
            this.ext = ext;
            this.sizeBytes = sizeBytes;
        }
    }
}
