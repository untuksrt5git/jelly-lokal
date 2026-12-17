package me.champdev.weblock;

import android.app.Activity;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

import androidx.media3.common.C;
import androidx.media3.common.Player;

import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Owns the Jellyfin playback-session lifecycle independently from PlayerActivity UI.
 * A single worker preserves Playing -> Progress -> Stopped order.
 */
final class JellyfinPlaybackReporter {
    private final Activity activity;
    private final ExecutorService queue = Executors.newSingleThreadExecutor();
    private volatile boolean started;
    private volatile boolean startPending;
    private volatile boolean stopped;
    private volatile long lastStartAttemptMs;

    JellyfinPlaybackReporter(Activity activity) {
        this.activity = activity;
    }

    boolean isStarted() { return started; }
    boolean isStartPending() { return startPending; }
    long lastStartAttemptMs() { return lastStartAttemptMs; }

    void report(String event, Player player, int audioStreamIndex, int subtitleStreamIndex) {
        if (!"Playing".equals(event) && !"Progress".equals(event) && !"Stopped".equals(event)) return;

        Intent intent = activity.getIntent();
        String host = intent.getStringExtra("jellyfinServer");
        String itemId = intent.getStringExtra("jellyfinItemId");
        String authToken = SecretStore.get(activity, "jellyfin_token");
        if (host == null || itemId == null || authToken == null || authToken.isEmpty() || stopped) return;

        if ("Playing".equals(event)) {
            if (started || startPending) return;
            long now = SystemClock.elapsedRealtime();
            if (lastStartAttemptMs > 0 && now - lastStartAttemptMs < 10000L) return;
            lastStartAttemptMs = now;
            startPending = true;
        }
        // Queue progress behind an in-flight Playing event; don't drop the final position.
        if ("Progress".equals(event) && !started && !startPending) return;
        if ("Stopped".equals(event)) stopped = true;

        final String endpoint = "Playing".equals(event) ? "/Sessions/Playing"
            : "Stopped".equals(event) ? "/Sessions/Playing/Stopped" : "/Sessions/Playing/Progress";
        final long positionTicks = player == null ? 0 : Math.max(0, player.getCurrentPosition()) * 10000L;
        final long durationTicks = player == null || player.getDuration() == C.TIME_UNSET
            ? 0 : Math.max(0, player.getDuration()) * 10000L;
        final String mediaSourceId = intent.getStringExtra("jellyfinMediaSourceId");
        final String playSessionId = intent.getStringExtra("jellyfinPlaySessionId");
        final String userId = intent.getStringExtra("jellyfinUserId");
        final boolean paused = player == null || !player.getPlayWhenReady();

        try {
            queue.execute(() -> {
                HttpURLConnection connection = null;
                try {
                    // A failed initial Playing request invalidates later queued Progress/Stopped events.
                    if (!"Playing".equals(event) && !started) return;
                    String playMethod = intent.getStringExtra("jellyfinPlayMethod");
                    if (playMethod == null || playMethod.isEmpty()) playMethod = "DirectPlay";
                    JSONObject body = new JSONObject().put("ItemId", itemId)
                        .put("PositionTicks", positionTicks).put("PlayMethod", playMethod)
                        .put("IsPaused", paused).put("IsMuted", false).put("CanSeek", true);
                    // Explicit Off is JSON null; an unresolved local track is omitted, never misreported as Off.
                    if (audioStreamIndex >= 0) body.put("AudioStreamIndex", audioStreamIndex);
                    else if (audioStreamIndex == -1) body.put("AudioStreamIndex", JSONObject.NULL);
                    if (subtitleStreamIndex >= 0) body.put("SubtitleStreamIndex", subtitleStreamIndex);
                    else if (subtitleStreamIndex == -1) body.put("SubtitleStreamIndex", JSONObject.NULL);
                    if ("Playing".equals(event))
                        body.put("RepeatMode", "RepeatNone").put("PlaybackOrder", "Default");
                    if ("Stopped".equals(event)) body.put("Failed", false);
                    if (mediaSourceId != null && !mediaSourceId.isEmpty()) body.put("MediaSourceId", mediaSourceId);
                    if (playSessionId != null && !playSessionId.isEmpty()) body.put("PlaySessionId", playSessionId);
                    if (durationTicks > 0) body.put("RunTimeTicks", durationTicks);

                    java.net.URL reportUrl = new java.net.URL(host + endpoint);
                    JellyfinNetworkPolicy.validate(activity, reportUrl);
                    connection = (HttpURLConnection) JellyfinNetworkPolicy.openConnection(activity, reportUrl);
                    connection.setInstanceFollowRedirects(false);
                    connection.setRequestMethod("POST");
                    connection.setConnectTimeout(7000);
                    connection.setReadTimeout(7000);
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json");
                    connection.setRequestProperty("Accept", "application/json");
                    connection.setRequestProperty("X-Emby-Token", authToken);
                    String auth = "MediaBrowser Client=\"Jelly Lokal\", Device=\"Android\", DeviceId=\"JellyLokal-Jellyfin-Android\", Version=\"1.0\", Token=\"" + authToken + "\"";
                    connection.setRequestProperty("X-Emby-Authorization", auth);
                    connection.setRequestProperty("Authorization", auth);
                    try (java.io.OutputStream output = connection.getOutputStream()) {
                        output.write(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    int response = connection.getResponseCode();
                    if (response >= 200 && response < 300 && "Playing".equals(event)) {
                        started = true;
                        startPending = false;
                    }
                    if (response < 200 || response >= 300) {
                        java.io.InputStream errorStream = connection.getErrorStream();
                        if (errorStream != null) {
                            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                            byte[] chunk = new byte[512];
                            int count, total = 0;
                            while ((count = errorStream.read(chunk)) != -1 && total < 1024) {
                                int keep = Math.min(count, 1024 - total);
                                buffer.write(chunk, 0, keep);
                                total += keep;
                            }
                            errorStream.close();
                        }
                        Log.w("JellyfinPlayback", event + " HTTP " + response);
                        if ("Playing".equals(event)) startPending = false;
                    }
                } catch (Exception error) {
                    if ("Playing".equals(event)) startPending = false;
                    Log.w("JellyfinPlayback", event + " report failed (" + error.getClass().getSimpleName() + ")");
                } finally {
                    if (connection != null) connection.disconnect();
                    if ("Stopped".equals(event)) queue.shutdown();
                }
            });
        } catch (RejectedExecutionException closed) {
            if ("Playing".equals(event)) startPending = false;
        }
    }

    void shutdown() {
        queue.shutdown();
    }
}
