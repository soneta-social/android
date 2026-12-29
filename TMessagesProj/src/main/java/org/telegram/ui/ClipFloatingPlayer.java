package org.telegram.ui;

import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.view.TextureView;
import android.view.View;

import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.Components.VideoPlayer;
import org.telegram.utils.pip.PipContent;
import org.telegram.utils.pip.PipCoordinator;
import org.telegram.utils.pip.PipSession;
import org.telegram.utils.pip.PipTextureView;

// The floating host owns a separate texture. Recycling a page cannot detach
// its surface or release the stream while the user browses Chats.
final class ClipFloatingPlayer implements PipContent, VideoPlayer.VideoPlayerDelegate {
    private final MainTabsActivity main;
    private final MessageObject message;
    private final VideoPlayer player;
    private final int reference;
    private final PipSession session;
    private final TextureView texture;

    ClipFloatingPlayer(MainTabsActivity main, MessageObject message, VideoPlayer player, int reference) {
        this.main = main;
        this.message = message;
        this.player = player;
        this.reference = reference;
        texture = new TextureView(main.getParentActivity());
        session = PipCoordinator.getInstance().register(this);
        player.setDelegate(this);
        session.startFloating(main.getParentActivity(), null, true);
        player.setTextureView(texture);
        player.play();
    }

    void close() { session.dismiss(); }
    @Override public View getFloatingView() { return texture; }
    @Override public boolean isOverlayAllowed() { return false; }
    @Override public int getContentWidth() { return MessageObject.getVideoWidth(message.getDocument()); }
    @Override public int getContentHeight() { return MessageObject.getVideoHeight(message.getDocument()); }
    @Override public boolean isPlaying() { return player.isPlaying(); }
    @Override public boolean isCompleted() { return false; }
    @Override public void play() { player.play(); }
    @Override public void pause() { player.pause(); }
    @Override public long getDuration() { return player.getDuration(); }
    @Override public long getCurrentPosition() { return player.getCurrentPosition(); }
    @Override public float getBufferedProgress() { return player.getBufferedPercentage() / 100f; }
    @Override public void seekTo(long ms) { player.seekTo(ms); }
    @Override public boolean needsPipOutsideApp() { return false; }
    @Override public boolean isPrimaryVisible() { return false; }
    @Override public void getPrimaryVideoRect(Rect out) { out.setEmpty(); }
    @Override public void releasePrimary(PipTextureView target) {}
    @Override public void restorePrimary(SurfaceTexture surface) {}
    @Override public void onExpandRequested() { main.showClipsOrChats(true); }
    @Override public void onDismissed() {
        player.releasePlayer(false);
        if (reference >= 0) FileLoader.getInstance(message.currentAccount).releaseFileReference(reference);
    }
    @Override public void onStateChanged(boolean playing, int state) { session.invalidate(); }
    @Override public void onError(VideoPlayer source, Exception error) { close(); }
    @Override public void onRenderedFirstFrame() {}
    @Override public void onVideoSizeChanged(int w, int h, int rotation, float ratio) {}
}
