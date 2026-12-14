package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import java.io.File;

/** One reusable hardware decoder surface. The parent projects it onto each matching panel. */
final class CylinderVideo extends TextureView implements TextureView.SurfaceTextureListener {
    private final PrivateStore vault;
    private MediaPlayer player;
    private VideoSource source;
    private File file;
    private boolean showing;

    CylinderVideo(Context context, PrivateStore vault) {
        super(context);
        this.vault = vault;
        setSurfaceTextureListener(this);
        setOpaque(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    File file() { return file; }
    boolean showing() { return showing; }

    void bind(File next) {
        if (java.util.Objects.equals(next,file)) return;
        release();
        file = next;
        if (file != null && isAvailable()) start(getSurfaceTexture());
    }

    private void start(SurfaceTexture texture) {
        MediaPlayer next = new MediaPlayer();
        player = next;
        Surface output = new Surface(texture);
        try {
            next.setSurface(output);
            if (vault == null) next.setDataSource(new File(file,"video.mp4").getPath());
            else {
                source = vault.video(file);
                next.setDataSource(source);
            }
            next.setVolume(0f,0f);
            next.setLooping(true);
            next.setOnPreparedListener(p -> {
                if (player != p) return;
                try { p.start(); } catch (RuntimeException e) { release(); }
            });
            next.setOnInfoListener((p,what,extra) -> {
                if (player == p && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    showing = true;
                    redraw();
                }
                return false;
            });
            next.setOnErrorListener((p,what,extra) -> {
                if (player == p) release();
                return true;
            });
            next.prepareAsync();
        } catch (Exception e) {
            release(); // Keep the poster if this device cannot decode another stream.
        } finally { output.release(); }
    }

    private void redraw() {
        if (getParent() instanceof android.view.View parent) parent.postInvalidateOnAnimation();
    }

    private void release() {
        showing = false;
        if (player != null) player.release();
        player = null;
        try { if (source!=null) source.close(); } catch (java.io.IOException ignored) {}
        source = null;
        redraw();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h) {
        if (file != null) start(t);
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { release(); return true; }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) {}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {}
}
