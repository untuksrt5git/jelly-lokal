package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.content.res.Configuration;
import android.view.WindowManager;
import android.media.AudioManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.SubtitleView;
import androidx.media3.common.VideoSize;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Dedicated Jellyfin playback surface; no dependency on StreamHub's shared player. */
public final class JellyfinPlayerActivity extends Activity {
    private ExoPlayer player;
    private android.view.SurfaceView surface;
    private android.view.TextureView texture;
    private SubtitleView subtitleView;
    private boolean onTexture;
    private float videoRatio;
    private FrameLayout rootView;
    private android.view.View recommendationPanel;
    private final float[] playbackSpeeds = StreamHubPlayerCore.SPEEDS;
    private final TextView[] playbackSpeedButtons = new TextView[4];
    private float selectedPlaybackSpeed = 1.0f;
    private android.view.View controlsActions, speedControls, transportControls, timelineControls;
    private SeekBar timelineSeek;
    private TextView timelineCurrent, timelineTotal, playPauseButton;
    private boolean timelineDragging;
    private long pendingTimelineMs;
    private TextView showControlsButton, scrubLabel, fullscreenButton, fullscreenExitButton;
    private LinearLayout gestureIndicator;
    private TextView gestureIcon;
    private android.view.View gestureFill;
    private FrameLayout gestureTrack;
    private FrameLayout miniSeekTrack;
    private android.view.View miniSeekFill;
    private final Runnable miniSeekTick = new Runnable() {
        @Override public void run() {
            updateMiniSeek();
            if (player != null && !stopped) main.postDelayed(this, 500);
        }
    };
    private final Runnable hudTimelineTick = new Runnable() {
        @Override public void run() {
            updateTimeline();
            if (player != null && !stopped) main.postDelayed(this, 500);
        }
    };
    private boolean fullscreenLandscape;
    private boolean controlsHidden;
    private int lastOrientation = Configuration.ORIENTATION_UNDEFINED;
    private boolean scrubTracking, scrubActive;
    // StreamHub gesture parity: double-tap skip and press-and-hold 2x forward / reverse.
    private android.view.GestureDetector playerGestures;
    private int holdingDirection;
    private float heldPlaybackSpeed = 1f;
    private long holdReversePosition;
    private final Runnable holdReverseTick = new Runnable() {
        @Override public void run() {
            if (holdingDirection != -1 || player == null) return;
            holdReversePosition = Math.max(0L, holdReversePosition - 500L);
            StreamHubPlayerCore.seekTo(player, holdReversePosition);
            updateTimeline();
            if (holdReversePosition > 0L) main.postDelayed(this, 250L);
        }
    };
    private int gestureMode; // 0=undecided, 1=seek, 2=brightness, 3=volume
    private float gestureStartY, gestureStartValue;
    private AudioManager audioManager;
    private float scrubDownX, scrubDownY;
    private long scrubStartMs, scrubTargetMs;
    private final Runnable hideScrubLabel = () -> {
        if (gestureIndicator != null && !scrubActive) gestureIndicator.setVisibility(android.view.View.GONE);
    };
    private final Runnable autoHidePlayerTabs = () -> {
        if (player != null && player.isPlaying() && !scrubActive) hidePlayerTabs();
    };
    private String server, token, userId, itemId, mediaSourceId, playSessionId, playMethod;
    private JSONArray streams = new JSONArray();
    private long resumeMs;
    private int audioStreamIndex = -2, subtitleStreamIndex = -2; // -1=Off, -2=unknown/unmapped
    private volatile boolean started, startPending, stopped;
    private final ExecutorService reports = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            if (player != null && !stopped) {
                if (started) reportSession("Progress");
                else if (!startPending) reportSession("Playing");
            }
            if (!stopped) main.postDelayed(this, 15000);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyImmersiveFullscreen();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        server = getIntent().getStringExtra("jellyfinServer");
        token = SecretStore.get(this, "jellyfin_token");
        userId = getIntent().getStringExtra("jellyfinUserId");
        itemId = getIntent().getStringExtra("jellyfinItemId");
        mediaSourceId = getIntent().getStringExtra("jellyfinMediaSourceId");
        playSessionId = getIntent().getStringExtra("jellyfinPlaySessionId");
        playMethod = getIntent().getStringExtra("jellyfinPlayMethod");
        String url = getIntent().getStringExtra("jellyfinUrl");
        resumeMs = Math.max(0, getIntent().getLongExtra("jellyfinResumeMs", 0));
        try { streams = new JSONArray(getIntent().getStringExtra("jellyfinMediaStreams")); }
        catch (Exception ignored) { streams = new JSONArray(); }
        if (server == null || token == null || token.isEmpty() || url == null || itemId == null || userId == null) {
            finish();
            return;
        }
        try {
            JellyfinNetworkPolicy.validateMedia(this, server, url);
            JellyfinHttpDataSource.Factory data = new JellyfinHttpDataSource.Factory(this, server, token);
            player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(data))
                .build();
            player.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
            player.setHandleAudioBecomingNoisy(true);
            // Match StreamHub's rendering path: SurfaceView for the normal, low-overhead
            // FIT mode; TextureView only when fullscreen crop needs clipping/transforms.
            surface = new android.view.SurfaceView(this);
            texture = new android.view.TextureView(this);
            texture.setVisibility(android.view.View.GONE);
            FrameLayout root = new FrameLayout(this);
            rootView = root;
            lastOrientation = getResources().getConfiguration().orientation;
            root.setBackgroundColor(Color.BLACK);
            root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyVideoFit());
            root.addView(surface, new FrameLayout.LayoutParams(-1, -1));
            root.addView(texture, new FrameLayout.LayoutParams(-1, -1));
            subtitleView = new SubtitleView(this);
            subtitleView.setUserDefaultStyle();
            subtitleView.setUserDefaultTextSize();
            root.addView(subtitleView, new FrameLayout.LayoutParams(-1, -1));
            // StreamHub's slim edge timeline stays visible when the main HUD fades.
            miniSeekTrack = new FrameLayout(this);
            miniSeekTrack.setBackgroundColor(0x66FFFFFF);
            miniSeekFill = new android.view.View(this);
            miniSeekFill.setBackgroundColor(0xFF4DA3FF);
            miniSeekTrack.addView(miniSeekFill, new FrameLayout.LayoutParams(0, -1, Gravity.START));
            FrameLayout.LayoutParams miniSeekLp = new FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM);
            root.addView(miniSeekTrack, miniSeekLp);
            // Compact StreamHub-style action chips along the top edge.
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            actions.addView(action("Audio", () -> chooseTrack(C.TRACK_TYPE_AUDIO)));
            actions.addView(action("Subtitle", () -> chooseTrack(C.TRACK_TYPE_TEXT)));
            actions.addView(action("More", this::loadMoreToWatch));
            fullscreenButton = action("Full", this::toggleFullscreen);
            actions.addView(fullscreenButton);
            actions.addView(action("Hide", this::hidePlayerTabs));
            controlsActions = actions;
            FrameLayout.LayoutParams actionLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            actionLp.setMargins(0, dp(10), dp(10), 0);
            root.addView(actions, actionLp);

            // Playback speed is a vertical rail on the right, ordered from 1x
            // at the top to 3x at the bottom, with large touch targets.
            LinearLayout speedRail = new LinearLayout(this);
            speedRail.setOrientation(LinearLayout.VERTICAL);
            speedRail.setGravity(Gravity.CENTER_HORIZONTAL);
            speedRail.setPadding(dp(5), dp(5), dp(5), dp(5));
            speedRail.setBackground(Home.rounded(0xCC08111F, dp(12)));
            String[] speedLabels = new String[]{"1×", "1.5×", "2×", "3×"};
            for (int i = 0; i < playbackSpeeds.length; i++) {
                final int speedIndex = i;
                TextView speedButton = new TextView(this);
                playbackSpeedButtons[i] = speedButton;
                speedButton.setText(speedLabels[i]);
                speedButton.setTextColor(Color.WHITE);
                speedButton.setTextSize(13);
                speedButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                speedButton.setGravity(Gravity.CENTER);
                speedButton.setMinWidth(dp(56));
                speedButton.setMinHeight(dp(46));
                speedButton.setPadding(dp(8), dp(6), dp(8), dp(6));
                speedButton.setFocusable(true);
                speedButton.setClickable(true);
                speedButton.setOnClickListener(v -> setPlaybackSpeed(playbackSpeeds[speedIndex]));
                LinearLayout.LayoutParams speedLp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) speedLp.topMargin = dp(4);
                speedRail.addView(speedButton, speedLp);
            }
            speedControls = speedRail;
            FrameLayout.LayoutParams speedLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.END);
            speedLp.setMargins(0, 0, dp(10), 0);
            root.addView(speedRail, speedLp);

            // Custom StreamHub-style transport HUD: center skip/play controls and a full-width timeline.
            LinearLayout transport = new LinearLayout(this);
            transport.setOrientation(LinearLayout.HORIZONTAL);
            transport.setGravity(Gravity.CENTER);
            TextView back10 = transportButton("−10", dp(54), 46, () -> seekBy(-10000));
            playPauseButton = transportButton("Ⅱ", dp(64), 54, this::togglePlayback);
            TextView forward10 = transportButton("+10", dp(54), 46, () -> seekBy(10000));
            transport.addView(back10);
            transport.addView(playPauseButton);
            transport.addView(forward10);
            transportControls = transport;
            root.addView(transport, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

            LinearLayout timeline = new LinearLayout(this);
            timeline.setOrientation(LinearLayout.VERTICAL);
            timeline.setPadding(dp(16), dp(16), dp(16), dp(8));
            timeline.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0xCC000000}));
            LinearLayout timelineRow = new LinearLayout(this);
            timelineRow.setGravity(Gravity.CENTER_VERTICAL);
            timelineCurrent = new TextView(this);
            timelineCurrent.setTextColor(Color.WHITE);
            timelineCurrent.setTextSize(12);
            timelineCurrent.setText("00:00");
            timelineTotal = new TextView(this);
            timelineTotal.setTextColor(Color.WHITE);
            timelineTotal.setTextSize(12);
            timelineTotal.setText("00:00");
            timelineSeek = new SeekBar(this);
            timelineSeek.setMax(1000);
            timelineSeek.setPadding(dp(8), 0, dp(8), 0);
            timelineSeek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF4DA3FF));
            timelineSeek.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFF4DA3FF));
            timelineSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (fromUser && player != null) {
                        long duration = player.getDuration();
                        if (duration > 0 && duration != C.TIME_UNSET) {
                            pendingTimelineMs = duration * progress / 1000L;
                            timelineCurrent.setText(clockMs(pendingTimelineMs));
                        }
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar bar) { timelineDragging = true; }
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    timelineDragging = false;
                    if (player != null && !player.isCurrentMediaItemLive()) player.seekTo(pendingTimelineMs);
                    updateTimeline();
                }
            });
            LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(0, dp(34), 1f);
            timelineRow.addView(timelineCurrent);
            timelineRow.addView(timelineSeek, seekParams);
            timelineRow.addView(timelineTotal);
            timeline.addView(timelineRow);
            timelineControls = timeline;
            FrameLayout.LayoutParams timelineLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            timelineLp.setMargins(0, 0, 0, dp(4));
            root.addView(timeline, timelineLp);
            timeline.bringToFront();

            // Small restore chip remains reachable after the tabs are hidden.
            scrubLabel = new TextView(this);
            scrubLabel.setTextColor(Color.WHITE);
            scrubLabel.setTextSize(15);
            scrubLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            scrubLabel.setGravity(Gravity.CENTER);
            scrubLabel.setPadding(dp(16), dp(10), dp(16), dp(10));
            scrubLabel.setBackgroundColor(Color.TRANSPARENT);
            scrubLabel.setGravity(Gravity.CENTER);
            scrubLabel.setTextSize(13);
            scrubLabel.setPadding(0, dp(7), 0, 0);
            gestureIndicator = new LinearLayout(this);
            gestureIndicator.setOrientation(LinearLayout.VERTICAL);
            gestureIndicator.setGravity(Gravity.CENTER_HORIZONTAL);
            gestureIndicator.setPadding(dp(16), dp(12), dp(16), dp(10));
            gestureIndicator.setBackground(Home.rounded(0xB0000000, dp(18)));
            gestureIcon = new TextView(this);
            gestureIcon.setTextColor(Color.WHITE);
            gestureIcon.setTextSize(23);
            gestureIcon.setGravity(Gravity.CENTER);
            gestureIndicator.addView(gestureIcon, new LinearLayout.LayoutParams(dp(34), dp(30)));
            gestureTrack = new FrameLayout(this);
            gestureTrack.setBackground(Home.rounded(0x55FFFFFF, dp(4)));
            gestureFill = new android.view.View(this);
            gestureFill.setBackground(Home.rounded(0xFF4DA3FF, dp(4)));
            gestureTrack.addView(gestureFill, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));
            LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(dp(8), dp(92));
            trackLp.topMargin = dp(8);
            gestureIndicator.addView(gestureTrack, trackLp);
            gestureIndicator.addView(scrubLabel, new LinearLayout.LayoutParams(dp(132), -2));
            gestureIndicator.setVisibility(android.view.View.GONE);
            root.addView(gestureIndicator, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

            fullscreenExitButton = action("EXIT FULLSCREEN", this::toggleFullscreen);
            fullscreenExitButton.setVisibility(android.view.View.GONE);
            FrameLayout.LayoutParams exitLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            exitLp.setMargins(dp(10), dp(10), 0, 0);
            root.addView(fullscreenExitButton, exitLp);
            showControlsButton = action("SHOW", this::showPlayerTabs);
            showControlsButton.setVisibility(android.view.View.GONE);
            FrameLayout.LayoutParams showLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            showLp.setMargins(0, dp(10), dp(10), 0);
            root.addView(showControlsButton, showLp);
            updatePlaybackSpeedButtons();
            setContentView(root);
            player.setVideoSurfaceView(surface);
            surface.setOnClickListener(v -> showPlayerTabs());
            texture.setOnClickListener(v -> showPlayerTabs());
            // Match StreamHub: horizontal drag previews a target position, then commits on release.
            // Keep the top action chips and right-side speed rail clickable by excluding their zones.
            surface.setOnTouchListener((target, event) -> handleSeekGesture(target, event));
            texture.setOnTouchListener((target, event) -> handleSeekGesture(target, event));
            MediaItem mediaItem = buildMediaItem(url);
            setTitle("Jelly Lokal · " + getIntent().getStringExtra("jellyfinTitle"));
            player.setMediaItem(mediaItem);
            player.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int playbackState) {
                    if (playbackState == Player.STATE_READY) {
                        syncTrackIndexes();
                        updateTimeline();
                        updatePlayPauseButton();
                        if (!started && !startPending) reportSession("Playing");
                        main.removeCallbacks(progressTick);
                        main.postDelayed(progressTick, 15000);
                        main.removeCallbacks(autoHidePlayerTabs);
                        main.postDelayed(autoHidePlayerTabs, 3500);
                    }
                    if (playbackState == Player.STATE_ENDED && started) reportSession("Stopped");
                }
                @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                    if (started && !stopped) reportSession("Progress");
                }
                @Override public void onVideoSizeChanged(VideoSize size) {
                    videoRatio = size.height == 0 ? 0f : size.width * size.pixelWidthHeightRatio / size.height;
                    applyVideoFit();
                }
                @Override public void onCues(androidx.media3.common.text.CueGroup cues) {
                    if (subtitleView != null) subtitleView.setCues(cues.cues);
                }
                @Override public void onTracksChanged(Tracks tracks) {
                    syncTrackIndexes();
                }
                @Override public void onIsPlayingChanged(boolean isPlaying) {
                    updatePlayPauseButton();
                }
                @Override public void onPositionDiscontinuity(Player.PositionInfo oldPosition,
                        Player.PositionInfo newPosition, int reason) {
                    if (started && !stopped) reportSession("Progress");
                }
            });
            player.prepare();
            main.removeCallbacks(miniSeekTick);
            main.post(miniSeekTick);
            main.removeCallbacks(hudTimelineTick);
            main.post(hudTimelineTick);
            player.seekTo(resumeMs);
            player.play();
        } catch (Exception e) {
            Toast.makeText(this, "Jellyfin playback blocked: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private boolean handleSeekGesture(android.view.View target, MotionEvent event) {
        if (playerGestures == null) {
            playerGestures = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(MotionEvent e) { return true; }
                    @Override public void onLongPress(MotionEvent e) {
                        if (gestureMode != 0 || player == null || player.isCurrentMediaItemLive()) return;
                        beginHoldPlayback(e.getX() >= target.getWidth() / 2f);
                    }
                    @Override public boolean onDoubleTap(MotionEvent e) {
                        if (player == null || player.isCurrentMediaItemLive()) return true;
                        float third = target.getWidth() / 3f;
                        if (e.getX() < third) seekBy(-10000L);
                        else if (e.getX() > 2f * third) seekBy(10000L);
                        else togglePlayback();
                        return true;
                    }
                });
        }
        playerGestures.onTouchEvent(event);
        if (holdingDirection != 0) {
            int heldAction = event.getActionMasked();
            if (heldAction == MotionEvent.ACTION_UP || heldAction == MotionEvent.ACTION_CANCEL) endHoldPlayback();
            return true;
        }
        if (player == null || target == null) return false;
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            // Brightness and volume gestures also work for live streams; only seeking is disabled.
            scrubTracking = true;
            scrubActive = false;
            gestureMode = 0;
            scrubDownX = event.getX();
            scrubDownY = event.getY();
            gestureStartY = event.getY();
            scrubStartMs = Math.max(0, player.getCurrentPosition());
            scrubTargetMs = scrubStartMs;
            gestureStartValue = 0f;
            return false;
        }
        if (!scrubTracking) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - scrubDownX;
            float dy = event.getY() - scrubDownY;
            float slop = dp(14);
            if (gestureMode == 0) {
                if (Math.abs(dx) <= slop && Math.abs(dy) <= slop) return false;
                if (Math.abs(dy) > Math.abs(dx)) {
                    // Match StreamHub: left half adjusts brightness; right half adjusts volume.
                    float x = scrubDownX;
                    if (x > dp(28) && x < target.getWidth() * 0.5f) {
                        gestureMode = 2;
                        gestureStartValue = currentBrightness();
                    } else if (x >= target.getWidth() * 0.5f && x < target.getWidth() - dp(76)) {
                        gestureMode = 3;
                        gestureStartValue = currentVolume();
                    } else {
                        scrubTracking = false;
                        return false;
                    }
                    scrubActive = true;
                    main.removeCallbacks(hideScrubLabel);
                } else {
                    // Seek is reserved for the central 56% of the picture.
                    if (player.isCurrentMediaItemLive()
                            || scrubDownX < target.getWidth() * 0.22f
                            || scrubDownX > target.getWidth() * 0.78f
                            || scrubDownY < target.getHeight() * 0.22f
                            || scrubDownY > target.getHeight() * 0.78f) {
                        scrubTracking = false;
                        return false;
                    }
                    gestureMode = 1;
                    long duration = player.getDuration();
                    if (duration <= 0 || duration == C.TIME_UNSET) {
                        scrubTracking = false;
                        return false;
                    }
                    scrubActive = true;
                    main.removeCallbacks(hideScrubLabel);
                }
                // Cancel the original DOWN so PlayerView cannot mistake this drag for a tap.
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                target.onTouchEvent(cancel);
                cancel.recycle();
            }
            if (gestureMode == 1) {
                long duration = player.getDuration();
                if (duration <= 0 || duration == C.TIME_UNSET) return true;
                long delta = Math.round(duration * dx / (target.getWidth() * 1.5d));
                scrubTargetMs = Math.max(0, Math.min(duration, scrubStartMs + delta));
                 scrubLabel.setText((delta >= 0 ? "+" : "−") + clockMs(Math.abs(delta))
                    + "  " + clockMs(scrubTargetMs) + " / " + clockMs(duration));
                updateGestureIndicator(1, duration <= 0 ? 0f : (float) scrubTargetMs / duration);
            } else if (gestureMode == 2) {
                float value = clamp01(gestureStartValue - dy / Math.max(1f, target.getHeight() * 0.72f));
                setBrightness(value);
                scrubLabel.setText("Brightness  " + Math.round(value * 100) + "%");
                updateGestureIndicator(2, value);
            } else if (gestureMode == 3) {
                float value = clamp01(gestureStartValue - dy / Math.max(1f, target.getHeight() * 0.72f));
                setVolume(value);
                scrubLabel.setText("Volume  " + Math.round(value * 100) + "%");
                updateGestureIndicator(3, value);
            }
            gestureIndicator.setVisibility(android.view.View.VISIBLE);
            gestureIndicator.bringToFront();
            if (controlsActions != null) controlsActions.bringToFront();
            if (speedControls != null && speedControls.getVisibility() == android.view.View.VISIBLE)
                speedControls.bringToFront();
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean handled = scrubActive;
            boolean commitSeek = gestureMode == 1 && scrubActive && action == MotionEvent.ACTION_UP;
            scrubTracking = false;
            scrubActive = false;
            if (commitSeek) StreamHubPlayerCore.seekTo(player, scrubTargetMs);
            if (handled) {
                main.removeCallbacks(hideScrubLabel);
                main.postDelayed(hideScrubLabel, gestureMode == 1 ? 1100 : 850);
            } else if (gestureIndicator != null) {
                gestureIndicator.setVisibility(android.view.View.GONE);
            }
            gestureMode = 0;
            return handled;
        }
        return scrubActive;
    }


    private void beginHoldPlayback(boolean forward) {
        if (player == null || player.isCurrentMediaItemLive() || holdingDirection != 0) return;
        holdingDirection = forward ? 1 : -1;
        hidePlayerTabs();
        if (forward) {
            heldPlaybackSpeed = player.getPlaybackParameters().speed;
            StreamHubPlayerCore.setSpeed(player, 2f);
            scrubLabel.setText("2×  ▶▶");
        } else {
            holdReversePosition = Math.max(0L, player.getCurrentPosition());
            scrubLabel.setText("◀◀  2×");
            main.removeCallbacks(holdReverseTick);
            main.post(holdReverseTick);
        }
        gestureIndicator.setVisibility(android.view.View.VISIBLE);
        gestureIndicator.bringToFront();
    }

    private void endHoldPlayback() {
        if (holdingDirection == 1 && player != null) {
            StreamHubPlayerCore.setSpeed(player, heldPlaybackSpeed);
            selectedPlaybackSpeed = heldPlaybackSpeed;
            updatePlaybackSpeedButtons();
        }
        main.removeCallbacks(holdReverseTick);
        holdingDirection = 0;
        if (gestureIndicator != null) gestureIndicator.setVisibility(android.view.View.GONE);
    }

    private void updateMiniSeek() {
        if (miniSeekTrack == null || miniSeekFill == null || player == null) return;
        long duration = player.getDuration();
        float fraction = duration > 0 && duration != C.TIME_UNSET
            ? clamp01((float) player.getCurrentPosition() / (float) duration) : 0f;
        int width = Math.max(0, Math.round(miniSeekTrack.getWidth() * fraction));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) miniSeekFill.getLayoutParams();
        if (lp.width != width) {
            lp.width = width;
            miniSeekFill.setLayoutParams(lp);
        }
        miniSeekTrack.setAlpha(controlsHidden ? 0.92f : 0.55f);
    }

    private void updateGestureIndicator(int mode, float value) {
        if (gestureIcon == null || gestureFill == null || gestureTrack == null) return;
        gestureIcon.setText(mode == 2 ? "☼" : mode == 3 ? "♪" : "↔");
        int trackHeight = gestureTrack.getHeight() > 0 ? gestureTrack.getHeight() : dp(92);
        android.widget.FrameLayout.LayoutParams lp =
            (android.widget.FrameLayout.LayoutParams) gestureFill.getLayoutParams();
        lp.height = Math.max(0, Math.min(trackHeight, Math.round(trackHeight * clamp01(value))));
        gestureFill.setLayoutParams(lp);
    }

    private float clamp01(float value) { return Math.max(0f, Math.min(1f, value)); }

    private float currentBrightness() {
        float value = getWindow().getAttributes().screenBrightness;
        if (value < 0f) value = 0.5f;
        return clamp01(value);
    }

    private void setBrightness(float value) {
        WindowManager.LayoutParams attrs = getWindow().getAttributes();
        attrs.screenBrightness = clamp01(value);
        getWindow().setAttributes(attrs);
    }

    private float currentVolume() {
        if (audioManager == null) return 0.5f;
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return max <= 0 ? 0f : (float) audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / max;
    }

    private void setVolume(float value) {
        if (audioManager == null) return;
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int volume = Math.round(clamp01(value) * max);
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
    }

    private void applyImmersiveFullscreen() {
        final int flags = android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attrs);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveFullscreen();
    }

    private String clockMs(long millis) {
        long seconds = Math.max(0, millis / 1000L);
        return String.format(Locale.ROOT, "%02d:%02d:%02d",
            seconds / 3600L, (seconds / 60L) % 60L, seconds % 60L);
    }

    private void hidePlayerTabs() {
        main.removeCallbacks(autoHidePlayerTabs);
        controlsHidden = true;
        applyPlayerControlsVisibility(false, false);
    }

    private void showPlayerTabs() {
        controlsHidden = false;
        applyPlayerControlsVisibility(true, true);
        main.removeCallbacks(autoHidePlayerTabs);
        main.postDelayed(autoHidePlayerTabs, 3500);
    }

    private void applyPlayerControlsVisibility(boolean show, boolean animate) {
        if (controlsActions != null) setControlVisibility(controlsActions, show, animate);
        if (speedControls != null) setControlVisibility(speedControls, show, animate);
        if (transportControls != null) setControlVisibility(transportControls, show, animate);
        if (timelineControls != null) setControlVisibility(timelineControls, show, animate);
        if (fullscreenExitButton != null)
            fullscreenExitButton.setVisibility(fullscreenLandscape ? android.view.View.VISIBLE : android.view.View.GONE);
        if (showControlsButton != null) {
            showControlsButton.setVisibility(show ? android.view.View.GONE : android.view.View.VISIBLE);
            showControlsButton.setAlpha(1f);
            showControlsButton.setTranslationY(0f);
            showControlsButton.bringToFront();
        }
        if (rootView != null) {
            if (showControlsButton != null) rootView.bringChildToFront(showControlsButton);
            rootView.requestLayout();
            rootView.invalidate();
        }
    }

    private void setControlVisibility(android.view.View control, boolean show, boolean animate) {
        control.animate().cancel();
        if (!show) {
            if (animate && control.getVisibility() == android.view.View.VISIBLE) {
                control.animate().alpha(0f).setDuration(130).withEndAction(
                    () -> control.setVisibility(android.view.View.GONE)).start();
            } else {
                control.setAlpha(0f);
                control.setVisibility(android.view.View.GONE);
            }
        } else {
            control.setVisibility(android.view.View.VISIBLE);
            if (animate) {
                control.setAlpha(0f);
                control.setTranslationY(dp(5));
                control.animate().alpha(1f).translationY(0f).setDuration(180).start();
            } else {
                control.setAlpha(1f);
                control.setTranslationY(0f);
            }
        }
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyImmersiveFullscreen();
        if (rootView == null) return;
        lastOrientation = newConfig.orientation;
        rootView.post(this::applyVideoFit);
        // Re-anchor the restore chip after rotation. In portrait it sits lower,
        // clear of the status bar/notch and away from the top action row.
        if (showControlsButton != null) {
            FrameLayout.LayoutParams restoreLp = (FrameLayout.LayoutParams) showControlsButton.getLayoutParams();
            // Keep SHOW in a stable, reachable top-right position in both
            // orientations. A bottom anchor in portrait can land beneath the
            // system navigation area after a landscape -> portrait transition.
            restoreLp.gravity = Gravity.TOP | Gravity.END;
            restoreLp.setMargins(0,
                dp(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE ? 10 : 58),
                dp(12), 0);
            showControlsButton.setLayoutParams(restoreLp);
        }
        if (controlsActions != null) {
            FrameLayout.LayoutParams actionLp = (FrameLayout.LayoutParams) controlsActions.getLayoutParams();
            actionLp.gravity = Gravity.TOP | Gravity.END;
            actionLp.setMargins(0, dp(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE ? 10 : 8),
                dp(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE ? 10 : 6), 0);
            controlsActions.setLayoutParams(actionLp);
        }
        if (speedControls != null) {
            FrameLayout.LayoutParams speedLp = (FrameLayout.LayoutParams) speedControls.getLayoutParams();
            speedLp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
            speedLp.setMargins(0, 0, dp(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE ? 10 : 6), 0);
            speedControls.setLayoutParams(speedLp);
        }
        // Keep the player's current position/session intact; only reflow overlays.
        applyPlayerControlsVisibility(!controlsHidden, false);
        if (showControlsButton != null && !controlsHidden)
            showControlsButton.setVisibility(android.view.View.GONE);
        if (controlsActions != null) rootView.bringChildToFront(controlsActions);
        if (speedControls != null) rootView.bringChildToFront(speedControls);
        if (showControlsButton != null && controlsHidden)
            rootView.bringChildToFront(showControlsButton);
        rootView.requestLayout();
        rootView.invalidate();
        // Do not fade the entire video surface during rotation; only controls
        // are re-laid out, so the picture remains visually stable.
    }

    // Same rendering policy as StreamHub: keep the cheap SurfaceView for FIT,
    // switch to TextureView only for a cropped fullscreen frame.
    private void applyVideoFit() {
        if (rootView == null || surface == null || texture == null) return;
        int w = rootView.getWidth(), h = rootView.getHeight();
        if (w <= 0 || h <= 0 || videoRatio <= 0f) return;
        if (!fullscreenLandscape) {
            useTexture(false);
            int vw = w, vh = Math.round(w / videoRatio);
            if (vh > h) { vh = h; vw = Math.round(h * videoRatio); }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(vw, vh, Gravity.CENTER);
            surface.setLayoutParams(lp);
            return;
        }
        useTexture(true);
        int vw = Math.max(w, Math.round(h * videoRatio));
        int vh = Math.max(h, Math.round(w / videoRatio));
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setScale(vw / (float) w, vh / (float) h, w / 2f, h / 2f);
        texture.setTransform(matrix);
    }

    private void useTexture(boolean enabled) {
        if (enabled == onTexture || player == null) return;
        onTexture = enabled;
        if (enabled) {
            texture.setVisibility(android.view.View.VISIBLE);
            player.setVideoTextureView(texture);
            surface.setVisibility(android.view.View.GONE);
        } else {
            surface.setVisibility(android.view.View.VISIBLE);
            player.setVideoSurfaceView(surface);
            texture.setVisibility(android.view.View.GONE);
        }
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_BACK
                && event.getAction() == android.view.KeyEvent.ACTION_UP
                && fullscreenLandscape) {
            toggleFullscreen();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void toggleFullscreen() {
        if (surface == null) return;
        fullscreenLandscape = !fullscreenLandscape;
        if (fullscreenLandscape) {
            // Dedicated landscape fill mode, similar to a browser video player's
            // expand control. ZOOM fills the display without stretching the image.
            applyVideoFit();
            if (fullscreenButton != null) fullscreenButton.setText("Exit");
            if (fullscreenExitButton != null) fullscreenExitButton.setVisibility(android.view.View.VISIBLE);
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else {
            applyVideoFit();
            if (fullscreenButton != null) fullscreenButton.setText("Full");
            if (fullscreenExitButton != null) fullscreenExitButton.setVisibility(android.view.View.GONE);
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
        }
        applyImmersiveFullscreen();
    }

    private void setPlaybackSpeed(float speed) {
        if (!StreamHubPlayerCore.setSpeed(player, speed)) return;
        selectedPlaybackSpeed = speed;
        updatePlaybackSpeedButtons();
        main.removeCallbacks(autoHidePlayerTabs);
        main.postDelayed(autoHidePlayerTabs, 3500);
    }

    private void updatePlaybackSpeedButtons() {
        for (int i = 0; i < playbackSpeedButtons.length; i++) {
            TextView button = playbackSpeedButtons[i];
            if (button == null) continue;
            boolean selected = Math.abs(playbackSpeeds[i] - selectedPlaybackSpeed) < 0.01f;
            button.setTextColor(Color.WHITE);
            button.setSelected(selected);
            button.setBackground(Home.rounded(selected ? 0xFF2368A8 : 0xFF26364B, dp(9)));
            button.setContentDescription("Playback speed " + playbackSpeeds[i] + " times"
                + (selected ? ", selected" : ""));
        }
    }

    private MediaItem buildMediaItem(String url) throws Exception {
        MediaItem.Builder builder = new MediaItem.Builder().setUri(url);
        ArrayList<MediaItem.SubtitleConfiguration> external = new ArrayList<>();
        for (int i = 0; i < streams.length(); i++) {
            JSONObject stream = streams.optJSONObject(i);
            if (stream == null || !"Subtitle".equalsIgnoreCase(stream.optString("Type"))
                    || !stream.optBoolean("IsExternal", false)) continue;
            int index = stream.optInt("Index", -1);
            if (index < 0) continue;
            String codec = stream.optString("Codec", "").toLowerCase(Locale.ROOT);
            String ext = codec.contains("ass") ? "ass" : codec.contains("ssa") ? "ssa"
                : codec.contains("vtt") ? "vtt" : codec.contains("subrip") ? "srt" : "srt";
            String delivery = stream.optString("DeliveryUrl", "").trim();
            if (delivery.isEmpty() && mediaSourceId != null && !mediaSourceId.isEmpty())
                delivery = "/Videos/" + Uri.encode(itemId) + "/" + Uri.encode(mediaSourceId)
                    + "/Subtitles/" + index + "/0/Stream." + ext;
            if (delivery.isEmpty()) continue;
            URL subtitle = delivery.matches("(?i)^https?://.*")
                ? new URL(delivery) : new URL(new URL(server.endsWith("/") ? server : server + "/"), delivery);
            JellyfinNetworkPolicy.validateMedia(this, server, subtitle.toExternalForm());
            String mime = codec.contains("ass") || codec.contains("ssa") || ext.equals("ass") || ext.equals("ssa")
                ? MimeTypes.TEXT_SSA : ext.equals("vtt") ? MimeTypes.TEXT_VTT : MimeTypes.APPLICATION_SUBRIP;
            String language = stream.optString("Language", "").trim();
            if (language.isEmpty() || "null".equalsIgnoreCase(language)) language = "und";
            String label = subtitleLabel(stream, index);
            int flags = (stream.optBoolean("IsDefault", false) ? C.SELECTION_FLAG_DEFAULT : 0)
                | (stream.optBoolean("IsForced", false) ? C.SELECTION_FLAG_FORCED : 0);
            MediaItem.SubtitleConfiguration.Builder sub = new MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.toString()))
                .setId("jellyfin-" + index).setMimeType(mime).setLabel(label).setSelectionFlags(flags);
            if (!"und".equals(language)) sub.setLanguage(language);
            external.add(sub.build());
        }
        builder.setSubtitleConfigurations(external);
        return builder.build();
    }

    /** Recommendations are fetched from this Jellyfin server only; no StreamHub catalogue is consulted. */
    private void loadMoreToWatch() {
        if (server == null || userId == null || token == null) return;
        Toast.makeText(this, "Loading Jellyfin recommendations…", Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            try {
                String fields = "Fields=Overview%2CProductionYear%2CRunTimeTicks%2CUserData";
                JSONArray items = null;
                // Prefer server-provided similar titles; fall back to a shuffled
                // library shelf on Jellyfin versions that do not expose Similar.
                try {
                    JSONObject similar = requestJson("GET", "/Items/" + Uri.encode(itemId)
                        + "/Similar?UserId=" + Uri.encode(userId) + "&Limit=60&" + fields, null);
                    items = similar.optJSONArray("Items");
                } catch (Exception unsupportedSimilar) {
                    android.util.Log.d("JellyLokal", "Similar endpoint unavailable; using library fallback");
                }
                if (items == null || items.length() == 0) {
                    JSONObject response = requestJson("GET", "/Users/" + Uri.encode(userId)
                        + "/Items?Recursive=true&IncludeItemTypes=Movie%2CSeries&SortBy=Random&Limit=60&" + fields, null);
                    items = response.optJSONArray("Items");
                }
                ArrayList<JSONObject> picks = new ArrayList<>();
                java.util.HashSet<String> seen = new java.util.HashSet<>();
                if (items != null) for (int i = 0; i < items.length() && picks.size() < 40; i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item == null) continue;
                    String id = item.optString("Id", "");
                    if (id.isEmpty() || id.equals(itemId) || !seen.add(id)) continue;
                    picks.add(item);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (picks.isEmpty()) {
                        Toast.makeText(this, "No more Jellyfin videos to recommend", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    showRecommendationShelf(picks);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing()) Toast.makeText(this, "Jellyfin recommendations failed: "
                        + error.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showRecommendationShelf(List<JSONObject> picks) {
        if (rootView == null) return;
        if (recommendationPanel != null) rootView.removeView(recommendationPanel);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(0, dp(10), 0, dp(12));
        panel.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x9908111F, 0xEE08111F}));
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("MORE TO WATCH · JELLYFIN");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(dp(20), 0, dp(12), dp(4));
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = new TextView(this);
        close.setText("CLOSE  ×");
        close.setTextColor(0xFF9CCFFF);
        close.setTextSize(12);
        close.setPadding(dp(12), dp(6), dp(18), dp(6));
        close.setFocusable(true);
        close.setOnClickListener(v -> {
            if (recommendationPanel != null) rootView.removeView(recommendationPanel);
            recommendationPanel = null;
        });
        heading.addView(close);
        panel.addView(heading);
        android.widget.HorizontalScrollView horizontal = new android.widget.HorizontalScrollView(this);
        horizontal.setHorizontalScrollBarEnabled(false);
        horizontal.setClipChildren(false);
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setPadding(dp(18), dp(4), dp(18), dp(4));
        for (int i = 0; i < picks.size(); i++) {
            final JSONObject item = picks.get(i);
            final String id = item.optString("Id", "");
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setFocusableInTouchMode(App.tv);
            FrameLayout art = new FrameLayout(this);
            art.setBackground(Home.rounded(0xFF202A39, dp(9)));
            art.setClipToOutline(true);
            ImageView poster = new ImageView(this);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.addView(poster, new FrameLayout.LayoutParams(-1, -1));
            loadRecommendationPoster(poster, id);
            card.addView(art, new LinearLayout.LayoutParams(dp(94), dp(140)));
            TextView name = new TextView(this);
            String year = item.optString("ProductionYear", "");
            name.setText(item.optString("Name", "Jellyfin item") + (year.isEmpty() ? "" : " · " + year));
            name.setTextColor(Color.WHITE);
            name.setTextSize(11);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setPadding(dp(2), dp(5), dp(2), 0);
            card.addView(name, new LinearLayout.LayoutParams(dp(94), -2));
            android.graphics.drawable.GradientDrawable outline = Home.rounded(0, dp(9));
            outline.setStroke(dp(2), 0xFF28B8FF);
            card.setOnFocusChangeListener((v, focused) -> art.setForeground(focused ? outline : null));
            card.setOnClickListener(v -> {
                if (recommendationPanel != null) rootView.removeView(recommendationPanel);
                recommendationPanel = null;
                playRecommendation(item);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(10);
            row.addView(card, lp);
        }
        horizontal.addView(row);
        panel.addView(horizontal);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        rootView.addView(panel, lp);
        recommendationPanel = panel;
        if (App.tv && row.getChildCount() > 0) row.getChildAt(0).requestFocus();
    }

    private void loadRecommendationPoster(ImageView target, String itemId) {
        if (itemId == null || itemId.isEmpty()) return;
        target.setTag(itemId);
        App.io.execute(() -> {
            Bitmap bitmap = null;
            HttpURLConnection connection = null;
            try {
                URL url = new URL(server + "/Items/" + Uri.encode(itemId) + "/Images/Primary?maxWidth=240");
                JellyfinNetworkPolicy.validateMedia(this, server, url.toExternalForm());
                connection = JellyfinNetworkPolicy.openConnection(this, url);
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(7000);
                connection.setReadTimeout(9000);
                connection.setRequestProperty("X-Emby-Token", token);
                connection.setRequestProperty("Accept", "image/*");
                int status = connection.getResponseCode();
                if (status < 200 || status >= 300) throw new IOException("Poster HTTP " + status);
                try (java.io.InputStream in = connection.getInputStream();
                     java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192]; int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (out.size() + n > 3 * 1024 * 1024) throw new IOException("Poster exceeds 3 MB");
                        out.write(buffer, 0, n);
                    }
                    byte[] bytes = out.toByteArray();
                    bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                }
            } catch (Exception ignored) {
            } finally {
                if (connection != null) connection.disconnect();
            }
            Bitmap result = bitmap;
            runOnUiThread(() -> {
                if (result != null && itemId.equals(target.getTag()) && !isFinishing() && !isDestroyed())
                    target.setImageBitmap(result);
            });
        });
    }

    private void playRecommendation(JSONObject selected) {
        String selectedId = selected.optString("Id", "");
        String selectedTitle = selected.optString("Name", "Jellyfin");
        if (selectedId.isEmpty()) return;
        Toast.makeText(this, "Preparing " + selectedTitle + "…", Toast.LENGTH_SHORT).show();
        App.io.execute(() -> {
            try {
                // Series entries are containers. Resolve the first unwatched
                // episode (or the latest episode when all are watched) before
                // requesting playback information.
                JSONObject playable = selected;
                String selectedType = selected.optString("Type", "");
                if ("Series".equalsIgnoreCase(selectedType)) {
                    // Page through long-running series instead of silently ignoring
                    // unwatched episodes after the first 100 entries. Keep a hard cap
                    // to avoid unbounded server responses and stop as soon as the
                    // first unwatched episode is found in season/episode order.
                    JSONObject firstUnplayed = null;
                    JSONObject lastValid = null;
                    int startIndex = 0;
                    final int pageSize = 100;
                    final int maxEpisodes = 2000;
                    while (startIndex < maxEpisodes && firstUnplayed == null) {
                        JSONObject episodeResponse = requestJson("GET", "/Shows/" + Uri.encode(selectedId)
                            + "/Episodes?UserId=" + Uri.encode(userId)
                            + "&Fields=UserData%2CRunTimeTicks&SortBy=ParentIndexNumber%2CIndexNumber"
                            + "&SortOrder=Ascending&StartIndex=" + startIndex
                            + "&Limit=" + pageSize, null);
                        JSONArray page = episodeResponse.optJSONArray("Items");
                        if (page == null || page.length() == 0) break;
                        for (int i = 0; i < page.length(); i++) {
                            JSONObject episode = page.optJSONObject(i);
                            if (episode == null || episode.optString("Id", "").isEmpty()) continue;
                            lastValid = episode;
                            JSONObject episodeData = episode.optJSONObject("UserData");
                            if (episodeData == null || !episodeData.optBoolean("Played", false)) {
                                firstUnplayed = episode;
                                break;
                            }
                        }
                        startIndex += page.length();
                        int total = episodeResponse.optInt("TotalRecordCount", -1);
                        if (page.length() < pageSize || (total >= 0 && startIndex >= total)) break;
                    }
                    if (firstUnplayed == null && startIndex >= maxEpisodes)
                        throw new IOException("Series exceeds the safe episode scan limit (2000); refusing to choose an incomplete fallback");
                    playable = firstUnplayed != null ? firstUnplayed : lastValid;
                    if (playable == null) throw new IOException("No playable episodes found for this series");
                }
                String nextItemId = playable.optString("Id", "");
                String nextTitle = playable.optString("Name", selectedTitle);
                if ("Series".equalsIgnoreCase(selectedType)) nextTitle = selectedTitle + " · " + nextTitle;
                JSONObject userData = playable.optJSONObject("UserData");
                long resumeTicks = userData == null ? 0 : userData.optLong("PlaybackPositionTicks", 0);
                long runtimeTicks = playable.optLong("RunTimeTicks", 0);
                if (userData != null && userData.optBoolean("Played", false)) resumeTicks = 0;
                if (runtimeTicks > 0 && resumeTicks >= runtimeTicks - 300000000L) resumeTicks = 0;
                JSONObject playback = requestJson("POST", "/Items/" + Uri.encode(nextItemId)
                    + "/PlaybackInfo?UserId=" + Uri.encode(userId),
                    new JSONObject().put("UserId", userId).put("StartTimeTicks", Math.max(0, resumeTicks)));
                JSONArray sources = playback.optJSONArray("MediaSources");
                if (sources == null || sources.length() == 0) throw new IOException("Jellyfin returned no media source");
                JSONObject source = JellyfinPlayback.selectSource(sources);
                String streamUrl = JellyfinPlayback.streamUrl(server, nextItemId, source);
                JSONArray media = source.optJSONArray("MediaStreams");
                if (media == null) media = new JSONArray();
                final String launchItemId = nextItemId;
                final String launchTitle = nextTitle;
                final String nextUrl = streamUrl;
                final String sourceId = source.optString("Id", "");
                final String method = JellyfinPlayback.playMethod(source);
                final String sessionId = playback.optString("PlaySessionId", "");
                final String mediaJson = media.toString();
                final long startMs = Math.max(0, resumeTicks / 10000L);
                runOnUiThread(() -> {
                    Intent next = new Intent(this, JellyfinPlayerActivity.class);
                    next.putExtra("jellyfinServer", server);
                    next.putExtra("jellyfinUrl", nextUrl);
                    next.putExtra("jellyfinUserId", userId);
                    next.putExtra("jellyfinItemId", launchItemId);
                    next.putExtra("jellyfinMediaSourceId", sourceId);
                    next.putExtra("jellyfinPlayMethod", method);
                    next.putExtra("jellyfinPlaySessionId", sessionId);
                    next.putExtra("jellyfinMediaStreams", mediaJson);
                    next.putExtra("jellyfinResumeMs", startMs);
                    next.putExtra("jellyfinTitle", launchTitle);
                    startActivity(next);
                    finish();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing()) Toast.makeText(this, "Jellyfin playback failed: "
                        + error.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private JSONObject requestJson(String method, String path, JSONObject body) throws Exception {
        URL endpoint = new URL(server + path);
        JellyfinNetworkPolicy.validate(this, endpoint);
        HttpURLConnection connection = JellyfinNetworkPolicy.openConnection(this, endpoint);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(9000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Emby-Token", token);
            connection.setRequestProperty("Authorization", "MediaBrowser Client=\"JellyLokal\", Device=\"Android\", DeviceId=\"JellyLokal-Android\", Version=\"0.1\", Token=\"" + token + "\"");
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (java.io.OutputStream out = connection.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Jellyfin HTTP " + status);
            try (java.io.InputStream in = connection.getInputStream();
                 java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) {
                    if (out.size() + count > 2 * 1024 * 1024) throw new IOException("Jellyfin response is too large");
                    out.write(buffer, 0, count);
                }
                return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }


    private TextView transportButton(String label, int width, int height, Runnable click) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(label.equals("Ⅱ") ? 20 : 14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setBackground(Home.rounded(0x9908111F, dp(28)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, dp(height));
        lp.setMargins(dp(8), 0, dp(8), 0);
        button.setLayoutParams(lp);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    private void togglePlayback() {
        if (player == null) return;
        if (player.isPlaying()) player.pause(); else player.play();
        updatePlayPauseButton();
        showPlayerTabs();
    }

    private void updatePlayPauseButton() {
        if (playPauseButton != null) playPauseButton.setText(player != null && player.isPlaying() ? "Ⅱ" : "▶");
    }

    private void updateTimeline() {
        if (player == null || timelineSeek == null) return;
        long duration = player.getDuration();
        long position = Math.max(0, player.getCurrentPosition());
        boolean live = player.isCurrentMediaItemLive() || duration <= 0 || duration == C.TIME_UNSET;
        timelineSeek.setEnabled(!live);
        if (!timelineDragging) {
            timelineSeek.setProgress(live ? 0 : (int) Math.min(1000L, position * 1000L / duration));
            timelineCurrent.setText(clockMs(position));
        }
        timelineTotal.setText(live ? "LIVE" : clockMs(duration));
        updatePlayPauseButton();
    }

    private void seekBy(long deltaMs) {
        if (!StreamHubPlayerCore.seekBy(player, deltaMs)) return;
        updateTimeline();
        showPlayerTabs();
    }
    private TextView action(String label, Runnable run) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextColor(Color.WHITE);
        v.setTextSize(12);
        v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12), dp(8), dp(12), dp(8));
        v.setBackground(Home.rounded(0xCC172438, dp(9)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(38));
        lp.setMargins(dp(4), 0, dp(4), 0);
        v.setLayoutParams(lp);
        v.setFocusable(true);
        v.setOnClickListener(w -> run.run());
        return v;
    }

    private void chooseTrack(int type) {
        if (player == null) return;
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<TrackSelectionOverride> overrides = new ArrayList<>();
        if (type == C.TRACK_TYPE_TEXT) {
            labels.add("Off");
            overrides.add(null);
        }
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                Format format = group.getTrackFormat(i);
                labels.add(trackLabel(format, labels.size()));
                overrides.add(new TrackSelectionOverride(group.getMediaTrackGroup(), i));
            }
        }
        if (labels.isEmpty() || (type == C.TRACK_TYPE_AUDIO && labels.isEmpty())) {
            Toast.makeText(this, "No compatible tracks", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle(type == C.TRACK_TYPE_AUDIO ? "Audio track" : "Subtitle track")
            .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                androidx.media3.common.TrackSelectionParameters.Builder params = player.getTrackSelectionParameters()
                    .buildUpon().clearOverridesOfType(type);
                if (overrides.get(which) == null) params.setTrackTypeDisabled(type, true);
                else params.setTrackTypeDisabled(type, false).addOverride(overrides.get(which));
                player.setTrackSelectionParameters(params.build());
                if (type == C.TRACK_TYPE_AUDIO) {
                    audioStreamIndex = overrides.get(which) == null ? -1
                        : jellyfinIndexForFormat(type, overrides.get(which).mediaTrackGroup.getFormat(overrides.get(which).trackIndices.get(0)));
                    if (audioStreamIndex < 0 && overrides.get(which) != null) audioStreamIndex = -2;
                } else {
                    subtitleStreamIndex = overrides.get(which) == null ? -1
                        : jellyfinIndexForFormat(type, overrides.get(which).mediaTrackGroup.getFormat(overrides.get(which).trackIndices.get(0)));
                    if (subtitleStreamIndex < 0 && overrides.get(which) != null) subtitleStreamIndex = -2;
                }
                if (started) reportSession("Progress");
            }).show();
    }

    private String trackLabel(Format f, int number) {
        String label = f.label == null ? "" : f.label.trim();
        String language = f.language == null ? "" : f.language;
        String codec = f.sampleMimeType == null ? "" : f.sampleMimeType;
        String out = label.isEmpty() ? language : label;
        if (out.isEmpty()) out = codec;
        if (out.isEmpty()) out = "Track " + number;
        if (f.channelCount > 0 && f.channelCount > 1) out += " · " + f.channelCount + "ch";
        return out;
    }

    private String subtitleLabel(JSONObject stream, int index) {
        for (String key : new String[]{"DisplayTitle", "Title", "Language", "Codec", "Format"}) {
            String value = stream.optString(key, "").trim();
            if (!value.isEmpty() && !"null".equalsIgnoreCase(value) && !"und".equalsIgnoreCase(value)) return value;
        }
        return "Subtitle #" + index + (stream.optBoolean("IsExternal", false) ? " · External" : " · Internal");
    }

    private String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private int jellyfinIndexForFormat(int type, Format format) {
        String wanted = type == C.TRACK_TYPE_AUDIO ? "Audio" : "Subtitle";
        String id = format.id == null ? "" : format.id.trim();
        String language = format.language == null ? "" : androidx.media3.common.util.Util.normalizeLanguageCode(format.language);
        ArrayList<JSONObject> candidates = new ArrayList<>();
        for (int i = 0; i < streams.length(); i++) {
            JSONObject stream = streams.optJSONObject(i);
            if (stream == null || !wanted.equalsIgnoreCase(stream.optString("Type"))) continue;
            int index = stream.optInt("Index", -1);
            if (index < 0) continue;
            String sid = stream.optString("Id", "");
            if (!id.isEmpty() && (id.equals(String.valueOf(index)) || id.equals("jellyfin-" + index) || id.equals(sid))) return index;
            String sl = stream.optString("Language", "");
            if (language.isEmpty() || (!sl.isEmpty()
                    && androidx.media3.common.util.Util.normalizeLanguageCode(sl).equals(language))) candidates.add(stream);
        }
        if (candidates.size() == 1) return candidates.get(0).optInt("Index", -1);
        if (candidates.isEmpty()) return -1;
        String label = normalized(format.label);
        if (!label.isEmpty()) {
            ArrayList<JSONObject> byLabel = new ArrayList<>();
            for (JSONObject s : candidates) {
                String display = normalized(s.optString("DisplayTitle", ""));
                String title = normalized(s.optString("Title", ""));
                if (label.equals(display) || label.equals(title)) byLabel.add(s);
            }
            if (byLabel.size() == 1) return byLabel.get(0).optInt("Index", -1);
            if (!byLabel.isEmpty()) candidates = byLabel;
        }
        if (type == C.TRACK_TYPE_AUDIO && format.channelCount > 0) {
            ArrayList<JSONObject> byChannels = new ArrayList<>();
            for (JSONObject s : candidates) if (s.optInt("Channels", -1) == format.channelCount) byChannels.add(s);
            if (byChannels.size() == 1) return byChannels.get(0).optInt("Index", -1);
            if (!byChannels.isEmpty()) candidates = byChannels;
        }
        if (type == C.TRACK_TYPE_AUDIO && format.bitrate > 0) {
            ArrayList<JSONObject> byBitrate = new ArrayList<>();
            for (JSONObject s : candidates) {
                int bitrate = s.optInt("BitRate", -1);
                if (bitrate > 0 && Math.abs((long) bitrate - format.bitrate) <= Math.max(16000L, format.bitrate / 10L)) byBitrate.add(s);
            }
            if (byBitrate.size() == 1) return byBitrate.get(0).optInt("Index", -1);
            if (!byBitrate.isEmpty()) candidates = byBitrate;
        }
        if (format.sampleMimeType != null) {
            String mime = normalized(format.sampleMimeType);
            ArrayList<JSONObject> byCodec = new ArrayList<>();
            for (JSONObject s : candidates) {
                String codec = normalized(s.optString("Codec", ""));
                if (!codec.isEmpty() && mime.contains(codec)) byCodec.add(s);
            }
            if (byCodec.size() == 1) return byCodec.get(0).optInt("Index", -1);
        }
        return -1; // ambiguous duplicate-language tracks are never guessed
    }

    private void syncTrackIndexes() {
        if (player == null) return;
        int audio = -1, subtitle = -1;
        boolean hasAudio = false, hasSubtitle = false;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            int type = group.getType();
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSelected(i)) continue;
                int mapped = jellyfinIndexForFormat(type, group.getTrackFormat(i));
                if (type == C.TRACK_TYPE_AUDIO && !hasAudio) { hasAudio = true; audio = mapped >= 0 ? mapped : -2; }
                if (type == C.TRACK_TYPE_TEXT && !hasSubtitle) { hasSubtitle = true; subtitle = mapped >= 0 ? mapped : -2; }
            }
        }
        audioStreamIndex = hasAudio ? audio : -1;
        subtitleStreamIndex = hasSubtitle ? subtitle : -1;
    }

    private void reportSession(String event) {
        if (stopped || server == null || token == null || itemId == null) return;
        if ("Playing".equals(event)) {
            if (started || startPending) return;
            startPending = true;
        }
        if ("Progress".equals(event) && !started && !startPending) return;
        if ("Stopped".equals(event)) stopped = true;
        final long position = player == null ? 0 : Math.max(0, player.getCurrentPosition()) * 10000L;
        final long duration = player == null || player.getDuration() == C.TIME_UNSET ? 0 : Math.max(0, player.getDuration()) * 10000L;
        final boolean paused = player == null || !player.getPlayWhenReady();
        final int audioIndex = audioStreamIndex, subtitleIndex = subtitleStreamIndex;
        reports.execute(() -> {
            HttpURLConnection connection = null;
            try {
                if (!"Playing".equals(event) && !started) return;
                String endpoint = "Playing".equals(event) ? "/Sessions/Playing"
                    : "Stopped".equals(event) ? "/Sessions/Playing/Stopped" : "/Sessions/Playing/Progress";
                JSONObject body = new JSONObject().put("ItemId", itemId).put("PositionTicks", position)
                    .put("PlayMethod", playMethod == null || playMethod.isEmpty() ? "DirectPlay" : playMethod)
                    .put("IsPaused", paused).put("IsMuted", false).put("CanSeek", true);
                if (audioIndex >= 0) body.put("AudioStreamIndex", audioIndex);
                else if (audioIndex == -1) body.put("AudioStreamIndex", JSONObject.NULL);
                if (subtitleIndex >= 0) body.put("SubtitleStreamIndex", subtitleIndex);
                else if (subtitleIndex == -1) body.put("SubtitleStreamIndex", JSONObject.NULL);
                if ("Playing".equals(event)) body.put("RepeatMode", "RepeatNone").put("PlaybackOrder", "Default");
                if ("Stopped".equals(event)) body.put("Failed", false);
                if (mediaSourceId != null && !mediaSourceId.isEmpty()) body.put("MediaSourceId", mediaSourceId);
                if (playSessionId != null && !playSessionId.isEmpty()) body.put("PlaySessionId", playSessionId);
                if (duration > 0) body.put("RunTimeTicks", duration);
                URL endpointUrl = new URL(server + endpoint);
                JellyfinNetworkPolicy.validate(this, endpointUrl);
                connection = JellyfinNetworkPolicy.openConnection(this, endpointUrl);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(7000);
                connection.setReadTimeout(7000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("X-Emby-Token", token);
                connection.setRequestProperty("Authorization", "MediaBrowser Client=\"JellyLokal\", Device=\"Android\", DeviceId=\"JellyLokal-Android\", Version=\"0.1\", Token=\"" + token + "\"");
                try (java.io.OutputStream out = connection.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int response = connection.getResponseCode();
                if (response >= 200 && response < 300 && "Playing".equals(event)) {
                    started = true;
                    startPending = false;
                } else if ("Playing".equals(event)) {
                    startPending = false;
                }
            } catch (Exception error) {
                if ("Playing".equals(event)) startPending = false;
                android.util.Log.w("JellyLokal", "Session report failed: " + error.getClass().getSimpleName());
            } finally {
                if (connection != null) connection.disconnect();
                if ("Stopped".equals(event)) reports.shutdown();
            }
        });
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    @Override protected void onStop() {
        if (holdingDirection != 0) endHoldPlayback();
        if (player != null && started && !stopped) reportSession("Progress");
        super.onStop();
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(progressTick);
        main.removeCallbacks(miniSeekTick);
        main.removeCallbacks(hudTimelineTick);
        main.removeCallbacks(autoHidePlayerTabs);
        main.removeCallbacks(holdReverseTick);
        if (started || startPending) reportSession("Stopped");
        else reports.shutdown();
        if (player != null) player.clearVideoSurface();
        if (player != null) { player.release(); player = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }
}
