package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.messenger.camera.CameraView;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.BasePermissionsActivity;

import java.util.Locale;

/** Gesture host for Telegram's voice recorder and round camera in the pinned profile editor. */
final class ProfileWallRecorder implements InstantCameraViewBase.Delegate, NotificationCenter.NotificationCenterDelegate {
    private final BaseFragment profile;
    private final ProfileWallAdapter adapter;
    private final Theme.ResourcesProvider colors;
    private final ImageView button;
    private final TextView status;
    private final int guid = ConnectionsManager.generateClassGuid();
    private final Runnable start = this::startRecording;
    private final Runnable tick = this::updateTime;
    private InstantCameraViewBase camera;
    private boolean video, pending, recording, cameraRecording;
    private float downX;
    private long started;

    ProfileWallRecorder(BaseFragment profile, ProfileWallAdapter adapter, Theme.ResourcesProvider colors, ImageView button, TextView status) {
        this.profile = profile;
        this.adapter = adapter;
        this.colors = colors;
        this.button = button;
        this.status = status;
        button.setOnClickListener(v -> {
            if (adapter.canRecord(!video)) video = !video;
            updateButton();
        });
        button.setOnTouchListener(this::touch);
        NotificationCenter center = NotificationCenter.getInstance(profile.getCurrentAccount());
        center.addWeakObserver(this, NotificationCenter.recordStartError);
        center.addWeakObserver(this, NotificationCenter.recordStopped);
        center.addWeakObserver(this, NotificationCenter.recordStarted);
    }

    void updateButton() {
        if (recording) return;
        if (!adapter.canRecord(video)) video = !video;
        button.setImageResource(video ? R.drawable.input_video : R.drawable.input_mic);
        button.setContentDescription(getString(video ? R.string.AccDescrVideoMessage : R.string.AccDescrVoiceMessage));
    }

    private boolean touch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!adapter.canRecord(video) || recording) return false;
                pending = true;
                downX = event.getRawX();
                view.setPressed(true);
                view.getParent().requestDisallowInterceptTouchEvent(true);
                view.postDelayed(start, 180);
                break;
            case MotionEvent.ACTION_MOVE:
                if (downX - event.getRawX() > dp(72)) cancel();
                break;
            case MotionEvent.ACTION_UP:
                boolean tap = pending;
                finish(true);
                if (tap) view.performClick();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                cancel();
                break;
        }
        return true;
    }

    private void startRecording() {
        if (!pending) return;
        pending = false;
        Activity activity = getParentActivity();
        if (activity == null || !button.isShown() || !adapter.canRecord(video)
                || VoIPService.isAnyKindOfCallActive() || MediaController.getInstance().isRecordingAudio() || profile.getCurrentAccount() != UserConfig.selectedAccount) {
            cancel();
            return;
        }
        boolean mic = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (!mic || video && activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cancel();
            activity.requestPermissions(video ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA}
                    : new String[]{Manifest.permission.RECORD_AUDIO}, video ? BasePermissionsActivity.REQUEST_CODE_VIDEO_MESSAGE : 3);
            return;
        }
        if (video && (!CameraView.isCameraAllowed() || !(getFragmentView() instanceof ViewGroup)
                || camera != null && camera.getVisibility() == View.VISIBLE)) {
            cancel();
            return;
        }
        adapter.composer.hideKeyboard();
        // Telegram's recorder sends a voice message itself as the button is released: the group is joined now,
        // so the message has somewhere to go by then.
        if (!video) adapter.whenMember(() -> {});
        recording = true;
        started = SystemClock.elapsedRealtime();
        adapter.composer.setRecording(true);
        updateTime();
        if (video) {
            if (camera == null) {
                camera = InstantCameraViewBase.create(button.getContext(), this, colors, false);
                ((ViewGroup) getFragmentView()).addView(camera, LayoutHelper.createFrame(-1, -1, Gravity.TOP));
            }
            cameraRecording = false;
            camera.showCamera(false);
        } else {
            MediaController.getInstance().startRecording(profile.getCurrentAccount(), getDialogId(), null, null, null, guid, true, null, 0, null);
        }
    }

    private void updateTime() {
        if (!recording) return;
        long seconds = (SystemClock.elapsedRealtime() - started) / 1000;
        status.setText(String.format(Locale.US, "●  %d:%02d    ‹  %s", seconds / 60, seconds % 60, getString(R.string.SlideToCancel2)));
        button.postDelayed(tick, 250);
    }

    boolean isActive() {
        return pending || recording;
    }

    void cancel() {
        finish(false);
    }

    private void finish(boolean send) {
        pending = false;
        button.removeCallbacks(start);
        button.setPressed(false);
        if (!recording) return;
        resetRecording();
        send &= adapter.canRecord(video);
        if (video) {
            // Before the camera records, a send would be ignored and leave the circle on screen.
            if (send && cameraRecording) camera.send(1, true, 0, 0, 0, 0, 0);
            else cancelCamera(send);
        } else {
            MediaController.getInstance().stopRecording(send ? 1 : 0, true, 0, false, 0);
        }
    }

    private void cancelCamera(boolean released) {
        InstantCameraViewBase view = camera;
        view.cancel(!released);
        // A camera that has not started its session cannot cancel it: close the view directly.
        AndroidUtilities.runOnUIThread(() -> {
            if (camera == view && !recording && view.getVisibility() == View.VISIBLE) closeCamera();
        }, 400);
    }

    /** Telegram's chat closes the circle after the send: the wall has no message transition to do it. */
    private void closeCamera() {
        InstantCameraViewBase view = camera;
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        InstantCameraViewBase.InstantViewCameraContainer container = view.getCameraContainer();
        AnimatorSet animators = new AnimatorSet();
        animators.playTogether(
                ObjectAnimator.ofFloat(container, View.SCALE_X, 0.5f),
                ObjectAnimator.ofFloat(container, View.SCALE_Y, 0.5f),
                ObjectAnimator.ofFloat(container, View.ALPHA, 0f),
                ObjectAnimator.ofFloat(view.getButtonsLayout(), View.ALPHA, 0f),
                ObjectAnimator.ofInt(view.getPaint(), AnimationProperties.PAINT_ALPHA, 0),
                ObjectAnimator.ofFloat(view.getMuteImageView(), View.ALPHA, 0f));
        animators.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (camera != view || recording) return;
                view.hideCamera(true);
                view.setVisibility(View.INVISIBLE);
            }
        });
        animators.start();
    }

    private void resetRecording() {
        recording = false;
        button.setPressed(false);
        button.removeCallbacks(tick);
        adapter.composer.setRecording(false);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (!recording || (int) args[0] != guid) return;
        if (id == NotificationCenter.recordStarted) {
            started = SystemClock.elapsedRealtime();
            if (video) cameraRecording = true;
        } else {
            resetRecording();
        }
    }

    void dispose() {
        cancel();
        NotificationCenter center = NotificationCenter.getInstance(profile.getCurrentAccount());
        center.removeObserver(this, NotificationCenter.recordStartError);
        center.removeObserver(this, NotificationCenter.recordStopped);
        center.removeObserver(this, NotificationCenter.recordStarted);
        if (camera != null) {
            camera.destroy(true);
            AndroidUtilities.removeFromParent(camera);
            camera = null;
        }
    }

    @Override public Activity getParentActivity() { return profile.getParentActivity(); }
    @Override public View getFragmentView() { return profile.getFragmentView(); }
    @Override public int getClassGuid() { return guid; }
    @Override public long getDialogId() { return -adapter.chatId; }

    @Override
    public void sendMedia(MediaController.PhotoEntry entry, VideoEditedInfo info, boolean notify, int date, int repeat, boolean asFile, long stars) {
        AndroidUtilities.runOnUIThread(this::closeCamera);
        if (entry == null || info == null || !info.roundVideo || !adapter.canRecord(true)) return;
        adapter.whenMember(() -> SendMessagesHelper.prepareSendingVideo(profile.getAccountInstance(), entry.path, info, null, null, getDialogId(),
                null, null, null, null, entry.entities, entry.ttl, null, notify, date, repeat, false, false, null, null, entry.effectId, stars));
    }
}
