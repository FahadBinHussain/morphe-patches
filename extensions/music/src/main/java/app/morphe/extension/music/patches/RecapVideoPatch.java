/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Download the listening-review (Recap) cards as one MP4 video.
 *
 * Recap has no native activity or video export: it is a detail fragment
 * whose cards are server-driven, and the built-in download/share actions
 * only save a single card image. So this records the screen instead: a
 * floating button on the recap page starts frame capture (PixelCopy of
 * the window every {@link #CAPTURE_INTERVAL_MS} ms, identical frames
 * dropped by hash) while the user swipes through the cards, and tapping
 * it again stitches the captured frames into an H.264 MP4
 * ({@link #FRAME_DURATION_US} per frame) saved to Movies/YTRecap.
 */
@SuppressWarnings("unused")
public class RecapVideoPatch {

    private static final String BUTTON_TAG = "morphe_recap_video_button";
    private static final long CAPTURE_INTERVAL_MS = 700;
    private static final long FRAME_DURATION_US = 2_000_000;
    private static final int MAX_FRAMES = 120;
    private static final int MAX_FRAME_WIDTH = 720;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static WeakReference<Object> fragmentRef = new WeakReference<>(null);
    private static WeakReference<Activity> activityRef = new WeakReference<>(null);
    private static WeakReference<TextView> buttonRef = new WeakReference<>(null);

    private static boolean recording;
    private static boolean saving;
    private static boolean captureInFlight;
    private static final List<File> frames = new ArrayList<>();
    private static long lastFrameHash;
    private static int detachedChecks;

    /**
     * Injection point at the recap check entry. Captures the fragment
     * here because the compiler may overwrite p0 before the return,
     * where the boolean result is read.
     */
    public static void onRecapFragment(Object fragment) {
        if (fragment != null) {
            fragmentRef = new WeakReference<>(fragment);
        }
    }

    /**
     * Injection point at the recap check return. Returns the value
     * unchanged; shows the capture button when it is true, using the
     * fragment captured at entry (if any).
     */
    public static boolean onRecapPage(boolean isRecapPage) {
        return onRecapPage(isRecapPage, null);
    }

    /**
     * Injection point. Returns the value unchanged; shows the capture
     * button when it is true.
     */
    public static boolean onRecapPage(boolean isRecapPage, Object fragment) {
        try {
            if (!isRecapPage || !Settings.DOWNLOAD_RECAP_VIDEO.get()) {
                return isRecapPage;
            }
            if (fragment != null) {
                fragmentRef = new WeakReference<>(fragment);
            }
            detachedChecks = 0;
            // The check can run before the fragment view is attached, so
            // retry a few times; ensureButton dedupes by tag.
            for (long delay : new long[]{0, 500, 1500, 3000}) {
                MAIN.postDelayed(RecapVideoPatch::ensureButton, delay);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRecapPage failure", ex);
        }
        return isRecapPage;
    }

    private static void ensureButton() {
        try {
            if (!Settings.DOWNLOAD_RECAP_VIDEO.get()) {
                removeButton();
                return;
            }
            Activity activity = resolveActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            Window window = activity.getWindow();
            if (window == null || !(window.getDecorView() instanceof ViewGroup)) {
                return;
            }
            ViewGroup decor = (ViewGroup) window.getDecorView();
            View existing = decor.findViewWithTag(BUTTON_TAG);
            if (existing instanceof TextView) {
                buttonRef = new WeakReference<>((TextView) existing);
                activityRef = new WeakReference<>(activity);
                updateButtonText();
                return;
            }

            float density = activity.getResources().getDisplayMetrics().density;
            TextView button = new TextView(activity);
            button.setTag(BUTTON_TAG);
            button.setTextColor(Color.WHITE);
            button.setTextSize(14);
            GradientDrawable background = new GradientDrawable();
            background.setColor(0xCC1F1F1F);
            background.setCornerRadius(24 * density);
            background.setStroke((int) density, 0x66FFFFFF);
            button.setBackground(background);
            int padH = (int) (16 * density);
            int padV = (int) (10 * density);
            button.setPadding(padH, padV, padH, padV);
            button.setElevation(8 * density);
            button.setOnClickListener(v -> toggleRecording());
            button.setOnLongClickListener(v -> {
                if (recording || saving) {
                    return false;
                }
                removeButton();
                Toast.makeText(v.getContext(), "Recap video button hidden - reopen Recap to show it",
                        Toast.LENGTH_SHORT).show();
                return true;
            });

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END);
            params.setMargins((int) (16 * density), 0, (int) (16 * density), (int) (96 * density));
            decor.addView(button, params);
            buttonRef = new WeakReference<>(button);
            activityRef = new WeakReference<>(activity);
            updateButtonText();
            MAIN.postDelayed(RecapVideoPatch::watchFragment, 2000);
        } catch (Exception ex) {
            Logger.printException(() -> "ensureButton failure", ex);
        }
    }

    /**
     * Removes the button once the recap fragment is detached for good.
     * Only isAdded/isDetached are trusted: visibility flips during page
     * transitions and the recap check may not run again on return, so
     * removing on a hidden-but-added fragment could lose the button.
     */
    private static void watchFragment() {
        try {
            TextView button = buttonRef.get();
            if (button == null || button.getParent() == null) {
                return;
            }
            if (recording || saving) {
                MAIN.postDelayed(RecapVideoPatch::watchFragment, 2000);
                return;
            }
            Object fragment = fragmentRef.get();
            Boolean added = fragment == null ? null : callBoolean(fragment, "isAdded");
            Boolean detached = fragment == null ? null : callBoolean(fragment, "isDetached");
            if (Boolean.FALSE.equals(added) || Boolean.TRUE.equals(detached)) {
                if (++detachedChecks >= 2) {
                    removeButton();
                    return;
                }
            } else {
                detachedChecks = 0;
                if (added == null && detached == null) {
                    // No readable fragment state (renamed methods); keep
                    // the button and let long-press hide it.
                    return;
                }
            }
            MAIN.postDelayed(RecapVideoPatch::watchFragment, 2000);
        } catch (Exception ex) {
            Logger.printException(() -> "watchFragment failure", ex);
        }
    }

    private static void removeButton() {
        TextView button = buttonRef.get();
        if (button != null && button.getParent() instanceof ViewGroup) {
            ((ViewGroup) button.getParent()).removeView(button);
        }
        buttonRef = new WeakReference<>(null);
    }

    private static void updateButtonText() {
        TextView button = buttonRef.get();
        if (button == null) {
            return;
        }
        if (saving) {
            button.setText("Saving recap video...");
        } else if (recording) {
            button.setText("Stop recap (" + frames.size() + " cards)");
        } else {
            button.setText("Recap video");
        }
    }

    private static void toggleRecording() {
        try {
            if (saving) {
                return;
            }
            if (recording) {
                stopAndSave();
                return;
            }
            Activity activity = resolveActivity();
            if (activity == null) {
                toast("Recap video failed: no activity");
                return;
            }
            File dir = framesDir(activity);
            File[] old = dir.listFiles();
            if (old != null) {
                for (File file : old) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
            synchronized (frames) {
                frames.clear();
            }
            lastFrameHash = 0;
            recording = true;
            updateButtonText();
            toast("Recording recap - swipe through the cards, then tap Stop recap");
            MAIN.post(RecapVideoPatch::captureLoop);
        } catch (Exception ex) {
            Logger.printException(() -> "toggleRecording failure", ex);
            toast("Recap video failed: " + ex.getMessage());
        }
    }

    private static void captureLoop() {
        if (!recording) {
            return;
        }
        captureOnce();
        MAIN.postDelayed(RecapVideoPatch::captureLoop, CAPTURE_INTERVAL_MS);
    }

    private static void captureOnce() {
        if (captureInFlight) {
            return;
        }
        Activity activity = activityRef.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || activity.getWindow() == null) {
            return;
        }
        Window window = activity.getWindow();
        View decor = window.getDecorView();
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        captureInFlight = true;
        TextView button = buttonRef.get();
        if (button != null) {
            button.setVisibility(View.INVISIBLE);
        }
        // Wait two frames so the hidden button is out of the surface,
        // then copy the window exactly as shown.
        decor.postDelayed(() -> {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            try {
                PixelCopy.request(window, bitmap, result -> {
                    if (button != null) {
                        button.setVisibility(View.VISIBLE);
                    }
                    captureInFlight = false;
                    if (result != PixelCopy.SUCCESS) {
                        bitmap.recycle();
                        if (recording) {
                            recording = false;
                            updateButtonText();
                            toast("Recap capture failed: PixelCopy error " + result
                                    + " - tap Recap video to retry, captured cards are kept");
                        }
                        return;
                    }
                    new Thread(() -> storeFrame(activity, bitmap), "recap-frame").start();
                }, MAIN);
            } catch (Exception ex) {
                if (button != null) {
                    button.setVisibility(View.VISIBLE);
                }
                captureInFlight = false;
                bitmap.recycle();
                Logger.printException(() -> "captureOnce failure", ex);
                toast("Recap capture failed: " + ex.getMessage());
            }
        }, 40);
    }

    private static void storeFrame(Activity activity, Bitmap full) {
        try {
            int width = full.getWidth();
            int height = full.getHeight();
            if (width > MAX_FRAME_WIDTH) {
                height = height * MAX_FRAME_WIDTH / width;
                width = MAX_FRAME_WIDTH;
            }
            width &= ~1;
            height &= ~1;
            Bitmap scaled = (width == full.getWidth() && height == full.getHeight())
                    ? full
                    : Bitmap.createScaledBitmap(full, width, height, true);

            Bitmap thumb = Bitmap.createScaledBitmap(scaled, 32, 32, true);
            int[] pixels = new int[32 * 32];
            thumb.getPixels(pixels, 0, 32, 0, 0, 32, 32);
            thumb.recycle();
            long hash = Arrays.hashCode(pixels);
            if (hash == lastFrameHash) {
                if (scaled != full) {
                    scaled.recycle();
                }
                full.recycle();
                return;
            }
            lastFrameHash = hash;

            File file;
            synchronized (frames) {
                file = new File(framesDir(activity),
                        String.format(Locale.US, "frame_%03d.jpg", frames.size()));
            }
            try (FileOutputStream out = new FileOutputStream(file)) {
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out);
            }
            if (scaled != full) {
                scaled.recycle();
            }
            full.recycle();

            int count;
            synchronized (frames) {
                frames.add(file);
                count = frames.size();
            }
            MAIN.post(RecapVideoPatch::updateButtonText);
            if (count >= MAX_FRAMES && recording) {
                MAIN.post(() -> {
                    toast("Recap video: " + MAX_FRAMES + " card limit reached, saving");
                    stopAndSave();
                });
            }
        } catch (Exception ex) {
            Logger.printException(() -> "storeFrame failure", ex);
            MAIN.post(() -> toast("Recap frame failed: " + ex.getMessage()));
        }
    }

    private static void stopAndSave() {
        recording = false;
        List<File> toEncode;
        synchronized (frames) {
            toEncode = new ArrayList<>(frames);
        }
        if (toEncode.isEmpty()) {
            updateButtonText();
            toast("Recap video: no cards captured - tap Recap video and swipe through the cards");
            return;
        }
        Activity activity = resolveActivity();
        if (activity == null) {
            updateButtonText();
            toast("Recap video failed: no activity to save from");
            return;
        }
        saving = true;
        updateButtonText();
        toast("Saving recap video from " + toEncode.size() + " cards...");
        new Thread(() -> {
            try {
                File mp4 = encodeMp4(activity, toEncode);
                String savedTo = saveToMovies(activity, mp4);
                MAIN.post(() -> {
                    saving = false;
                    synchronized (frames) {
                        frames.clear();
                    }
                    updateButtonText();
                    toast("Recap video saved: " + savedTo);
                });
            } catch (Exception ex) {
                Logger.printException(() -> "stopAndSave failure", ex);
                MAIN.post(() -> {
                    saving = false;
                    updateButtonText();
                    toast("Recap video failed: " + ex.getMessage());
                });
            }
        }, "recap-encode").start();
    }

    private static File framesDir(Activity activity) {
        File dir = new File(activity.getCacheDir(), "recap_frames");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    // region MP4 encoding

    private static File encodeMp4(Activity activity, List<File> frameFiles) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(frameFiles.get(0).getAbsolutePath(), bounds);
        int width = bounds.outWidth & ~1;
        int height = bounds.outHeight & ~1;
        if (width <= 0 || height <= 0) {
            throw new IllegalStateException("captured frame has no size");
        }

        int[] colorFormats = {
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
        };
        MediaFormat format = null;
        String codecName = null;
        int colorFormat = -1;
        for (int candidate : colorFormats) {
            MediaFormat trial = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
            trial.setInteger(MediaFormat.KEY_COLOR_FORMAT, candidate);
            trial.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(1_000_000, width * height * 3));
            trial.setInteger(MediaFormat.KEY_FRAME_RATE, 1);
            trial.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            String name = new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(trial);
            if (name != null) {
                format = trial;
                codecName = name;
                colorFormat = candidate;
                break;
            }
        }
        if (format == null) {
            throw new IllegalStateException("no H.264 encoder for " + width + "x" + height);
        }

        File output = new File(activity.getCacheDir(), "recap_video_tmp.mp4");
        if (output.exists() && !output.delete()) {
            throw new IllegalStateException("cannot clear old recap video temp file");
        }

        MediaCodec codec = MediaCodec.createByCodecName(codecName);
        MediaMuxer muxer = null;
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int trackIndex = -1;
            boolean muxerStarted = false;
            int frameIndex = 0;
            boolean inputDone = false;
            boolean outputDone = false;
            while (!outputDone) {
                if (!inputDone) {
                    int inputIndex = codec.dequeueInputBuffer(10_000);
                    if (inputIndex >= 0) {
                        ByteBuffer input = codec.getInputBuffer(inputIndex);
                        if (frameIndex < frameFiles.size()) {
                            Bitmap bitmap = BitmapFactory.decodeFile(
                                    frameFiles.get(frameIndex).getAbsolutePath());
                            if (bitmap == null) {
                                throw new IllegalStateException(
                                        "cannot decode captured card " + (frameIndex + 1));
                            }
                            byte[] yuv = toYuv420(bitmap, width, height, colorFormat);
                            bitmap.recycle();
                            input.clear();
                            input.put(yuv);
                            codec.queueInputBuffer(inputIndex, 0, yuv.length,
                                    frameIndex * FRAME_DURATION_US, 0);
                            frameIndex++;
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, 0,
                                    frameIndex * FRAME_DURATION_US,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        }
                    }
                }

                int outputIndex = codec.dequeueOutputBuffer(info, 10_000);
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (muxerStarted) {
                        throw new IllegalStateException("encoder format changed twice");
                    }
                    trackIndex = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                } else if (outputIndex >= 0) {
                    ByteBuffer encoded = codec.getOutputBuffer(outputIndex);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        info.size = 0;
                    }
                    if (info.size > 0) {
                        if (!muxerStarted) {
                            throw new IllegalStateException("encoder output before muxer start");
                        }
                        encoded.position(info.offset);
                        encoded.limit(info.offset + info.size);
                        muxer.writeSampleData(trackIndex, encoded, info);
                    }
                    codec.releaseOutputBuffer(outputIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
        } finally {
            try {
                codec.stop();
            } catch (Exception ignored) {
            }
            codec.release();
            if (muxer != null) {
                try {
                    muxer.stop();
                } catch (Exception ignored) {
                }
                muxer.release();
            }
        }
        return output;
    }

    private static byte[] toYuv420(Bitmap bitmap, int width, int height, int colorFormat) {
        Bitmap sized = (bitmap.getWidth() == width && bitmap.getHeight() == height)
                ? bitmap
                : Bitmap.createScaledBitmap(bitmap, width, height, true);
        int[] argb = new int[width * height];
        sized.getPixels(argb, 0, width, 0, 0, width, height);
        if (sized != bitmap) {
            sized.recycle();
        }

        byte[] yuv = new byte[width * height * 3 / 2];
        int yIndex = 0;
        for (int pixel : argb) {
            int r = (pixel >> 16) & 0xFF;
            int g = (pixel >> 8) & 0xFF;
            int b = pixel & 0xFF;
            yuv[yIndex++] = (byte) clamp(((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
        }
        boolean planar = colorFormat
                == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar;
        int uIndex = width * height;
        int vIndex = planar ? uIndex + width * height / 4 : uIndex + 1;
        int chromaStep = planar ? 1 : 2;
        for (int y = 0; y < height; y += 2) {
            for (int x = 0; x < width; x += 2) {
                int pixel = argb[y * width + x];
                int r = (pixel >> 16) & 0xFF;
                int g = (pixel >> 8) & 0xFF;
                int b = pixel & 0xFF;
                yuv[uIndex] = (byte) clamp(((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
                yuv[vIndex] = (byte) clamp(((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
                uIndex += chromaStep;
                vIndex += chromaStep;
            }
        }
        return yuv;
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static String saveToMovies(Activity activity, File mp4) throws Exception {
        String name = "yt-recap-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".mp4";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/YTRecap");
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            Uri uri = activity.getContentResolver().insert(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                throw new IllegalStateException("MediaStore refused the video");
            }
            try (InputStream in = new FileInputStream(mp4);
                 OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                if (out == null) {
                    throw new IllegalStateException("cannot open MediaStore video for writing");
                }
                copy(in, out);
            }
            values.clear();
            values.put(MediaStore.Video.Media.IS_PENDING, 0);
            activity.getContentResolver().update(uri, values, null, null);
            return "Movies/YTRecap/" + name;
        }

        File dir = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "YTRecap");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("cannot create " + dir.getAbsolutePath());
        }
        File destination = new File(dir, name);
        try (InputStream in = new FileInputStream(mp4);
             OutputStream out = new FileOutputStream(destination)) {
            copy(in, out);
        }
        MediaScannerConnection.scanFile(activity,
                new String[]{destination.getAbsolutePath()}, new String[]{"video/mp4"}, null);
        return destination.getAbsolutePath();
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
    }

    // endregion

    private static Activity resolveActivity() {
        Object fragment = fragmentRef.get();
        if (fragment != null) {
            for (String methodName : new String[]{"getActivity", "getContext"}) {
                try {
                    Method method = findNoArgMethod(fragment.getClass(), methodName);
                    if (method == null) {
                        continue;
                    }
                    method.setAccessible(true);
                    Object result = method.invoke(fragment);
                    Activity activity = unwrapActivity(result);
                    if (activity != null) {
                        return activity;
                    }
                } catch (Exception ignored) {
                    // Renamed or not attached yet; try the next route.
                }
            }
        }
        Activity current = Utils.getActivity();
        if (current != null) {
            return current;
        }
        return activityRef.get();
    }

    private static Activity unwrapActivity(Object value) {
        if (value instanceof Activity) {
            return (Activity) value;
        }
        if (value instanceof ContextWrapper) {
            return unwrapActivity(((ContextWrapper) value).getBaseContext());
        }
        return null;
    }

    private static Boolean callBoolean(Object target, String methodName) {
        try {
            Method method = findNoArgMethod(target.getClass(), methodName);
            if (method == null || method.getReturnType() != boolean.class) {
                return null;
            }
            method.setAccessible(true);
            return (Boolean) method.invoke(target);
        } catch (Exception ex) {
            return null;
        }
    }

    private static Method findNoArgMethod(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredMethod(name);
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    private static void toast(String message) {
        Activity activity = activityRef.get();
        Context context = activity != null ? activity : Utils.getActivity();
        if (context == null) {
            Logger.printDebug(() -> message);
            return;
        }
        MAIN.post(() -> Toast.makeText(context, message, Toast.LENGTH_LONG).show());
    }
}
