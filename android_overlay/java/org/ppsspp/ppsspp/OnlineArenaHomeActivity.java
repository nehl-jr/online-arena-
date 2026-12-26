package org.ppsspp.ppsspp;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.documentfile.provider.DocumentFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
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
    private static final int RELAY_PORT = 27312;

    private static final String PREFS_NAME = "online_arena_prefs";
    private static final String KEY_TREE_URIS = "tree_uris";
    private static final String KEY_NICKNAME = "nickname";
    private static final String KEY_TOUCH_SCALE = "touch_scale_pct";
    private static final String KEY_TOUCH_OPACITY = "touch_opacity_pct";
    private static final String KEY_BACKEND = "gfx_backend";
    private static final String KEY_RESOLUTION = "gfx_resolution";

    private WebView webView;
    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);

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
                    scanGamesAsync();
                }
            });

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0B0E11"));
        setContentView(webView);
        applyImmersiveFullscreen();

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                new AlertDialog.Builder(OnlineArenaHomeActivity.this)
                        .setTitle("Online Arena")
                        .setMessage(message)
                        .setPositiveButton("OK", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
                EditText input = new EditText(OnlineArenaHomeActivity.this);
                input.setText(defaultValue);
                new AlertDialog.Builder(OnlineArenaHomeActivity.this)
                        .setTitle("Online Arena")
                        .setMessage(message)
                        .setView(input)
                        .setPositiveButton("OK", (d, w) -> result.confirm(input.getText().toString()))
                        .setNegativeButton("Cancel", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }
        });

        webView.addJavascriptInterface(new ArenaBridge(), "ArenaNative");
        webView.loadUrl("file:///android_asset/arena_ui/index.html");
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveFullscreen();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void applyImmersiveFullscreen() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );
    }

    private void saveTreeUri(Uri uri) {
        Set<String> set = new LinkedHashSet<>(prefs.getStringSet(KEY_TREE_URIS, Collections.emptySet()));
        set.add(uri.toString());
        prefs.edit().putStringSet(KEY_TREE_URIS, set).apply();
    }

    private void scanGamesAsync() {
        Set<String> uriStrings = new LinkedHashSet<>(prefs.getStringSet(KEY_TREE_URIS, Collections.emptySet()));
        executor.execute(() -> {
            JSONArray arr = new JSONArray();
            if (!uriStrings.isEmpty()) {
                List<GameItem> found = new ArrayList<>();
                for (String s : uriStrings) {
                    try {
                        DocumentFile root = DocumentFile.fromTreeUri(this, Uri.parse(s));
                        if (root != null && root.isDirectory()) {
                            scanDirectory(root, found, 0);
                        }
                    } catch (Exception ignored) {
                    }
                }
                Collections.sort(found, (a, b) -> a.name.compareToIgnoreCase(b.name));
                for (GameItem g : found) {
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("name", g.name);
                        obj.put("ext", g.ext);
                        obj.put("size", formatSize(g.sizeBytes));
                        obj.put("uri", g.uri.toString());
                        obj.put("thumb", IsoThumbnailExtractor.loadOrExtractDataUri(this, g.uri));
                        arr.put(obj);
                    } catch (Exception ignored) {
                    }
                }
            }
            String payload = arr.toString();
            runOnUiThread(() -> evalJs("window.onGamesLoaded(" + JSONObject.quote(payload) + ");"));
        });
    }

    private void scanDirectory(DocumentFile dir, List<GameItem> out, int depth) {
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
                String fname = f.getName();
                if (fname == null) {
                    continue;
                }
                String lower = fname.toLowerCase(Locale.US);
                if (lower.endsWith(".iso") || lower.endsWith(".cso")) {
                    String title = fname.substring(0, fname.length() - 4).replace('_', ' ');
                    String ext = lower.endsWith(".cso") ? "CSO" : "ISO";
                    out.add(new GameItem(f.getUri(), title, ext, f.length()));
                }
            }
        }
    }

    private void checkServerStatusAsync() {
        executor.execute(() -> {
            JSONObject status = new JSONObject();
            boolean online = false;
            long pingMs = -1;
            int players = 0;
            JSONArray rooms = new JSONArray();

            long start = System.currentTimeMillis();
            try (Socket sock = new Socket()) {
                sock.connect(new InetSocketAddress(LOCKED_SERVER_HOST, RELAY_PORT), 2500);
                pingMs = Math.max(1, System.currentTimeMillis() - start);
                online = true;
            } catch (Exception ignored) {
            }

            if (online) {
                for (int port : new int[]{8888, 8080}) {
                    HttpURLConnection conn = null;
                    try {
                        URL url = new URL("http://" + LOCKED_SERVER_HOST + ":" + port + "/data.json");
                        conn = (HttpURLConnection) url.openConnection();
                        conn.setConnectTimeout(1500);
                        conn.setReadTimeout(1500);
                        if (conn.getResponseCode() == 200) {
                            StringBuilder sb = new StringBuilder();
                            try (BufferedReader br = new BufferedReader(
                                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                                String line;
                                while ((line = br.readLine()) != null) {
                                    sb.append(line);
                                }
                            }
                            JSONObject data = new JSONObject(sb.toString());
                            JSONArray games = data.optJSONArray("games");
                            if (games != null) {
                                for (int i = 0; i < games.length(); i++) {
                                    JSONObject gameObj = games.optJSONObject(i);
                                    if (gameObj == null) continue;
                                    String gameName = gameObj.optString("name", "Ad-Hoc Game");
                                    int uc = Integer.parseInt(gameObj.optString("usercount", "0"));
                                    players += uc;
                                    JSONArray groups = gameObj.optJSONArray("groups");
                                    if (groups != null) {
                                        for (int j = 0; j < groups.length(); j++) {
                                            JSONObject grp = groups.optJSONObject(j);
                                            if (grp == null) continue;
                                            JSONObject room = new JSONObject();
                                            String rName = grp.optString("name", "");
                                            room.put("name", rName.isEmpty() ? "Public Room" : rName);
                                            room.put("game", gameName);
                                            room.put("players", grp.optString("usercount", "1"));
                                            rooms.put(room);
                                        }
                                    }
                                }
                            }
                            break;
                        }
                    } catch (Exception ignored) {
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }
            }

            try {
                status.put("online", online);
                status.put("host", LOCKED_SERVER_HOST);
                status.put("pingMs", pingMs > 0 ? pingMs : 0);
                status.put("players", players);
                status.put("rooms", rooms);
            } catch (Exception ignored) {
            }

            String payload = status.toString();
            runOnUiThread(() -> evalJs("window.onServerStatus(" + JSONObject.quote(payload) + ");"));
        });
    }

    private void writeIni(boolean online, int portOffset) {
        String nick = prefs.getString(KEY_NICKNAME, "Fighter");
        int scalePct = prefs.getInt(KEY_TOUCH_SCALE, 125);
        int opacityPct = prefs.getInt(KEY_TOUCH_OPACITY, 75);
        int backend = prefs.getInt(KEY_BACKEND, 3);
        int resolution = prefs.getInt(KEY_RESOLUTION, 2);

        String scaleStr = String.format(Locale.US, "%.2f", scalePct / 100.0f);
        String backendStr = (backend == 0) ? "OPENGL" : "VULKAN";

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

        Map<String, String> gen = new LinkedHashMap<>();
        gen.put("RewindSnapshotInterval", "0");
        gen.put("EnableCheats", "False");
        updates.put("General", gen);

        Map<String, String> ctrl = new LinkedHashMap<>();
        ctrl.put("TouchButtonOpacity", String.valueOf(opacityPct));
        ctrl.put("ActionButtonScale", scaleStr);
        ctrl.put("DPadScale", scaleStr);
        ctrl.put("AnalogStickScale", scaleStr);
        ctrl.put("LKeyScale", scaleStr);
        ctrl.put("RKeyScale", scaleStr);
        updates.put("Control", ctrl);
        updates.put("TouchControls.Landscape", new LinkedHashMap<>(ctrl));

        Map<String, String> gfx = new LinkedHashMap<>();
        gfx.put("GraphicsBackend", backendStr);
        gfx.put("InternalResolution", String.valueOf(resolution));
        updates.put("Graphics", gfx);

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
            for (Map.Entry<String, Map<String, String>> sec : updates.entrySet()) {
                sections.computeIfAbsent(sec.getKey(), k -> new LinkedHashMap<>()).putAll(sec.getValue());
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Map<String, String>> sec : sections.entrySet()) {
                if (!sec.getKey().isEmpty()) {
                    sb.append('[').append(sec.getKey()).append("]\n");
                }
                for (Map.Entry<String, String> kv : sec.getValue().entrySet()) {
                    sb.append(kv.getKey()).append(" = ").append(kv.getValue()).append('\n');
                }
            }
            try (FileOutputStream fos = new FileOutputStream(iniFile)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    private void evalJs(String script) {
        if (webView != null) {
            webView.evaluateJavascript(script, null);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return "Ready";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024.0) {
            return String.format(Locale.US, "%.2f GB", mb / 1024.0);
        }
        return String.format(Locale.US, "%.0f MB", mb);
    }

    private static final class GameItem {
        final Uri uri;
        final String name;
        final String ext;
        final long sizeBytes;

        GameItem(Uri uri, String name, String ext, long sizeBytes) {
            this.uri = uri;
            this.name = name;
            this.ext = ext;
            this.sizeBytes = sizeBytes;
        }
    }

    private final class ArenaBridge {
        @JavascriptInterface
        public void initUi() {
            scanGamesAsync();
            checkServerStatusAsync();
        }

        @JavascriptInterface
        public void addFolder() {
            runOnUiThread(() -> folderPickerLauncher.launch(null));
        }

        @JavascriptInterface
        public void launchGame(String uriStr, String mode, int pin) {
            boolean online = !"offline".equals(mode);
            int portOffset = ("private".equals(mode) && pin > 0) ? (10000 + pin) : 10000;
            writeIni(online, portOffset);

            runOnUiThread(() -> {
                Uri uri = Uri.parse(uriStr);
                Intent intent = new Intent(OnlineArenaHomeActivity.this, PpssppActivity.class);
                intent.setData(uri);
                intent.putExtra(PpssppActivity.SHORTCUT_EXTRA_KEY, uriStr);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(intent);
            });
        }

        @JavascriptInterface
        public String getSettingsJson() {
            try {
                JSONObject obj = new JSONObject();
                obj.put("nickname", prefs.getString(KEY_NICKNAME, "Fighter"));
                obj.put("touchScale", prefs.getInt(KEY_TOUCH_SCALE, 125));
                obj.put("touchOpacity", prefs.getInt(KEY_TOUCH_OPACITY, 75));
                obj.put("backend", prefs.getInt(KEY_BACKEND, 3));
                obj.put("resolution", prefs.getInt(KEY_RESOLUTION, 2));
                obj.put("serverHost", LOCKED_SERVER_HOST);
                return obj.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void saveSettings(String jsonStr) {
            try {
                JSONObject obj = new JSONObject(jsonStr);
                String nick = obj.optString("nickname", "Fighter").trim();
                if (nick.isEmpty()) nick = "Fighter";
                prefs.edit()
                        .putString(KEY_NICKNAME, nick)
                        .putInt(KEY_TOUCH_SCALE, obj.optInt("touchScale", 125))
                        .putInt(KEY_TOUCH_OPACITY, obj.optInt("touchOpacity", 75))
                        .putInt(KEY_BACKEND, obj.optInt("backend", 3))
                        .putInt(KEY_RESOLUTION, obj.optInt("resolution", 2))
                        .apply();
                writeIni(true, 10000);
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void checkServerAsync() {
            checkServerStatusAsync();
        }
    }
}
