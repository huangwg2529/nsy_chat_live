package local.replive.replay;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.widget.MediaController;

final class ReplayVideoView extends TextureView implements TextureView.SurfaceTextureListener, MediaController.MediaPlayerControl {
    private MediaPlayer player;
    private Surface surface;
    private String path;
    private boolean prepared, playWhenReady;
    private int position, videoWidth, videoHeight;
    private MediaController controls;
    private MediaPlayer.OnPreparedListener onPrepared;
    private MediaPlayer.OnErrorListener onError;

    ReplayVideoView(Context context) { super(context); setSurfaceTextureListener(this); }
    void setVideoPath(String value) { path = value; position = 0; releasePlayer(); open(); }
    void setOnPreparedListener(MediaPlayer.OnPreparedListener listener) { onPrepared = listener; }
    void setOnErrorListener(MediaPlayer.OnErrorListener listener) { onError = listener; }
    void setMediaController(MediaController controller) { controls = controller; controls.setMediaPlayer(this); }
    private void open() {
        if (surface == null || path == null || player != null) return;
        try {
            player = new MediaPlayer(); player.setSurface(surface); player.setDataSource(path);
            player.setOnVideoSizeChangedListener((p, width, height) -> { videoWidth = width; videoHeight = height; fit(); });
            player.setOnPreparedListener(p -> {
                prepared = true; videoWidth = p.getVideoWidth(); videoHeight = p.getVideoHeight(); fit();
                if (position > 0) p.seekTo(position);
                if (onPrepared != null) onPrepared.onPrepared(p);
                if (playWhenReady) p.start();
            });
            player.setOnErrorListener((p, what, extra) -> { prepared = false; return onError == null || onError.onError(p, what, extra); });
            player.prepareAsync();
        } catch (Exception e) { MediaPlayer failed = player; releasePlayer(); if (onError != null) onError.onError(failed, MediaPlayer.MEDIA_ERROR_UNKNOWN, 0); }
    }
    private void fit() {
        if (videoWidth < 1 || videoHeight < 1 || getWidth() < 1 || getHeight() < 1) return;
        float scale = Math.min((float)getWidth() / videoWidth, (float)getHeight() / videoHeight);
        float width = videoWidth * scale, height = videoHeight * scale;
        Matrix matrix = new Matrix(); matrix.setScale(width / getWidth(), height / getHeight()); matrix.postTranslate((getWidth() - width) / 2, (getHeight() - height) / 2); setTransform(matrix);
    }
    private void releasePlayer() { prepared = false; if (controls != null) controls.hide(); if (player != null) { player.setOnPreparedListener(null); player.setOnErrorListener(null); player.release(); player = null; } }
    void stopPlayback() { playWhenReady = false; releasePlayer(); }
    @Override public void start() { playWhenReady = true; if (prepared && player != null) player.start(); }
    @Override public void pause() { playWhenReady = false; if (prepared && player != null) player.pause(); }
    @Override public int getDuration() { return prepared && player != null ? player.getDuration() : 0; }
    @Override public int getCurrentPosition() { return prepared && player != null ? player.getCurrentPosition() : position; }
    @Override public void seekTo(int value) { position = value; if (prepared && player != null) player.seekTo(value); }
    @Override public boolean isPlaying() { return prepared && player != null && player.isPlaying(); }
    @Override public int getBufferPercentage() { return prepared ? 100 : 0; }
    @Override public boolean canPause() { return true; }
    @Override public boolean canSeekBackward() { return true; }
    @Override public boolean canSeekForward() { return true; }
    @Override public int getAudioSessionId() { return player == null ? 0 : player.getAudioSessionId(); }
    @Override public boolean onTouchEvent(MotionEvent event) { if (event.getActionMasked() == MotionEvent.ACTION_UP && controls != null) { if (controls.isShowing()) controls.hide(); else controls.show(); performClick(); } return true; }
    @Override public boolean performClick() { super.performClick(); return true; }
    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) { super.onSizeChanged(w, h, oldw, oldh); fit(); }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) { surface = new Surface(texture); open(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { fit(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) { position = getCurrentPosition(); releasePlayer(); if (surface != null) { surface.release(); surface = null; } return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) { }
}
