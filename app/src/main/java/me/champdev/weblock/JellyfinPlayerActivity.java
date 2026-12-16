package me.champdev.weblock;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import java.io.IOException;

/** Dedicated Jellyfin playback surface. StreamHub's shared player is not imported. */
public final class JellyfinPlayerActivity extends Activity {
    private ExoPlayer player;
    private PlayerView view;
    private long resumeMs;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String server = getIntent().getStringExtra("jellyfinServer");
        String token = getIntent().getStringExtra("jellyfinToken");
        String url = getIntent().getStringExtra("jellyfinUrl");
        resumeMs = Math.max(0, getIntent().getLongExtra("jellyfinResumeMs", 0));
        if (server == null || token == null || url == null) {
            finish();
            return;
        }
        view = new PlayerView(this);
        view.setUseController(true);
        setContentView(view);
        try {
            JellyfinNetworkPolicy.validateMedia(this, server, url);
            JellyfinHttpDataSource.Factory data = new JellyfinHttpDataSource.Factory(this, server, token);
            player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(data))
                .build();
            view.setPlayer(player);
            player.setMediaItem(MediaItem.fromUri(url));
            player.prepare();
            player.seekTo(resumeMs);
            player.play();
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "Jellyfin playback blocked: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override protected void onStop() {
        if (player != null) {
            resumeMs = Math.max(0, player.getCurrentPosition());
            player.pause();
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (view != null) view.setPlayer(null);
        if (player != null) { player.release(); player = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }
}
