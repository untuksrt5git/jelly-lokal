package me.champdev.weblock;

import android.app.Activity;
import android.content.Intent;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Jellyfin server connection, library browsing and native playback. */
public final class JellyfinActivity extends Activity {
    // Poster I/O is isolated from API/login/playback requests; only two image decodes/downloads run at once.
    private static final java.util.concurrent.ExecutorService posterIo = java.util.concurrent.Executors.newFixedThreadPool(2);
    String server, token, userId;
    LinearLayout list;
    TextView status;
    String libraryType = "Movie";
    int startIndex = 0, totalItems = 0;
    LinearLayout posterRow;
    int posterColumns;
    EditText searchBox;
    Spinner sortSpinner;
    String searchTerm = "", sortBy = "SortName";
    TextView loadMoreButton;
    ScrollView libraryScroll;
    boolean pageLoading = false, spinnerReady = false, controlsExpanded = false;
    volatile int requestGeneration = 0;
    volatile int detailGeneration = 0;
    volatile int posterGeneration = 0;
    final String deviceId = "JellyLokal-Jellyfin-Android";

    // The last random selection is retained only as a fast placeholder; every Movies entry refreshes it.
    private static final Object RANDOM_MOVIE_CACHE_LOCK = new Object();
    private static String randomMovieCacheKey = "";
    private static String randomMovieCacheJson = "";
    private boolean initialResumePending = true;
    private boolean randomMovieLoading = false;
    private boolean randomRefreshPending = false;
    private int randomMovieRequestGeneration = 0;
    private LinearLayout randomMovieStrip;
    private TextView randomShuffleButton;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        android.content.SharedPreferences p = getSharedPreferences("jellyfin", MODE_PRIVATE);
        server = p.getString("server", "");
        token = SecretStore.get(this, "jellyfin_token");
        userId = p.getString("userId", "");
        // One-time migration from the old plaintext preference. Persist encrypted first,
        // then remove the legacy value so a crash cannot lose the only usable token.
        String legacyToken = p.getString("token", "");
        if (token.isEmpty() && !legacyToken.isEmpty()) {
            try {
                SecretStore.put(this, "jellyfin_token", legacyToken);
                token = legacyToken;
                p.edit().remove("token").commit();
            } catch (Exception migrationError) {
                token = "";
                p.edit().remove("token").remove("userId").commit();
                SecretStore.remove(this, "jellyfin_token");
            }
        } else if (p.contains("token")) {
            p.edit().remove("token").apply();
        }
        try {
            if (!server.isEmpty()) {
                String normalized = normalizeServerAddress(server);
                if (!normalized.equals(server)) {
                    server = normalized;
                    p.edit().putString("server", server).apply();
                }
            }
        } catch (Exception invalidSavedServer) {
            server = "";
            token = "";
            userId = "";
            p.edit().remove("token").remove("userId").apply();
            SecretStore.remove(this, "jellyfin_token");
        }
        build();
        if (!server.isEmpty() && !token.isEmpty() && !userId.isEmpty()) {
            loadLibrary();
            String openItemId = getIntent().getStringExtra("openItemId");
            String openItemTitle = getIntent().getStringExtra("openItemTitle");
            if (openItemId != null && !openItemId.isEmpty()) {
                String selectedTitle = openItemTitle == null || openItemTitle.isEmpty() ? "Movie" : openItemTitle;
                list.post(() -> { if (!isFinishing()) openItemDetail(openItemId, selectedTitle); });
            }
        } else connectionDialog();
    }

    @Override protected void onResume() {
        super.onResume();
        // onCreate() already loads the first selection. Only refresh on later returns,
        // such as coming back from the native player or another Activity.
        if (initialResumePending) {
            initialResumePending = false;
            return;
        }
        if (!isFinishing() && "Movie".equals(libraryType) && searchTerm.isEmpty()
                && randomMovieStrip != null && randomMovieStrip.isAttachedToWindow()) {
            if (randomMovieLoading) randomRefreshPending = true;
            else refreshRandomMovies();
        }
    }

    int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    boolean landscapePhone() { return !App.tv && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE; }
    boolean compactPhoneLayout() { return landscapePhone() && getResources().getDisplayMetrics().heightPixels / getResources().getDisplayMetrics().density < 500f; }
    int columnsForWidth() {
        // Four balanced poster columns on landscape phones; portrait adapts
        // from three to six columns as screen width grows. Android TV stays six.
        if (App.tv) return 6;
        if (landscapePhone()) return 4;
        int widthDp = Math.round(getResources().getDisplayMetrics().widthPixels
            / getResources().getDisplayMetrics().density);
        return Math.max(3, Math.min(6, widthDp / 150));
    }
    TextView text(String s, int size) {
        TextView v = new TextView(this); v.setText(s); v.setTextSize(size); v.setTextColor(themeColor("text"));
        int vertical = compactPhoneLayout() ? 6 : 12;
        v.setPadding(dp(14), dp(vertical), dp(14), dp(vertical)); return v;
    }
    int themeColor(String key) {
        String theme = getSharedPreferences("jellyfin", MODE_PRIVATE).getString("theme", "midnight");
        boolean black = "black".equals(theme), graphite = "graphite".equals(theme);
        if ("bg".equals(key)) return black ? 0xFF000000 : graphite ? 0xFF101216 : 0xFF08111F;
        if ("card".equals(key)) return black ? 0xFF101010 : graphite ? 0xFF1A1D23 : 0xFF111E31;
        if ("hi".equals(key)) return black ? 0xFF1D1D1D : graphite ? 0xFF292E36 : 0xFF1B2C46;
        if ("accent".equals(key)) return black ? 0xFF00C8FF : graphite ? 0xFF69B8FF : 0xFF28B8FF;
        if ("muted".equals(key)) return black ? 0xFFAAAAAA : graphite ? 0xFFADB5C2 : 0xFF9AAAC0;
        return 0xFFF2F7FF;
    }
    int bg() { return themeColor("bg"); }
    int cardColor() { return themeColor("card"); }
    int cardHi() { return themeColor("hi"); }
    int accent() { return themeColor("accent"); }
    int muted() { return themeColor("muted"); }

    void chooseTheme() {
        String[] labels = {"Midnight blue", "OLED black", "Graphite"};
        String[] values = {"midnight", "black", "graphite"};
        String current = getSharedPreferences("jellyfin", MODE_PRIVATE).getString("theme", "midnight");
        int selected = "black".equals(current) ? 1 : "graphite".equals(current) ? 2 : 0;
        new AlertDialog.Builder(this).setTitle("Jellyfin appearance")
            .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                getSharedPreferences("jellyfin", MODE_PRIVATE).edit().putString("theme", values[which]).apply();
                dialog.dismiss();
                recreate();
            }).setNegativeButton("Cancel", null).show();
    }

    TextView actionChip(String label, int size, int color) {
        TextView v = text(label, size);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(themeColor("text"));
        v.setBackground(PlayerUi.rounded(color, dp(10)));
        v.setPadding(dp(12), dp(6), dp(12), dp(6));
        v.setMinHeight(dp(38));
        return v;
    }

    void build() {
        boolean landscape = landscapePhone() || App.tv;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(landscape ? 22 : 12), dp(landscape ? 12 : 10), dp(landscape ? 22 : 12), 0);
        root.setBackgroundColor(bg());

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);
        TextView heading = text("Jellyfin", landscape ? 22 : 24);
        heading.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        heading.setPadding(dp(4), dp(5), dp(4), dp(7));
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView theme = actionChip("◐  Theme", 12, cardHi());
        theme.setOnClickListener(v -> chooseTheme());
        header.addView(theme);
        root.addView(header);

        boolean autoHideControls = landscape;
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setVisibility(autoHideControls ? android.view.View.GONE : android.view.View.VISIBLE);

        TextView menu = actionChip("☰  Browse", 12, cardHi());
        menu.setOnClickListener(v -> {
            boolean show = controls.getVisibility() != android.view.View.VISIBLE;
            controls.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
            menu.setText(show ? "✕  Hide" : "☰  Browse");
        });
        if (autoHideControls) header.addView(menu);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView connect = actionChip("Server / Login", landscape ? 12 : 14, cardColor());
        connect.setOnClickListener(v -> connectionDialog());
        TextView refresh = actionChip("↻  Refresh", landscape ? 12 : 14, cardColor());
        refresh.setOnClickListener(v -> loadLibrary());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(landscape ? 38 : 46), 1);
        half.setMargins(dp(2), dp(2), dp(4), dp(2));
        actions.addView(connect, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, dp(landscape ? 40 : 46), 1);
        half2.setMargins(dp(4), dp(2), dp(2), dp(2));
        actions.addView(refresh, half2);
        controls.addView(actions);

        LinearLayout types = new LinearLayout(this);
        types.setOrientation(LinearLayout.HORIZONTAL);
        TextView movies = actionChip("MOVIES", landscape ? 12 : 14, cardHi());
        movies.setOnClickListener(v -> { libraryType = "Movie"; loadLibrary(); });
        TextView series = actionChip("SERIES", landscape ? 12 : 14, cardColor());
        series.setOnClickListener(v -> { libraryType = "Series"; loadLibrary(); });
        LinearLayout.LayoutParams type1 = new LinearLayout.LayoutParams(0, dp(landscape ? 40 : 46), 1);
        type1.setMargins(dp(2), dp(2), dp(4), dp(4));
        LinearLayout.LayoutParams type2 = new LinearLayout.LayoutParams(0, dp(landscape ? 40 : 46), 1);
        type2.setMargins(dp(4), dp(2), dp(2), dp(4));
        types.addView(movies, type1);
        types.addView(series, type2);
        controls.addView(types);

        LinearLayout filters = new LinearLayout(this);
        filters.setGravity(Gravity.CENTER_VERTICAL);
        filters.setOrientation(LinearLayout.HORIZONTAL);
        searchBox = field("Search " + (libraryType.equals("Movie") ? "movies" : "series") + "…", searchTerm, false);
        searchBox.setSingleLine(true);
        searchBox.setTextSize(landscape ? 14 : 16);
        searchBox.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchBox.setOnEditorActionListener((v, action, event) -> { searchTerm = searchBox.getText().toString().trim(); loadLibrary(); return true; });
        searchBox.setBackground(PlayerUi.rounded(cardColor(), dp(10)));
        searchBox.setPadding(dp(12), 0, dp(8), 0);
        filters.addView(searchBox, new LinearLayout.LayoutParams(0, dp(landscape ? 42 : 48), 2));
        sortSpinner = new Spinner(this);
        String[] sortLabels = {"A–Z", "Newest", "Release year"};
        sortSpinner.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, sortLabels));
        sortSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(android.widget.AdapterView<?> p) {}
            public void onItemSelected(android.widget.AdapterView<?> p, android.view.View v, int position, long id) {
                String next = position == 1 ? "DateCreated" : position == 2 ? "ProductionYear" : "SortName";
                if (spinnerReady && !sortBy.equals(next)) { sortBy = next; loadLibrary(); }
                spinnerReady = true;
            }
        });
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(0, dp(landscape ? 42 : 48), 1);
        sortLp.setMargins(dp(8), 0, 0, 0);
        filters.addView(sortSpinner, sortLp);
        controls.addView(filters);

        status = text("Connect to your Jellyfin server to browse your library.", landscape ? 11 : 13);
        status.setTextColor(muted());
        status.setPadding(dp(12), dp(7), dp(12), dp(7));
        status.setMaxLines(2);
        status.setBackground(PlayerUi.rounded(cardColor(), dp(10)));
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
        statusLp.setMargins(0, dp(6), 0, dp(4));
        controls.addView(status, statusLp);
        root.addView(controls);

        ScrollView sc = new ScrollView(this);
        libraryScroll = sc;
        sc.setFillViewport(false);
        sc.setClipToPadding(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(2), dp(4), dp(2), dp(landscape ? 84 : 96));
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(bg());
        if (landscape) {
            int maxContentWidth = dp(1240);
            int availableWidth = getResources().getDisplayMetrics().widthPixels - dp(28);
            FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                Math.min(maxContentWidth, availableWidth), -1, Gravity.CENTER);
            frame.addView(root, contentLp);
        } else {
            frame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        }

        // Floating shortcut appears after scrolling and returns the library to its top.
        TextView backToTop = actionChip("↑  Top", 13, accent());
        backToTop.setTextColor(0xFFFFFFFF);
        backToTop.setElevation(dp(8));
        backToTop.setVisibility(android.view.View.GONE);
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
            -2, -2, Gravity.BOTTOM | Gravity.END);
        topLp.setMargins(0, 0, dp(20), dp(22));
        frame.addView(backToTop, topLp);
        backToTop.setOnClickListener(v -> libraryScroll.smoothScrollTo(0, 0));
        sc.setOnScrollChangeListener((android.view.View v, int x, int y, int oldX, int oldY) -> {
            backToTop.setVisibility(y > dp(360) ? android.view.View.VISIBLE : android.view.View.GONE);
        });
        setContentView(frame);
        getWindow().setStatusBarColor(bg());
        getWindow().setNavigationBarColor(bg());
    }

    /** Accepts a bare host/IP or a full HTTP(S) Jellyfin URL, including reverse-proxy paths. */
    String normalizeServerAddress(String input) throws Exception {
        String value = input == null ? "" : input.trim();
        if (value.isEmpty()) throw new Exception("Server address is empty");
        if (!value.matches("(?i)^https?://.*")) value = "http://" + value;
        URL parsed = new URL(value);
        String protocol = parsed.getProtocol();
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol))
            throw new Exception("Only HTTP or HTTPS server addresses are supported");
        if (parsed.getHost() == null || parsed.getHost().trim().isEmpty())
            throw new Exception("Server address must include a valid host or IP address");
        if (parsed.getUserInfo() != null || parsed.getQuery() != null || parsed.getRef() != null)
            throw new Exception("Do not include username, password, query, or fragment in the server address");
        String path = parsed.getPath() == null ? "" : parsed.getPath();
        while (path.endsWith("/") && !path.isEmpty()) path = path.substring(0, path.length() - 1);
        return protocol.toLowerCase(java.util.Locale.ROOT) + "://" + parsed.getAuthority() + path;
    }

    EditText field(String hint, String value, boolean password) {
        EditText e = new EditText(this); e.setSingleLine(true); e.setHint(hint); e.setText(value);
        e.setTextColor(themeColor("text")); e.setHintTextColor(muted());
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        else e.setInputType(InputType.TYPE_CLASS_TEXT | (hint.toLowerCase().contains("address") ? InputType.TYPE_TEXT_VARIATION_URI : InputType.TYPE_TEXT_VARIATION_NORMAL));
        return e;
    }

    void connectionDialog() {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18), dp(8), dp(18), dp(4));
        EditText address = field("Server address (e.g. http://192.168.1.10:8096)", server, false);
        EditText username = field("Username", getSharedPreferences("jellyfin", MODE_PRIVATE).getString("username", ""), false);
        EditText password = field("Password", "", true);
        form.addView(address); form.addView(username); form.addView(password);
        new AlertDialog.Builder(this).setTitle("Connect to Jellyfin").setView(form)
            .setNegativeButton("Cancel", (d,w) -> { if (token.isEmpty()) finish(); })
            .setNeutralButton("Disconnect", (d,w) -> {
                getSharedPreferences("jellyfin", MODE_PRIVATE).edit().clear().apply();
                SecretStore.remove(this, "jellyfin_token");
                server = token = userId = ""; list.removeAllViews(); status.setText("Disconnected.");
            })
            .setPositiveButton("Connect", (d,w) -> {
                try {
                    server = normalizeServerAddress(address.getText().toString());
                } catch (Exception invalidAddress) {
                    toast(invalidAddress.getMessage());
                    return;
                }
                String u = username.getText().toString().trim(), pw = password.getText().toString();
                if (u.isEmpty() || pw.isEmpty()) { toast("Enter username and password."); return; }
                // Persist the server and username immediately, even if login fails,
                // so the address is prefilled next time this screen is opened.
                android.content.SharedPreferences prefs = getSharedPreferences("jellyfin", MODE_PRIVATE);
                String previousServer = prefs.getString("server", "");
                android.content.SharedPreferences.Editor saved = prefs.edit()
                    .putString("server", server).putString("username", u);
                if (!previousServer.equals(server)) {
                    saved.remove("token").remove("userId");
                    SecretStore.remove(this, "jellyfin_token");
                }
                saved.apply();
                if (!previousServer.equals(server)) { token = ""; userId = ""; }
                status.setText("Signing in…");
                App.io.execute(() -> {
                    try {
                        JSONObject body = new JSONObject().put("Username", u).put("Pw", pw);
                        JSONObject auth = request("POST", "/Users/AuthenticateByName", body, null);
                        String newToken = auth.optString("AccessToken");
                        JSONObject user = auth.optJSONObject("User");
                        String newUser = user == null ? "" : user.optString("Id");
                        if (newToken.isEmpty() || newUser.isEmpty()) throw new Exception("Authentication response missing token/user");
                        // Encrypt before updating in-memory session state. The token is
                        // never written to ordinary SharedPreferences after this migration.
                        SecretStore.put(this, "jellyfin_token", newToken);
                        token = newToken; userId = newUser;
                        getSharedPreferences("jellyfin", MODE_PRIVATE).edit().putString("server", server)
                            .putString("username", u).remove("token").putString("userId", userId).apply();
                        runOnUiThread(this::loadLibrary);
                    } catch (Exception e) { runOnUiThread(() -> status.setText("Login failed: " + e.getMessage())); }
                });
            }).show();
    }

    JSONObject request(String method, String path, JSONObject body, String extraQuery) throws Exception {
        final String base = server;
        if (base == null || base.isEmpty()) throw new Exception("Jellyfin server address is not configured");
        String requestUrl = base + path + (extraQuery == null || extraQuery.isEmpty() ? "" : "?" + extraQuery);
        URL endpoint = new URL(requestUrl);
        JellyfinNetworkPolicy.validate(this, endpoint);
        HttpURLConnection c = (HttpURLConnection) JellyfinNetworkPolicy.openConnection(this, endpoint);
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(9000);
            c.setReadTimeout(15000);
            // Never forward Jellyfin Authorization tokens to a redirect target.
            // The user can configure the canonical server URL explicitly instead.
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Accept", "application/json");
            String authHeader = "MediaBrowser Client=\"Jelly Lokal\", Device=\"Android\", DeviceId=\"JellyLokal-Jellyfin-Android\", Version=\"1.0\"";
            authHeader += ", Token=\"" + token + "\"";
            // Jellyfin requires client identity in Authorization even before a token is issued.
            c.setRequestProperty("Authorization", authHeader);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (in != null) {
                try (InputStream stream = in) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = stream.read(buf)) > 0) {
                        if (out.size() + n > 2_000_000) throw new Exception("Response too large");
                        out.write(buf, 0, n);
                    }
                }
            }
            String response = new String(out.toByteArray(), StandardCharsets.UTF_8);
            if (code >= 300 && code < 400) {
                throw new Exception("Jellyfin redirected the API request (HTTP " + code
                    + "). Update the saved server address to its final HTTPS/HTTP URL.");
            }
            if (code < 200 || code >= 300) {
                // Do not surface server-controlled response bodies: they may echo credentials,
                // session metadata, or attacker-controlled markup into logs and dialogs.
                if (code == 401 || code == 403) throw new Exception("HTTP " + code + " — session rejected; sign in again");
                throw new Exception("Jellyfin request failed (HTTP " + code + ")");
            }
            return response.isEmpty() ? new JSONObject() : new JSONObject(response);
        } finally {
            c.disconnect();
        }
    }

    /** Random movie picks for the Jellyfin library screen. Keep this request on the configured Jellyfin origin and never follow redirects with credentials. */
    /**
     * Fetch a poster without allowing Jellyfin credentials to follow an arbitrary
     * redirect. Same-origin redirects may retain the token; cross-origin redirects
     * are followed without credentials, and HTTPS is never downgraded.
     */
    android.graphics.Bitmap loadPrimaryImage(String itemId, int maxWidth) throws Exception {
        URL origin = new URL(server);
        JellyfinNetworkPolicy.validate(this, origin);
        URL current = new URL(server + "/Items/" + android.net.Uri.encode(itemId)
            + "/Images/Primary?maxWidth=" + maxWidth);
        for (int hop = 0; hop <= 4; hop++) {
            JellyfinNetworkPolicy.validate(this, current);
            String protocol = current.getProtocol();
            if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol))
                throw new SecurityException("Unsupported Jellyfin image URL scheme");
            if (current.getUserInfo() != null) throw new SecurityException("Jellyfin image URL credentials are not allowed");
            // Jellyfin artwork is part of the configured server, not an arbitrary
            // LAN resource. Require the complete origin before opening each redirect hop.
            if (!sameOrigin(origin, current))
                throw new SecurityException("Jellyfin image redirects must stay on the configured server origin");
            if ("https".equalsIgnoreCase(origin.getProtocol()) && !"https".equalsIgnoreCase(protocol))
                throw new SecurityException("Jellyfin image redirect downgraded HTTPS");
            HttpURLConnection conn = (HttpURLConnection) JellyfinNetworkPolicy.openConnection(this, current);
            try {
                conn.setConnectTimeout(9000);
                conn.setReadTimeout(15000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("X-Emby-Token", token);
                conn.setRequestProperty("Authorization", "MediaBrowser Token=" + token);
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.trim().isEmpty() || hop == 4)
                        throw new java.io.IOException("Invalid or excessive Jellyfin image redirect");
                    current = new URL(current, location);
                    continue;
                }
                if (code < 200 || code >= 300) throw new java.io.IOException("Jellyfin image HTTP " + code);
                long length = conn.getContentLengthLong();
                if (length > 8L * 1024 * 1024) throw new java.io.IOException("Jellyfin image is too large");
                try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        if (out.size() + count > 8 * 1024 * 1024) throw new java.io.IOException("Jellyfin image is too large");
                        out.write(buffer, 0, count);
                    }
                    byte[] bytes = out.toByteArray();
                    android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                    if (!JellyfinImagePolicy.allowDimensions(bounds.outWidth, bounds.outHeight))
                        throw new java.io.IOException("Jellyfin artwork has unsafe image dimensions");
                    android.graphics.BitmapFactory.Options decode = new android.graphics.BitmapFactory.Options();
                    decode.inSampleSize = JellyfinImagePolicy.sampleSize(bounds.outWidth, bounds.outHeight, maxWidth);
                    decode.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
                    android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, decode);
                    if (bitmap == null) throw new java.io.IOException("Jellyfin artwork could not be decoded");
                    return bitmap;
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new java.io.IOException("Too many Jellyfin image redirects");
    }

    private static boolean sameOrigin(URL a, URL b) {
        int ap = a.getPort() >= 0 ? a.getPort() : ("https".equalsIgnoreCase(a.getProtocol()) ? 443 : 80);
        int bp = b.getPort() >= 0 ? b.getPort() : ("https".equalsIgnoreCase(b.getProtocol()) ? 443 : 80);
        return a.getProtocol().equalsIgnoreCase(b.getProtocol())
            && a.getHost().equalsIgnoreCase(b.getHost()) && ap == bp;
    }

    void loadLibrary() {
        if (token.isEmpty() || userId.isEmpty()) { connectionDialog(); return; }
        requestGeneration++; detailGeneration++; posterGeneration++; startIndex = 0; totalItems = 0; pageLoading = false; list.removeAllViews(); posterRow = null; loadMoreButton = null;
        if (searchBox != null) searchBox.setHint("Search " + (libraryType.equals("Movie") ? "movies" : "series") + "…");
        status.setText("Loading Jellyfin " + libraryType + " library…");
        if (searchTerm.isEmpty()) loadHighlights();
        loadItemsPage();
    }

    void loadItemsPage() {
        if (pageLoading) return;
        pageLoading = true;
        final int generation = requestGeneration;
        final int requestedStart = startIndex;
        if (loadMoreButton != null) { list.removeView(loadMoreButton); loadMoreButton = null; }
        App.io.execute(() -> {
            try {
                JSONObject result = request("GET", "/Users/" + userId + "/Items", null,
                    "Recursive=true&IncludeItemTypes=" + libraryType + "&SortBy=" + sortBy + "&SortOrder=" + (sortBy.equals("SortName") ? "Ascending" : "Descending") + "&StartIndex=" + startIndex + "&Limit=60&Fields=Overview%2CPrimaryImageAspectRatio%2CProductionYear" + (searchTerm.isEmpty() ? "" : "&SearchTerm=" + android.net.Uri.encode(searchTerm)));
                JSONArray items = result.optJSONArray("Items"); int total = result.optInt("TotalRecordCount", totalItems);
                runOnUiThread(() -> {
                    if (generation != requestGeneration || requestedStart != startIndex) return;
                    pageLoading = false; totalItems = total;
                    status.setText("Showing " + Math.min(startIndex + (items == null ? 0 : items.length()), totalItems) + " / " + totalItems + " " + (libraryType.equals("Movie") ? "movies" : "series") + " · " + server);
                    if (items == null || items.length() == 0) { if (startIndex == 0) addRow(searchTerm.isEmpty() ? "No items found. Check library permissions." : "No results for “" + searchTerm + "”.", null); return; }
                    posterColumns = columnsForWidth();
                    for (int i = 0; i < items.length(); i++) { JSONObject item = items.optJSONObject(i); if (item == null) continue;
                        String id = item.optString("Id"), name = item.optString("Name"), type = item.optString("Type"), year = item.optString("ProductionYear");
                        addPoster(id, name, year, () -> openItemDetail(id, name)); }
                    startIndex += items.length();
                    if (startIndex < totalItems) { loadMoreButton = text("Load " + Math.min(60, totalItems - startIndex) + " more  ·  " + startIndex + " / " + totalItems, 14); loadMoreButton.setGravity(Gravity.CENTER); loadMoreButton.setBackground(PlayerUi.rounded(cardHi(), dp(12)));
                        loadMoreButton.setOnClickListener(v -> { if (loadMoreButton != null) loadMoreButton.setText("Loading…"); loadItemsPage(); }); LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(dp(8), dp(10), dp(8), dp(16)); list.addView(loadMoreButton, lp);
                    } else { TextView end = text("All " + totalItems + " " + (libraryType.equals("Movie") ? "movies" : "series") + " loaded", 12); end.setGravity(Gravity.CENTER); end.setTextColor(muted()); list.addView(end); }
                });
            } catch (Exception e) { runOnUiThread(() -> { if (generation == requestGeneration) { pageLoading = false; status.setText("Jellyfin error: " + e.getMessage()); } }); }
        });
    }

    void loadHighlights() {
        final int generation = requestGeneration;
        if (!searchTerm.isEmpty()) return;

        // Fixed hosts keep row order deterministic even when API responses finish at different times.
        LinearLayout highlights = new LinearLayout(this);
        highlights.setOrientation(LinearLayout.VERTICAL);
        LinearLayout resumeHost = new LinearLayout(this);
        resumeHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout recentHost = new LinearLayout(this);
        recentHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout randomHost = new LinearLayout(this);
        randomHost.setOrientation(LinearLayout.VERTICAL);
        highlights.addView(resumeHost);
        highlights.addView(recentHost);
        if ("Movie".equals(libraryType)) highlights.addView(randomHost);
        list.addView(highlights, 0);

        // Existing shelves load independently; a random refresh never reloads either one.
        App.io.execute(() -> {
            try {
                JSONObject resume = request("GET", "/Users/" + userId + "/Items/Resume", null,
                    "Limit=8&IncludeItemTypes=" + libraryType + "&MediaTypes=Video&Fields=Overview%2CProductionYear%2CRunTimeTicks%2CUserData");
                JSONObject recent = request("GET", "/Users/" + userId + "/Items", null,
                    "Recursive=true&IncludeItemTypes=" + libraryType + "&SortBy=DateCreated&SortOrder=Descending&Limit=8&Fields=Overview%2CProductionYear%2CRunTimeTicks%2CUserData");
                JSONArray resumeItems = resume.optJSONArray("Items");
                JSONArray recentItems = recent.optJSONArray("Items");
                runOnUiThread(() -> {
                    if (generation != requestGeneration || isFinishing() || !searchTerm.isEmpty()) return;
                    if (resumeItems != null && resumeItems.length() > 0)
                        addHighlightRow(resumeHost, "CONTINUE WATCHING", resumeItems, true);
                    if (recentItems != null && recentItems.length() > 0)
                        addHighlightRow(recentHost, "NEWLY ADDED", recentItems, false);
                });
            } catch (Exception ignored) { }
        });

        if (!"Movie".equals(libraryType)) {
            randomMovieStrip = null;
            randomShuffleButton = null;
            return;
        }

        // Show the last selection immediately, then always ask Jellyfin for a fresh random set.
        JSONArray cached = null;
        String cacheKey = server + "\n" + userId;
        synchronized (RANDOM_MOVIE_CACHE_LOCK) {
            if (cacheKey.equals(randomMovieCacheKey) && !randomMovieCacheJson.isEmpty()) {
                try { cached = new JSONArray(randomMovieCacheJson); }
                catch (Exception invalidCache) { randomMovieCacheJson = ""; randomMovieCacheKey = ""; }
            }
        }
        buildRandomMovieShelf(randomHost, cached);
        refreshRandomMovies();
    }

    void buildRandomMovieShelf(LinearLayout parent, JSONArray cached) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);

        TextView title = text("FILM ACAK · JELLYFIN", 14);
        title.setTextColor(accent());
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        randomShuffleButton = actionChip("↻ ACAK", 12, cardHi());
        randomShuffleButton.setContentDescription("Acak ulang pilihan film Jellyfin");
        randomShuffleButton.setFocusable(true);
        randomShuffleButton.setFocusableInTouchMode(false);
        randomShuffleButton.setOnClickListener(v -> refreshRandomMovies());
        header.addView(randomShuffleButton, new LinearLayout.LayoutParams(-2, dp(36)));
        parent.addView(header);

        android.widget.HorizontalScrollView horizontal = new android.widget.HorizontalScrollView(this);
        horizontal.setHorizontalScrollBarEnabled(false);
        horizontal.setFillViewport(false);
        randomMovieStrip = new LinearLayout(this);
        randomMovieStrip.setOrientation(LinearLayout.HORIZONTAL);
        horizontal.addView(randomMovieStrip);
        parent.addView(horizontal);

        if (cached != null && cached.length() > 0) populateRandomMovieStrip(cached);
        else showRandomMovieMessage("Memuat pilihan acak…");
    }

    void showRandomMovieMessage(String message) {
        if (randomMovieStrip == null) return;
        randomMovieStrip.removeAllViews();
        TextView note = text(message, 12);
        note.setTextColor(muted());
        note.setPadding(dp(8), dp(8), dp(8), dp(12));
        randomMovieStrip.addView(note);
    }

    void refreshRandomMovies() {
        if (randomMovieLoading || randomMovieStrip == null || isFinishing()
                || !"Movie".equals(libraryType) || !searchTerm.isEmpty()
                || server == null || server.isEmpty() || token == null || token.isEmpty()
                || userId == null || userId.isEmpty()) return;

        randomMovieLoading = true;
        final int generation = ++randomMovieRequestGeneration;
        final String cacheKey = server + "\n" + userId;
        final String requestUserId = userId;
        if (randomShuffleButton != null) {
            randomShuffleButton.setText("MEMUAT…");
            randomShuffleButton.setEnabled(false);
            randomShuffleButton.setAlpha(0.65f);
        }
        if (randomMovieStrip.getChildCount() == 0)
            showRandomMovieMessage("Memuat pilihan acak…");

        App.io.execute(() -> {
            try {
                JSONObject random = request("GET", "/Users/" + android.net.Uri.encode(requestUserId) + "/Items", null,
                    "Recursive=true&IncludeItemTypes=Movie&SortBy=Random&Limit=12&Fields=ProductionYear%2CRunTimeTicks%2CUserData");
                JSONArray responseItems = random.optJSONArray("Items");
                if (responseItems == null || responseItems.length() == 0)
                    throw new java.io.IOException("Jellyfin tidak mengembalikan film acak");
                // Take a bounded snapshot before handing it to the UI thread.
                JSONArray result = new JSONArray();
                java.util.HashSet<String> seen = new java.util.HashSet<>();
                for (int i = 0; i < responseItems.length() && result.length() < 12; i++) {
                    JSONObject item = responseItems.optJSONObject(i);
                    if (item == null) continue;
                    String id = item.optString("Id", "");
                    String name = item.optString("Name", "").trim();
                    if (id.isEmpty() || name.isEmpty() || !seen.add(id)) continue;
                    result.put(item);
                }
                if (result.length() == 0) throw new java.io.IOException("Tidak ada film yang bisa ditampilkan");
                runOnUiThread(() -> {
                    if (generation != randomMovieRequestGeneration) return;
                    randomMovieLoading = false;
                    boolean refreshAgain = randomRefreshPending
                        || !cacheKey.equals(server + "\n" + userId);
                    randomRefreshPending = false;
                    if (isFinishing() || !"Movie".equals(libraryType) || randomMovieStrip == null) {
                        restoreRandomShuffleButton();
                        return;
                    }
                    if (!cacheKey.equals(server + "\n" + userId)) {
                        restoreRandomShuffleButton();
                        if (randomMovieStrip.isAttachedToWindow())
                            randomMovieStrip.post(this::refreshRandomMovies);
                        return;
                    }
                    synchronized (RANDOM_MOVIE_CACHE_LOCK) {
                        randomMovieCacheKey = cacheKey;
                        randomMovieCacheJson = result.toString();
                    }
                    populateRandomMovieStrip(result);
                    restoreRandomShuffleButton();
                    if (refreshAgain && randomMovieStrip.isAttachedToWindow())
                        randomMovieStrip.post(this::refreshRandomMovies);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (generation != randomMovieRequestGeneration) return;
                    randomMovieLoading = false;
                    boolean refreshAgain = randomRefreshPending;
                    randomRefreshPending = false;
                    restoreRandomShuffleButton();
                    if (randomMovieStrip != null && randomMovieStrip.getChildCount() == 0)
                        showRandomMovieMessage("Gagal memuat film acak. Tekan ACAK untuk mencoba lagi.");
                    if (refreshAgain && !isFinishing() && "Movie".equals(libraryType)
                            && randomMovieStrip != null && randomMovieStrip.isAttachedToWindow())
                        randomMovieStrip.post(this::refreshRandomMovies);
                });
            }
        });
    }

    void restoreRandomShuffleButton() {
        if (randomShuffleButton == null) return;
        randomShuffleButton.setText("↻ ACAK");
        randomShuffleButton.setEnabled(true);
        randomShuffleButton.setAlpha(1f);
    }

    void populateRandomMovieStrip(JSONArray items) {
        if (randomMovieStrip == null) return;
        randomMovieStrip.removeAllViews();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        int shelfPosterWidth = landscapePhone() ? dp(118) : compactPhoneLayout() ? dp(92) : dp(104);
        for (int i = 0; i < items.length() && seen.size() < 12; i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("Id", "");
            String name = item.optString("Name", "").trim();
            if (id.isEmpty() || name.isEmpty() || !seen.add(id)) continue;
            String year = item.isNull("ProductionYear") ? "" : item.optString("ProductionYear", "");

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(4), dp(4), dp(4), dp(8));
            ImageView poster = new ImageView(this);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            poster.setBackground(PlayerUi.rounded(cardHi(), dp(8)));
            card.addView(poster, new LinearLayout.LayoutParams(shelfPosterWidth, shelfPosterWidth * 3 / 2));
            TextView caption = text(name + (year.isEmpty() ? "" : "\n" + year), 11);
            caption.setMaxLines(2);
            caption.setWidth(shelfPosterWidth);
            card.addView(caption);
            card.setFocusable(true);
            card.setFocusableInTouchMode(false);
            card.setClickable(true);
            card.setOnClickListener(v -> openItemDetail(id, name));
            randomMovieStrip.addView(card);

            String imageKey = "jellyfin-shelf:" + server + ":" + id + "@240";
            poster.setTag(imageKey);
            android.graphics.Bitmap cached = PlayerUi.images.get(imageKey);
            if (cached != null) {
                poster.setImageBitmap(cached);
            } else {
                posterIo.execute(() -> {
                    try {
                        android.graphics.Bitmap bitmap = loadPrimaryImage(id, 240);
                        if (bitmap == null) return;
                        PlayerUi.images.put(imageKey, bitmap);
                        runOnUiThread(() -> {
                            if (!isFinishing() && imageKey.equals(poster.getTag()))
                                poster.setImageBitmap(bitmap);
                        });
                    } catch (Exception ignored) { }
                });
            }
        }
        if (randomMovieStrip.getChildCount() == 0)
            showRandomMovieMessage("Tidak ada film yang bisa ditampilkan.");
    }

    void addHighlightRow(LinearLayout parent, String heading, JSONArray items, boolean withProgress) {
        TextView title = text(heading, 14); title.setTextColor(accent()); parent.addView(title);
        android.widget.HorizontalScrollView horizontal = new android.widget.HorizontalScrollView(this);
        horizontal.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this); strip.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i); if (item == null) continue;
            String id = item.optString("Id"), name = item.optString("Name"), year = item.optString("ProductionYear");
            long position = item.optJSONObject("UserData") == null ? 0 : item.optJSONObject("UserData").optLong("PlaybackPositionTicks");
            long duration = item.optLong("RunTimeTicks");
            LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(4), dp(4), dp(4), dp(8));
            ImageView poster = new ImageView(this); poster.setScaleType(ImageView.ScaleType.CENTER_CROP); poster.setBackground(PlayerUi.rounded(cardHi(), dp(8)));
            int shelfPosterWidth = landscapePhone() ? dp(118) : compactPhoneLayout() ? dp(92) : dp(104);
            card.addView(poster, new LinearLayout.LayoutParams(shelfPosterWidth, shelfPosterWidth * 3 / 2));
            if (withProgress) {
                android.widget.ProgressBar progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                progress.setMax(100); progress.setProgress(duration > 0 ? (int)Math.max(0, Math.min(100, position * 100L / duration)) : 0);
                card.addView(progress, new LinearLayout.LayoutParams(shelfPosterWidth, dp(4)));
            }
            TextView caption = text(name + (year.isEmpty() ? "" : "\n" + year), 11); caption.setMaxLines(2); caption.setWidth(shelfPosterWidth); card.addView(caption);
            card.setOnClickListener(v -> openItemDetail(id, name)); strip.addView(card);
            posterIo.execute(() -> {
                try {
                    android.graphics.Bitmap bitmap = loadPrimaryImage(id, 240);
                    if (bitmap != null) runOnUiThread(() -> poster.setImageBitmap(bitmap));
                } catch (Exception ignored) { }
            });
        }
        horizontal.addView(strip); parent.addView(horizontal);
    }

    void openItemDetail(String itemId, String title) {
        final int generation = ++detailGeneration;
        status.setText("Loading details…");
        App.io.execute(() -> {
            try {
                JSONObject item = request("GET", "/Users/" + userId + "/Items/" + itemId, null, "Fields=Overview%2CGenres%2CProductionYear%2CRunTimeTicks%2CUserData");
                runOnUiThread(() -> {
                    if (generation != detailGeneration || isFinishing()) return;
                    String overview = item.optString("Overview", "No description available.");
                    String type = item.optString("Type");
                    String year = item.optString("ProductionYear");
                    String summary = (year.isEmpty() ? "" : year + " · ") + type + "\\n\\n" + android.text.Html.fromHtml(overview).toString();
                    AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setMessage(summary)
                        .setNegativeButton("Close", null)
                        .setPositiveButton("Play", (d,w) -> { if ("Series".equals(type)) loadSeasons(itemId, title); else play(itemId, title); }).create();
                    dialog.show();
                });
            } catch (Exception e) { runOnUiThread(() -> { if (generation == detailGeneration && !isFinishing()) status.setText("Detail error: " + e.getMessage()); }); }
        });
    }

    void addPoster(String itemId, String title, String year, Runnable action) {
        final int generation = posterGeneration;
        if (posterRow == null || posterRow.getChildCount() >= posterColumns) { posterRow = new LinearLayout(this); posterRow.setOrientation(LinearLayout.HORIZONTAL); LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2); rowLp.bottomMargin = dp(8); list.addView(posterRow, rowLp); }
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setGravity(Gravity.CENTER_HORIZONTAL); card.setPadding(dp(4), dp(4), dp(4), dp(6)); card.setBackground(PlayerUi.rounded(cardColor(), dp(10))); card.setClickable(true); card.setFocusable(true); card.setOnClickListener(v -> action.run());
        ImageView poster = new ImageView(this); poster.setScaleType(ImageView.ScaleType.CENTER_CROP); poster.setBackground(PlayerUi.rounded(cardHi(), dp(8))); poster.setAdjustViewBounds(false); int screenWidth = getResources().getDisplayMetrics().widthPixels; int availableWidth = landscapePhone() || App.tv ? Math.min(screenWidth - dp(48), dp(1200)) : screenWidth - dp(20);
        int posterWidth = Math.max(dp(72), availableWidth / posterColumns - dp(14)); LinearLayout.LayoutParams imageLp = new LinearLayout.LayoutParams(-1, posterWidth * 3 / 2); card.addView(poster, imageLp);
        TextView label = text(title + (year.isEmpty() ? "" : "\n" + year), App.tv ? 13 : 11); label.setGravity(Gravity.CENTER); label.setMaxLines(2); label.setPadding(dp(2), dp(5), dp(2), dp(2)); card.addView(label, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(0, -2, 1); cardLp.setMargins(dp(3), 0, dp(3), 0); posterRow.addView(card, cardLp);
        posterIo.execute(() -> {
            if (generation != posterGeneration) return;
            try {
                android.graphics.Bitmap bitmap = loadPrimaryImage(itemId, 360);
                if (bitmap != null) runOnUiThread(() -> {
                    if (generation == posterGeneration && !isFinishing()) poster.setImageBitmap(bitmap);
                    else bitmap.recycle();
                });
            } catch (Exception ignored) { }
        });
    }

    void loadSeasons(String seriesId, String seriesName) {
        posterGeneration++;
        final int generation = ++requestGeneration;
        status.setText("Loading seasons…"); list.removeAllViews();
        App.io.execute(() -> {
            try {
                JSONObject r = request("GET", "/Shows/" + seriesId + "/Seasons", null, "UserId=" + userId);
                JSONArray a = r.optJSONArray("Items");
                runOnUiThread(() -> {
                    if (generation != requestGeneration || isFinishing()) return;
                    addRow("‹  Back to library", this::loadLibrary);
                    if (a != null) for (int i=0;i<a.length();i++) {
                        JSONObject season = a.optJSONObject(i); if (season == null) continue;
                        String sid = season.optString("Id"), title = season.optString("Name");
                        addRow("Season  " + title, () -> loadEpisodes(seriesId, sid, seriesName));
                    }
                    status.setText(seriesName);
                });
            } catch (Exception e) { runOnUiThread(() -> { if (generation == requestGeneration && !isFinishing()) status.setText("Season error: " + e.getMessage()); }); }
        });
    }

    void loadEpisodes(String seriesId, String seasonId, String seriesName) {
        posterGeneration++;
        final int generation = ++requestGeneration;
        status.setText("Loading episodes…"); list.removeAllViews();
        App.io.execute(() -> {
            try {
                JSONObject r = request("GET", "/Shows/" + seriesId + "/Episodes", null, "UserId=" + userId + "&SeasonId=" + seasonId + "&Fields=Overview");
                JSONArray a = r.optJSONArray("Items");
                runOnUiThread(() -> {
                    if (generation != requestGeneration || isFinishing()) return;
                    addRow("‹  Back to seasons", () -> loadSeasons(seriesId, seriesName));
                    if (a != null) for (int i=0;i<a.length();i++) {
                        JSONObject ep = a.optJSONObject(i); if (ep == null) continue;
                        String id = ep.optString("Id"), name = ep.optString("Name");
                        int sn = ep.optInt("ParentIndexNumber"), en = ep.optInt("IndexNumber");
                        addRow("▶  S" + sn + "E" + en + "  " + name, () -> play(id, seriesName + " · S" + sn + "E" + en + " " + name));
                    }
                    status.setText(seriesName + " · Episodes");
                });
            } catch (Exception e) { runOnUiThread(() -> { if (generation == requestGeneration && !isFinishing()) status.setText("Episode error: " + e.getMessage()); }); }
        });
    }

    void play(String itemId, String title) {
        posterGeneration++;
        final int generation = ++requestGeneration;
        status.setText("Preparing playback…");
        App.io.execute(() -> {
            try {
                JSONObject item = request("GET", "/Users/" + userId + "/Items/" + itemId, null, "Fields=RunTimeTicks%2CUserData");
                JSONObject userData = item.optJSONObject("UserData");
                long resumeTicks = userData == null ? 0 : userData.optLong("PlaybackPositionTicks", 0);
                long runtimeTicks = item.optLong("RunTimeTicks", 0);
                if (userData != null && userData.optBoolean("Played", false)) resumeTicks = 0;
                if (runtimeTicks > 0 && resumeTicks >= runtimeTicks - 300000000L) resumeTicks = 0;
                JSONObject r = request("POST", "/Items/" + itemId + "/PlaybackInfo",
                    new JSONObject().put("UserId", userId).put("StartTimeTicks", resumeTicks), "");
                JSONArray sources = r.optJSONArray("MediaSources");
                if (sources == null || sources.length() == 0) throw new Exception("Jellyfin returned no media source");
                JSONObject source = JellyfinPlayback.selectSource(sources);
                String url = JellyfinPlayback.streamUrl(server, itemId, source);
                String sourceId = source.optString("Id", "");
                String playSessionId = r.optString("PlaySessionId");
                JSONArray mediaStreams = source.optJSONArray("MediaStreams");
                if (mediaStreams == null) mediaStreams = new JSONArray();
                String playMethod = JellyfinPlayback.playMethod(source);
                Map<String,String> headers = new HashMap<>();
                final String streamUrl = url;
                final long startMs = resumeTicks / 10000L;
                final String mediaStreamsJson = mediaStreams.toString();
                runOnUiThread(() -> {
                    if (generation != requestGeneration || isFinishing()) return;
                    Intent intent = PlayerActivity.open(this, streamUrl, "", headers, new ArrayList<>(), title);
                    intent.putExtra("jellyfinServer", server);
                    intent.putExtra("jellyfinUserId", userId);
                    intent.putExtra("jellyfinItemId", itemId);
                    intent.putExtra("jellyfinMediaSourceId", sourceId);
                    intent.putExtra("jellyfinPlayMethod", playMethod);
                    intent.putExtra("jellyfinPlaySessionId", playSessionId);
                    intent.putExtra("jellyfinMediaStreams", mediaStreamsJson);
                    intent.putExtra("jellyfinResumeMs", startMs);
                    startActivity(intent);
                });
            } catch (Exception e) { runOnUiThread(() -> { if (generation == requestGeneration && !isFinishing()) status.setText("Playback error: " + e.getMessage()); }); }
        });
    }

    void addRow(String label, Runnable action) {
        TextView row = text(label, 15); row.setBackground(PlayerUi.rounded(cardColor(), dp(12)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = dp(7); list.addView(row, lp);
        if (action != null) { row.setFocusable(true); row.setClickable(true); row.setOnClickListener(v -> action.run()); }
    }
    @Override protected void onDestroy() {
        // Ignore any queued poster/UI callbacks from this Activity after rotation or exit.
        requestGeneration++; detailGeneration++; posterGeneration++; randomMovieRequestGeneration++;
        randomMovieLoading = false;
        randomRefreshPending = false;
        randomMovieStrip = null;
        randomShuffleButton = null;
        super.onDestroy();
    }

    void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}