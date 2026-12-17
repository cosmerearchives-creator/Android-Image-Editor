package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.*;
import android.widget.*;
import java.io.File;

final class ClipPlayer extends FrameLayout implements TextureView.SurfaceTextureListener {
    private final TextureView screen;
    private final Button play;
    private final SeekBar progress;
    private final PrivateStore vault;
    private final File entry;
    private MediaPlayer player;
    private VideoSource source;
    private Surface surface;
    private boolean ready;
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!ready) return;
            if (!progress.isPressed()) progress.setProgress(player.getCurrentPosition());
            postDelayed(this,250);
        }
    };

    ClipPlayer(Context context, File entry, PrivateStore vault) {
        super(context);
        this.entry = entry;
        this.vault = vault;
        screen = new TextureView(context);
        screen.setSurfaceTextureListener(this);
        addView(screen,new LayoutParams(-1,-1,Gravity.CENTER));
        LinearLayout controls = new LinearLayout(context);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setBackgroundColor(0xaa10131b);
        play = new Button(context);
        play.setText("Loading");
        play.setOnClickListener(v -> {
            if (!ready) return;
            if (player.isPlaying()) {
                player.pause();
                play.setText("Play");
            } else {
                player.start();
                play.setText("Pause");
            }
        });
        controls.addView(play);
        progress = new SeekBar(context);
        progress.setOnTouchListener((view,event) -> {
            if (event.getActionMasked()==MotionEvent.ACTION_DOWN)
                view.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        progress.setContentDescription("Video position");
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser) {}
            public void onStopTrackingTouch(SeekBar bar) {
                if (ready) player.seekTo(bar.getProgress(),MediaPlayer.SEEK_CLOSEST);
            }
        });
        controls.addView(progress,new LinearLayout.LayoutParams(0,-2,1));
        addView(controls,new LayoutParams(-1,-2,Gravity.BOTTOM));
    }

    private void fit() {
        if (!ready || getWidth()==0 || getHeight()==0) return;
        int w=player.getVideoWidth(), h=player.getVideoHeight();
        if (w<=0 || h<=0) return;
        float scale=Math.min((float)getWidth()/w,(float)getHeight()/h);
        screen.setLayoutParams(new LayoutParams(Math.round(w*scale),Math.round(h*scale),Gravity.CENTER));
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) { fit(); }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int w,int h) {
        surface = new Surface(texture);
        player = new MediaPlayer();
        try {
            player.setSurface(surface);
            if (vault == null) player.setDataSource(new File(entry,"video.mp4").getPath());
            else {
                source = vault.video(entry);
                player.setDataSource(source);
            }
            player.setOnPreparedListener(p -> {
                if (p!=player) return;
                ready = true;
                fit();
                progress.setMax(p.getDuration());
                play.setText("Pause");
                p.start();
                post(tick);
            });
            player.setOnVideoSizeChangedListener((p,width,height) -> fit());
            player.setOnCompletionListener(p -> play.setText("Replay"));
            player.setOnErrorListener((p,what,extra) -> { failed(); return true; });
            player.prepareAsync();
        } catch (Exception e) { failed(); }
    }

    private void failed() {
        release();
        play.setText("Cannot play video");
    }

    private void release() {
        ready = false;
        removeCallbacks(tick);
        if (player!=null) player.release();
        player = null;
        if (surface!=null) surface.release();
        surface = null;
        try { if (source!=null) source.close(); } catch (java.io.IOException ignored) {}
        source = null;
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { release(); return true; }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) {}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {}
    @Override protected void onDetachedFromWindow() { release(); super.onDetachedFromWindow(); }
}
