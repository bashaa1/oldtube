package com.oldtube.app;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

public class PlayerActivity extends Activity {

    private static final int MAX_FAILOVERS = 3;

    private VideoView video;
    private TextView status;
    private LocalProxy proxy;
    private String videoId;
    private String localUrl;
    private int failovers;
    private volatile boolean dead;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);

        Net.init(getApplicationContext());

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        video = new VideoView(this);
        root.addView(video, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setPadding(40, 40, 40, 40);
        status.setText("Loading...");
        root.addView(status, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        setContentView(root);

        MediaController mc = new MediaController(this);
        mc.setAnchorView(video);
        video.setMediaController(mc);

        video.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer mp) {
                status.setVisibility(View.GONE);
                video.start();
            }
        });
        video.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mp, int what, int extra) {
                if (failovers < MAX_FAILOVERS && !dead) {
                    failovers++;
                    status.setVisibility(View.VISIBLE);
                    status.setText("Playback failed, trying another server (" + failovers + "/"
                            + MAX_FAILOVERS + ")...");
                    load(true);
                } else {
                    status.setVisibility(View.VISIBLE);
                    status.setText("Cannot play this video (" + what + "," + extra
                            + "). Go back and try another video or server.");
                }
                return true;
            }
        });

        videoId = getIntent().getStringExtra("id");
        load(false);
    }

    /** Finds a stream URL (optionally on a different server than the last one) and starts playing. */
    private void load(final boolean switchServer) {
        final String avoid = switchServer ? Invidious.currentServer() : null;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = Invidious.resolve(videoId, avoid);
                    if (dead) return;
                    if (proxy == null) {
                        proxy = new LocalProxy();
                        proxy.setTarget(url);
                        int port = proxy.start();
                        localUrl = "http://127.0.0.1:" + port + "/video.mp4";
                    } else {
                        proxy.setTarget(url);
                    }
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (dead) return;
                            status.setVisibility(View.VISIBLE);
                            status.setText("Buffering...");
                            video.setVideoURI(Uri.parse(localUrl));
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setVisibility(View.VISIBLE);
                            status.setText("Error: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    @Override
    protected void onDestroy() {
        dead = true;
        try {
            video.stopPlayback();
        } catch (Exception ignored) {
        }
        if (proxy != null) proxy.stop();
        super.onDestroy();
    }
}
