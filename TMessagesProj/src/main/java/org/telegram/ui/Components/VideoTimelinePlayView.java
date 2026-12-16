/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.os.AsyncTask;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;

import java.io.File;
import java.util.ArrayList;

public class VideoTimelinePlayView extends View {

    private long videoLength;
    private int videoWidth, videoHeight;
    private float progressLeft;
    private float progressRight = 1;
    private float progressPreview;
    private boolean pressedLeft;
    private boolean pressedRight;
    private boolean pressedPlay;
    private float playProgress = 0.5f;
    private float pressDx;
    private boolean isLivePhoto;
    private ParcelFileDescriptor fd;
    private MediaMetadataRetriever mediaMetadataRetriever;
    private VideoTimelineViewDelegate delegate;
    private ArrayList<BitmapFrame> frames = new ArrayList<>();
    private AsyncTask<Integer, Integer, Bitmap> currentTask;
    private static final Object sync = new Object();
    private long frameTimeOffset;
    private int frameWidth;
    private int frameHeight;
    private int framesToLoad;
    private float maxProgressDiff = 1.0f;
    private float minProgressDiff = 0.0f;
    private RectF rect3 = new RectF();
    private Drawable drawableLeft;
    private Drawable drawableRight;
    private int lastWidth;
    private int currentMode = MODE_VIDEO;

    Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private ArrayList<android.graphics.Rect> exclusionRects = new ArrayList<>();
    private android.graphics.Rect exclustionRect = new Rect();

    public final static int MODE_VIDEO = 0;
    public final static int MODE_AVATAR = 1;

    public interface VideoTimelineViewDelegate {
        void onLeftProgressChanged(float progress);
        void onRightProgressChanged(float progress);
        void onPlayProgressChanged(float progress);
        void didStartDragging(int type);
        void didStopDragging(int type);
        default void onCutsChanged() {}
    }

    public static int TYPE_LEFT = 0;
    public static int TYPE_RIGHT = 1;
    public static int TYPE_PROGRESS = 2;

    private final Paint whitePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint yellowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Parts cut out of the middle of the video, as sorted, non-overlapping [start, end] pairs in 0..1
    private final ArrayList<float[]> cuts = new ArrayList<>();
    private int pressedCut = -1;
    private boolean pressedCutEnd;
    private final java.util.Set<float[]> confirmedCuts = new java.util.HashSet<>();
    private final Paint confirmedFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint confirmedBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutStripePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final long DEFAULT_CUT_LENGTH_MS = 2000;
    private static final long MIN_CUT_LENGTH_MS = 200;

    public VideoTimelinePlayView(Context context) {
        super(context);
        whitePaint.setColor(0xffffffff);
        yellowPaint.setColor(0xffffff00);
        shadowPaint.setColor(0x26000000);
        dimPaint.setColor(0x4d000000);
        cutPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        handlePaint.setColor(0xff000000);
        confirmedFill.setColor(0x8cffffff);
        confirmedBorder.setColor(0xff384a5d);
        confirmedBorder.setStyle(Paint.Style.STROKE);
        confirmedBorder.setStrokeWidth(dpf2(1.35f));
        confirmedBorder.setPathEffect(new android.graphics.DashPathEffect(new float[]{dp(3), dp(3)}, 0));
        cutFillPaint.setColor(0x42dc001f);
        cutEdgePaint.setColor(0xffe00033);
        cutStripePaint.setColor(0xffffffff);
        cutStripePaint.setStrokeWidth(dpf2(1.5f));
        exclusionRects.add(exclustionRect);
    }

    public float getProgress() {
        return playProgress;
    }

    public float getLeftProgress() {
        return progressLeft;
    }

    public float getRightProgress() {
        return progressRight;
    }

    public float getProgressOf(int type) {
        if (type == TYPE_LEFT) {
            return getLeftProgress();
        } else if (type == TYPE_PROGRESS) {
            return getProgress();
        } else if (type == TYPE_RIGHT) {
            return getRightProgress();
        }
        return 0;
    }

    public void setMinProgressDiff(float value) {
        minProgressDiff = value;
    }

    public void setMode(int mode) {
        if (currentMode == mode) {
            return;
        }
        currentMode = mode;
        invalidate();
    }

    public void setMaxProgressDiff(float value) {
        maxProgressDiff = value;
        if (progressRight - progressLeft > maxProgressDiff) {
            progressRight = progressLeft + maxProgressDiff;
            invalidate();
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (Build.VERSION.SDK_INT >= 29) {
            exclustionRect.set(left, 0, right, getMeasuredHeight());
            setSystemGestureExclusionRects(exclusionRects);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event == null) {
            return false;
        }
        float x = event.getX();
        float y = event.getY();

        int width = getMeasuredWidth() - dp(10 * 2 + 12 * 2);
        int startX = (int) (width * progressLeft) + dp(12 + 10);
        int playX = (int) (width * playProgress) + dp(12 + 10);
        int endX = (int) (width * progressRight) + dp(12 + 10);

        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            getParent().requestDisallowInterceptTouchEvent(true);
            if (mediaMetadataRetriever == null) {
                return false;
            }
            int additionWidth = dp(16);
            int additionWidthPlay = dp(8);
            int cutEdgeWidth = dp(12);
            for (int i = 0; i < cuts.size() && currentMode == MODE_VIDEO; i++) {
                float[] cut = cuts.get(i);
                int cutStartX = (int) (width * cut[0]) + dp(12 + 10);
                int cutEndX = (int) (width * cut[1]) + dp(12 + 10);
                boolean nearStart = Math.abs(x - cutStartX) <= cutEdgeWidth;
                boolean nearEnd = Math.abs(x - cutEndX) <= cutEdgeWidth;
                if (nearStart || nearEnd) {
                    hideCutMenu();
                    if(draft!=null && draft!=cut){reopenDraft();return true;}
                    if(draft==null){begin(cut); if(delegate!=null)delegate.onCutsChanged();}
                    pressedCut = i;
                    pressedCutEnd = nearStart && nearEnd ? Math.abs(x - cutEndX) < Math.abs(x - cutStartX) : nearEnd;
                    pressDx = (int) (x - (pressedCutEnd ? cutEndX : cutStartX));
                    if (delegate != null) {
                        delegate.didStartDragging(TYPE_PROGRESS);
                    }
                    invalidate();
                    return true;
                }
            }
            if (endX != startX && playX - additionWidthPlay <= x && x <= playX + additionWidthPlay && y >= 0 && y <= getMeasuredHeight()) {
                if (delegate != null) {
                    delegate.didStartDragging(TYPE_PROGRESS);
                }
                pressedPlay = true;
                pressDx = (int) (x - playX);
                invalidate();
                return true;
            } else if (startX - additionWidth <= x && x <= Math.min(startX + additionWidth, endX) && y >= 0 && y <= getMeasuredHeight()) {
                if (delegate != null) {
                    delegate.didStartDragging(TYPE_LEFT);
                }
                pressedLeft = true;
                pressDx = (int) (x - startX);
                invalidate();
                return true;
            } else if (endX - additionWidth <= x && x <= endX + additionWidth && y >= 0 && y <= getMeasuredHeight()) {
                if (delegate != null) {
                    delegate.didStartDragging(TYPE_RIGHT);
                }
                pressedRight = true;
                pressDx = (int) (x - endX);
                invalidate();
                return true;
            } else if (startX <= x && x <= endX && y >= 0 && y <= getMeasuredHeight()) {
                if (delegate != null) {
                    delegate.didStartDragging(TYPE_PROGRESS);
                }
                pressedPlay = true;
                playProgress = (x - dp(16)) / width;
                if (delegate != null) {
                    delegate.onPlayProgressChanged(playProgress);
                }
                pressDx = 0;
                invalidate();
                return true;
            }
        } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
            if (pressedCut >= 0) {
                if (event.getAction() == MotionEvent.ACTION_UP) showCutMenu(cuts.get(pressedCut)); else cancelDraft();
                pressedCut = -1;
                if (delegate != null) {
                    delegate.onCutsChanged();
                    delegate.didStopDragging(TYPE_PROGRESS);
                }
                invalidate();
                return true;
            } else if (pressedLeft) {
                if (delegate != null) {
                    delegate.didStopDragging(TYPE_LEFT);
                }
                pressedLeft = false;
                return true;
            } else if (pressedRight) {
                if (delegate != null) {
                    delegate.didStopDragging(TYPE_RIGHT);
                }
                pressedRight = false;
                return true;
            } else if (pressedPlay) {
                if (delegate != null) {
                    delegate.didStopDragging(TYPE_PROGRESS);
                }
                pressedPlay = false;
                return true;
            }
        } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
            if (pressedCut >= 0 && pressedCut < cuts.size()) {
                float[] cut = cuts.get(pressedCut);
                float value = (x - pressDx - dp(12 + 10)) / (float) width;
                float minLength = getMinCutLength();
                if (pressedCutEnd) {
                    float max = pressedCut + 1 < cuts.size() ? cuts.get(pressedCut + 1)[0] : progressRight;
                    cut[1] = Utilities.clamp(value, max, cut[0] + minLength);
                    value = cut[1];
                } else {
                    float min = pressedCut > 0 ? cuts.get(pressedCut - 1)[1] : progressLeft;
                    cut[0] = Utilities.clamp(value, cut[1] - minLength, min);
                    value = cut[0];
                }
                playProgress = value;
                if (delegate != null) {
                    delegate.onPlayProgressChanged(playProgress);
                }
                invalidate();
                return true;
            } else if (pressedPlay) {
                playX = (int) (x - pressDx);
                playProgress = (float) (playX - dp(16)) / (float) width;
                if (playProgress < progressLeft) {
                    playProgress = progressLeft;
                } else if (playProgress > progressRight) {
                    playProgress = progressRight;
                }
                if (delegate != null) {
                    delegate.onPlayProgressChanged(playProgress);
                }
                invalidate();
                return true;
            } else if (pressedLeft) {
                startX = (int) (x - pressDx);
                if (startX < dp(16)) {
                    startX = dp(16);
                } else if (startX > endX) {
                    startX = endX;
                }
                progressLeft = (float) (startX - dp(16)) / (float) width;
                if (progressRight - progressLeft > maxProgressDiff) {
                    progressRight = progressLeft + maxProgressDiff;
                } else if (minProgressDiff != 0 && progressRight - progressLeft < minProgressDiff) {
                    progressLeft = progressRight - minProgressDiff;
                    if (progressLeft < 0) {
                        progressLeft = 0;
                    }
                }
                if (progressLeft > playProgress) {
                    playProgress = progressLeft;
                } else if (progressRight < playProgress) {
                    playProgress = progressRight;
                }
                if (delegate != null) {
                    delegate.onLeftProgressChanged(progressLeft);
                }
                invalidate();
                return true;
            } else if (pressedRight) {
                endX = (int) (x - pressDx);
                if (endX < startX) {
                    endX = startX;
                } else if (endX > width + dp(16)) {
                    endX = width + dp(16);
                }
                progressRight = (float) (endX - dp(16)) / (float) width;
                if (progressRight - progressLeft > maxProgressDiff) {
                    progressLeft = progressRight - maxProgressDiff;
                } else if (minProgressDiff != 0 && progressRight - progressLeft < minProgressDiff) {
                    progressRight = progressLeft + minProgressDiff;
                    if (progressRight > 1.0f) {
                        progressRight = 1.0f;
                    }
                }
                if (progressLeft > playProgress) {
                    playProgress = progressLeft;
                } else if (progressRight < playProgress) {
                    playProgress = progressRight;
                }
                if (delegate != null) {
                    delegate.onRightProgressChanged(progressRight);
                }
                invalidate();
                return true;
            }
        }
        return true;
    }

    public void setVideoPath(String path, long pathOffset, float left, float right, long livePhotoTimestampUs) {
        destroy();
        mediaMetadataRetriever = new MediaMetadataRetriever();
        sourcePath = pathOffset==0 ? path : null;
        isLivePhoto = pathOffset > 0;
        progressLeft = left;
        progressRight = right;
        hideCutMenu();
        clearHistory();
        confirmedCuts.clear();
        cuts.clear();
        pressedCut = -1;
        if (playProgress < progressLeft) {
            playProgress = progressLeft;
        } else if (playProgress > progressRight) {
            playProgress = progressRight;
        }
        try {
            if (pathOffset > 0) {
                final File file = new File(path);
                fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                mediaMetadataRetriever.setDataSource(fd.getFileDescriptor(), pathOffset, file.length() - pathOffset);
            } else {
                mediaMetadataRetriever.setDataSource(path);
            }
            String value;
            value = mediaMetadataRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (value != null) {
                videoLength = Long.parseLong(value);
            }
            value = mediaMetadataRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            if (value != null) {
                videoWidth = Integer.parseInt(value);
            }
            value = mediaMetadataRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (value != null) {
                videoHeight = Integer.parseInt(value);
            }
            value = mediaMetadataRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if (value != null) {
                int orientation = Integer.parseInt(value);
                if (orientation == 90 || orientation == 270) {
                    int temp = videoWidth;
                    videoWidth = videoHeight;
                    videoHeight = temp;
                }
            }
            if (isLivePhoto) {
                progressPreview = (float) ((livePhotoTimestampUs / 1000.0) / videoLength);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        invalidate();
    }

    public long getLength() {
        return Math.max(1, videoLength);
    }

    public void setRightProgress(float value) {
        progressRight = value;
        if (delegate != null) {
            delegate.didStartDragging(TYPE_RIGHT);
        }
        if (delegate != null) {
            delegate.onRightProgressChanged(progressRight);
        }
        if (delegate != null) {
            delegate.didStopDragging(TYPE_RIGHT);
        }
        invalidate();
    }

    public void setLeftRightProgress(float left, float right) {
        progressRight = right;
        progressLeft = left;
        invalidate();
    }

    public void setDelegate(VideoTimelineViewDelegate delegate) {
        this.delegate = delegate;
    }

    private void reloadFrames(int frameNum) {
        if (mediaMetadataRetriever == null) {
            return;
        }
        if (frameNum == 0) {
            frameHeight = dp(38);
            float aspectRatio = 1;
            if (videoWidth != 0 && videoHeight != 0) {
                aspectRatio = videoWidth / (float) videoHeight;
            }
            aspectRatio = Utilities.clamp(aspectRatio, 4 / 3f, 9f / 16f);
            framesToLoad = Math.max(1, (int) Math.ceil((getMeasuredWidth() - dp(32)) / (frameHeight * aspectRatio)));
            frameWidth = (int) Math.ceil((float) (getMeasuredWidth() - dp(32)) / (float) framesToLoad);
            frameTimeOffset = videoLength / framesToLoad;
        }
        currentTask = new AsyncTask<Integer, Integer, Bitmap>() {
            private int frameNum = 0;

            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

            @Override
            protected Bitmap doInBackground(Integer... objects) {
                frameNum = objects[0];
                Bitmap bitmap = null;
                if (isCancelled()) {
                    return null;
                }
                try {
                    bitmap = mediaMetadataRetriever.getFrameAtTime(frameTimeOffset * frameNum * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (isCancelled()) {
                        return null;
                    }
                    if (bitmap != null) {
                        Bitmap result = Bitmap.createBitmap(frameWidth, frameHeight, bitmap.getConfig());
                        Canvas canvas = new Canvas(result);
                        float scaleX = (float) frameWidth / (float) bitmap.getWidth();
                        float scaleY = (float) frameHeight / (float) bitmap.getHeight();
                        float scale = Math.max(scaleX, scaleY);
                        int w = (int) (bitmap.getWidth() * scale);
                        int h = (int) (bitmap.getHeight() * scale);
                        Rect srcRect = new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight());
                        Rect destRect = new Rect((frameWidth - w) / 2, (frameHeight - h) / 2, (frameWidth + w) / 2, (frameHeight + h) / 2);
                        canvas.drawBitmap(bitmap, srcRect, destRect, paint);
                        bitmap.recycle();
                        bitmap = result;
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                }
                return bitmap;
            }

            @Override
            protected void onPostExecute(Bitmap bitmap) {
                if (!isCancelled()) {
                    frames.add(new BitmapFrame(bitmap));
                    invalidate();
                    if (frameNum < framesToLoad) {
                        reloadFrames(frameNum + 1);
                    }
                }
            }
        };
        currentTask.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR, frameNum, null, null);
    }

    public void destroy() {
        releaseWave();
        hideCutMenu();
        synchronized (sync) {
            try {
                if (fd != null) {
                    fd.close();
                    fd = null;
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            try {
                if (mediaMetadataRetriever != null) {
                    mediaMetadataRetriever.release();
                    mediaMetadataRetriever = null;
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        for (int a = 0; a < frames.size(); a++) {
            BitmapFrame bitmap = frames.get(a);
            if (bitmap != null && bitmap.bitmap != null) {
                bitmap.bitmap.recycle();
            }
        }
        frames.clear();
        if (currentTask != null) {
            currentTask.cancel(true);
            currentTask = null;
        }
    }

    public boolean isDragging() {
        return pressedPlay || pressedCut >= 0;
    }

    private boolean cutWorkspaceActive;
    private final Paint audioInk = new Paint(Paint.ANTI_ALIAS_FLAG);
    private org.telegram.ui.Stories.recorder.FfmpegAudioWaveformLoader waveform;
    private final short[] peaks = new short[480];
    private int loadedPeaks, peakMax = 1, waveGeneration;
    private String[] ticks;
    private long tickLength = -1;

    private void releaseWave() {
        waveGeneration++;
        if (waveform != null) waveform.destroy();
        waveform = null;
        loadedPeaks = 0;
        peakMax = 1;
    }

    public void setCutWorkspace(boolean active) {
        cutWorkspaceActive = active;
        if (!active) {
            hideCutMenu();
            if (draft != null) cancelDraft();
        } else if (waveform == null && sourcePath != null && videoLength >= 1000) {
            final int generation = ++waveGeneration;
            waveform = new org.telegram.ui.Stories.recorder.FfmpegAudioWaveformLoader(
                    sourcePath, peaks.length, (data, len) -> {
                if (waveGeneration != generation) return;
                for (int i = 0; i < Math.min(data.length, len) && loadedPeaks < peaks.length; ++i) {
                    peaks[loadedPeaks++] = data[i];
                    peakMax = Math.max(peakMax, data[i]);
                }
                invalidate();
            });
        }
        invalidate();
    }

    private String clockTime(long seconds) {
        return String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    public String cutClockText() {
        float now = Math.max(progressLeft, Math.min(progressRight, playProgress));
        for (float[] r : cuts) {
            now -= Math.max(0, Math.min(playProgress, Math.min(progressRight, r[1])) - Math.max(progressLeft, r[0]));
        }
        long total = Math.max(0, Math.round((progressRight - progressLeft - getCutLength()) * videoLength / 1000f));
        return clockTime(Math.min(total, Math.max(0, (long)((now - progressLeft) * videoLength / 1000f)))) + " / " + clockTime(total);
    }

    private void drawCutWave(Canvas canvas) {
        final float left = dp(22), span = getWidth() - 2 * left;
        if (span <= 0) return;
        if (tickLength != videoLength || ticks == null) {
            ticks = new String[5];
            tickLength = videoLength;
            for (int i = 0; i <= 4; i++) ticks[i] = clockTime(Math.round(videoLength * i / 4000f));
        }
        audioInk.setColor(0xffa4b8cc);
        audioInk.setTextSize(dp(10));
        for (int i = 0; i <= 4; ++i) {
            audioInk.setTextAlign(i == 0 ? Paint.Align.LEFT : i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            float x = left + span * i / 4;
            canvas.drawText(ticks[i], x, dp(15), audioInk);
        }
        audioInk.setColor(0xff95aabd);
        audioInk.setStrokeWidth(dpf2(1.2f));
        int bars = Math.max(1, (int)(span / dpf2(2.1f)));
        for (int i = 0; i < bars; i++) {
            int index = i * peaks.length / bars;
            float amp = dp(1) + (index < loadedPeaks ? dp(12) * peaks[index] / (float)peakMax : 0);
            float x = left + span * i / bars;
            canvas.drawLine(x, dp(38)-amp, x, dp(38)+amp, audioInk);
        }
    }


    private String sourcePath;
    private float[] draft, selected;
    private ArrayList<float[]> before;
    private final java.util.ArrayDeque<ArrayList<float[]>> undo = new java.util.ArrayDeque<>(), redo = new java.util.ArrayDeque<>();
    public Runnable previewCuts;
    public boolean pendingCut() { return draft != null; }
    public boolean validOutput() {
        return Math.round((progressRight-progressLeft-getCutLength())*videoLength) >= 200;
    }
    public String summary() {
        long kept = Math.round((progressRight-progressLeft-getCutLength())*videoLength);
        return CutPanel.time(videoLength)+" → "+CutPanel.time(Math.max(0,kept))+
            "\nRemoved: "+CutPanel.time(Math.max(0,videoLength-kept))+" · Cuts: "+countEffective();
    }
    private int countEffective(){
        int count=0;
        for(float[] r:cuts)if(r[0]<progressRight && r[1]>progressLeft)count++;
        return count;
    }
    private ArrayList<float[]> snapshot(){
        ArrayList<float[]> copy=new ArrayList<>();
        for(float[] r:cuts)copy.add(r.clone());
        return copy;
    }
    private void clearHistory(){
        undo.clear(); redo.clear(); before=null; draft=selected=null;
    }
    private void changed(){
        invalidate();
        if(delegate!=null)delegate.onCutsChanged();
    }
    private void loadState(ArrayList<float[]> state){
        hideCutMenu();
        cuts.clear(); cuts.addAll(state);
        confirmedCuts.clear(); confirmedCuts.addAll(cuts);
        draft=selected=null; before=null;
        changed();
    }
    private void record(ArrayList<float[]> state){
        undo.push(state);
        if(undo.size()>60)undo.removeLast();
        redo.clear();
    }
    private void begin(float[] range){
        before=snapshot(); draft=selected=range;
        confirmedCuts.remove(range);
    }
    private void cancelDraft(){
        if(before!=null)loadState(before);
    }
    private boolean acceptDraft(){
        if(draft==null)return true;
        if(!validOutput()){
            android.widget.Toast.makeText(getContext(),"Keep at least 0.2 seconds of video",0).show();
            return false;
        }
        record(before); before=null;
        confirmedCuts.add(draft); draft=null;
        hideCutMenu(); changed(); return true;
    }
    void history(boolean forward){
        if(draft!=null){cancelDraft();return;}
        java.util.ArrayDeque<ArrayList<float[]>> stack=forward?redo:undo;
        if(stack.isEmpty())return;
        (forward?undo:redo).push(snapshot());
        loadState(stack.pop());
    }
    void resetEdits(){
        cancelDraft();
        if(!cuts.isEmpty()){record(snapshot());loadState(new ArrayList<>());}
    }
    float[] selectedRange(){return selected;}
    ArrayList<float[]> savedRanges(){
        ArrayList<float[]> result=new ArrayList<>(cuts);
        result.remove(selected);
        return result;
    }
    boolean applyTimes(long a,long b){
        float l=a/(float)videoLength, r=b/(float)videoLength;
        if(l<progressLeft-.5f/videoLength||r>progressRight+.5f/videoLength)return false;
        for(float[] other:cuts)if(other!=selected && l<other[1] && r>other[0])return false;
        if(selected!=null && Math.round(selected[0]*videoLength)==a && Math.round(selected[1]*videoLength)==b)
            return acceptDraft();
        ArrayList<float[]> old=snapshot();
        float[] prior=selected;
        if(selected!=null)cuts.remove(selected);
        float[] next={l,r};
        int i=0;
        while(i<cuts.size() && cuts.get(i)[0]<l)i++;
        cuts.add(i,next);
        if(!validOutput()){
            cuts.remove(next);
            if(prior!=null){
                int j=0;while(j<cuts.size() && cuts.get(j)[0]<prior[0])j++;
                cuts.add(j,prior);
            }
            return false;
        }
        record(before!=null?before:old);
        confirmedCuts.remove(prior); confirmedCuts.add(next);
        selected=next; draft=null; before=null;
        changed();return true;
    }
    public void tools(){
        if(videoLength<=0 || previewCuts==null)return;
        hideCutMenu();
        new CutPanel(this,sourcePath,videoLength,previewCuts);
    }
    public void reopenDraft(){if(draft!=null)showCutMenu(draft);}


    private float getMinCutLength() {
        return videoLength <= 0 ? 0.01f : Math.min(1f, MIN_CUT_LENGTH_MS / (float) videoLength);
    }

    public boolean hasCuts() {
        return !cuts.isEmpty();
    }

    /** Index of the cut that contains {@code progress}, or -1. */
    public int getCutAt(float progress) {
        for (int i = 0; i < cuts.size(); i++) {
            float[] cut = cuts.get(i);
            if (progress >= cut[0] && progress < cut[1]) {
                return i;
            }
        }
        return -1;
    }

    /** If {@code progress} is inside a cut, returns where playback should continue, otherwise -1. */
    public float getCutEndIfInside(float progress) {
        int index = getCutAt(progress);
        return index < 0 ? -1 : cuts.get(index)[1];
    }

    /**
     * Adds a cut that starts at {@code progress} (or ends at it, if there is no room after it).
     * Returns its index, or -1 if there is not enough space for a cut there.
     */
    public int addCutAt(float progress) {
        if (videoLength <= 0 || progress < progressLeft || progress > progressRight || getCutAt(progress) >= 0) {
            return -1;
        }
        float length = Math.min(1f, DEFAULT_CUT_LENGTH_MS / (float) videoLength);
        float minLength = getMinCutLength();
        int insertAt = 0;
        while (insertAt < cuts.size() && cuts.get(insertAt)[0] < progress) {
            insertAt++;
        }
        float prevBound = insertAt > 0 ? cuts.get(insertAt - 1)[1] : progressLeft;
        float nextBound = insertAt < cuts.size() ? cuts.get(insertAt)[0] : progressRight;
        float start = progress;
        float end = Math.min(progress + length, nextBound);
        if (end - start < length) {
            start = Math.max(prevBound, end - length);
        }
        if (end - start < minLength) {
            return -1;
        }
        if(draft!=null)return -1;
        float[] added={start,end};
        begin(added);
        cuts.add(insertAt, added);
        showCutMenu(cuts.get(insertAt));
        invalidate();
        if (delegate != null) {
            delegate.onCutsChanged();
        }
        return insertAt;
    }

    public void removeCut(int index) {
        if (index < 0 || index >= cuts.size()) {
            return;
        }
        hideCutMenu();
        if(draft!=null){cancelDraft();return;}
        record(snapshot());
        selected=null;
        confirmedCuts.remove(cuts.remove(index));
        invalidate();
        if (delegate != null) {
            delegate.onCutsChanged();
        }
    }

    public void clearCuts() {
        hideCutMenu();
        clearHistory();
        confirmedCuts.clear();
        cuts.clear();
        pressedCut = -1;
        invalidate();
    }

    /** Part of [left, right] that is cut out, in 0..1 of the whole video. */
    public float getCutLength() {
        float removed = 0;
        for (int i = 0; i < cuts.size(); i++) {
            float[] cut = cuts.get(i);
            float start = Math.max(cut[0], progressLeft);
            float end = Math.min(cut[1], progressRight);
            if (end > start) {
                removed += end - start;
            }
        }
        return removed;
    }

    /** Cuts inside [left, right] as [start0, end0, start1, end1, ...] in microseconds, or null. */
    public long[] getCutRangesUs(float durationMs) {
        ArrayList<Long> result = new ArrayList<>();
        for (int i = 0; i < cuts.size(); i++) {
            float[] cut = cuts.get(i);
            if(cut==draft)continue;
            float start = Math.max(cut[0], progressLeft);
            float end = Math.min(cut[1], progressRight);
            if (end > start) {
                result.add((long) (start * durationMs * 1000));
                result.add((long) (end * durationMs * 1000));
            }
        }
        if (result.isEmpty()) {
            return null;
        }
        long[] ranges = new long[result.size()];
        for (int i = 0; i < ranges.length; i++) {
            ranges[i] = result.get(i);
        }
        return ranges;
    }

    public void setCutRangesUs(long[] ranges, float durationMs) {
        hideCutMenu();
        clearHistory();
        confirmedCuts.clear();
        cuts.clear();
        if (ranges != null && durationMs > 0) {
            for (int i = 0; i + 1 < ranges.length; i += 2) {
                cuts.add(new float[] { ranges[i] / 1000f / durationMs, ranges[i + 1] / 1000f / durationMs });
                confirmedCuts.add(cuts.get(cuts.size() - 1));
            }
        }
        invalidate();
    }

    private final AnimatedFloat loopProgress = new AnimatedFloat(0, this, 0, 200, CubicBezierInterpolator.EASE_BOTH);
    public void setProgress(float value) {
        if (isLivePhoto && (value <= 0 || value >= 1)) {
            value = progressPreview;
        }
        float d = videoLength == 0 ? 0 : 240 / (float) videoLength;
        if (value < this.playProgress && value <= progressLeft + d && this.playProgress + d >= progressRight) {
            loopProgress.set(1, true);
        }
        playProgress = value;
        invalidate();
    }

    public void clearFrames() {
        for (int a = 0; a < frames.size(); a++) {
            BitmapFrame frame = frames.get(a);
            if (frame != null && frame.bitmap != null) {
                frame.bitmap.recycle();
            }
        }
        frames.clear();
        if (currentTask != null) {
            currentTask.cancel(true);
            currentTask = null;
        }
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        if (lastWidth != widthSize) {
            clearFrames();
            lastWidth = widthSize;
        }
    }

    private Path clipPath = new Path();
    private boolean hasBlur;

    @Override
    protected void onDraw(Canvas canvas) {
        if (cutWorkspaceActive) {
            drawCutWave(canvas);
            canvas.save();
            canvas.translate(0, dp(50));
        }
        drawTimelineContent(canvas);
        if (cutWorkspaceActive) canvas.restore();
    }

    private void drawTimelineContent(Canvas canvas) {
        final float px = dpf2(12);
        final float width = getMeasuredWidth() - px * 2;
        final float startX = px + dp(10) + (int) ((width - dp(10 * 2)) * progressLeft);
        final float endX = px + dp(10) + (int) ((width - dp(10 * 2)) * progressRight);

        final float top = dp(2 + 4);
        final float end = top + dp(38);

        if (frames.isEmpty() && currentTask == null) {
            AndroidUtilities.rectTmp.set(px, top, px + width, end);
            if (customBlur()) {
                canvas.save();
                clipPath.rewind();
                clipPath.addRoundRect(AndroidUtilities.rectTmp, dp(6), dp(6), Path.Direction.CW);
                canvas.clipPath(clipPath);
                drawBlur(canvas, AndroidUtilities.rectTmp);
                canvas.restore();
            } else {
                canvas.drawRoundRect(AndroidUtilities.rectTmp, dp(6), dp(6), dimPaint);
            }
            reloadFrames(0);
        } else {
            canvas.save();
            clipPath.rewind();
            AndroidUtilities.rectTmp.set(px, top, px + width, end);
            clipPath.addRoundRect(AndroidUtilities.rectTmp, dp(6), dp(6), Path.Direction.CW);
            canvas.clipPath(clipPath);

            hasBlur = frames.size() < framesToLoad;
            if (!hasBlur) {
                for (int a = 0; a < frames.size(); a++) {
                    BitmapFrame bitmap = frames.get(a);
                    if (bitmap.bitmap == null) {
                        hasBlur = true;
                        break;
                    }
                }
            }
            if (hasBlur) {
                if (customBlur()) {
                    AndroidUtilities.rectTmp.set(px, top, px + width + dp(4), end);
                    drawBlur(canvas, AndroidUtilities.rectTmp);
                } else {
                    canvas.drawRect(startX, top, endX, end, dimPaint);
                }
            }
            int offset = 0;
            for (int a = 0; a < frames.size(); a++) {
                BitmapFrame bitmap = frames.get(a);
                if (bitmap.bitmap != null) {
                    final float x = px + offset * frameWidth;
                    final float y = dp(2 + 4);
                    if (bitmap.alpha != 1f) {
                        bitmap.alpha += 16f / 350f;
                        if (bitmap.alpha > 1f) {
                            bitmap.alpha = 1f;
                        } else {
                            invalidate();
                        }
                        bitmapPaint.setAlpha((int) (255 * CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(bitmap.alpha)));
                        canvas.drawBitmap(bitmap.bitmap, x, y, bitmapPaint);
                    } else {
                        canvas.drawBitmap(bitmap.bitmap, x, y, null);
                    }
                }
                offset++;
            }
            canvas.drawRect(px, top, startX, dp(46), dimPaint);
            canvas.drawRect(endX, top, px + width, end, dimPaint);
            canvas.restore();
        }

        if (!isLivePhoto) {
            canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(), 0xFF, Canvas.ALL_SAVE_FLAG);
            rect3.set(startX - dpf2(10), top, endX + dpf2(10), end);
            whitePaint.setAlpha(0xFF);
            canvas.drawRoundRect(rect3, dpf2(6), dpf2(6), whitePaint);
            rect3.set(startX, top + dpf2(2), endX, end - dpf2(2));
            canvas.drawRect(rect3, cutPaint);
            canvas.restore();

            final float hw = dp(2), hh = dp(10);
            float hx = startX - (dpf2(10) - hw) / 2f, hy = top + (end - top - hh) / 2f;
            rect3.set(hx, hy, hx - hw, hy + hh);
            canvas.drawRoundRect(rect3, dpf2(6), dpf2(6), handlePaint);

            hx = endX + (dpf2(10) - hw) / 2f;
            rect3.set(hx, hy, hx + hw, hy + hh);
            canvas.drawRoundRect(rect3, dpf2(6), dpf2(6), handlePaint);
        }

        float loopT = loopProgress.set(0);
        if (loopT > 0) {
            drawProgress(canvas, progressRight, loopT, whitePaint);
        }
        drawProgress(canvas, playProgress, 1f - loopT, whitePaint);

        if (!cuts.isEmpty() && currentMode == MODE_VIDEO) {
            drawCuts(canvas, px, width, cutWorkspaceActive ? -dp(27) : top, end);
        }
        if (isLivePhoto) {
            drawProgress(canvas, progressPreview, 1f, yellowPaint);
        }
    }

    private void drawCuts(Canvas canvas, float px, float width, float top, float end) {
        final float innerWidth = width - dp(10 * 2);
        canvas.save();
        clipPath.rewind();
        AndroidUtilities.rectTmp.set(px, top, px + width, end);
        clipPath.addRoundRect(AndroidUtilities.rectTmp, dp(6), dp(6), Path.Direction.CW);
        canvas.clipPath(clipPath);
        for (float[] cut : cuts) {
            float left = px + dp(10) + innerWidth * cut[0];
            float right = px + dp(10) + innerWidth * cut[1];
            if (confirmedCuts.contains(cut)) {
                rect3.set(left, top + dpf2(.5f), right, end - dpf2(.5f));
                canvas.drawRect(rect3, confirmedFill);
                canvas.drawRect(rect3, confirmedBorder);
                continue;
            }
            canvas.drawRect(left, top, right, end, cutFillPaint);
            for (float x = left; x < right; x += dp(3)) {
                float stop = Math.min(right, x + dp(2));
                canvas.drawRect(x, top, stop, top + dpf2(1), cutEdgePaint);
                canvas.drawRect(x, end - dpf2(1), stop, end, cutEdgePaint);
            }
            for (int side = -1; side <= 1; side += 2) {
                float edge = side < 0 ? left : right;
                float center = edge + side * dp(4);
                rect3.set(center - dp(4), top, center + dp(4), end);
                canvas.drawRoundRect(rect3, dp(4), dp(4), cutEdgePaint);
                canvas.drawRect(Math.min(center, edge), top, Math.max(center, edge), end, cutEdgePaint);
                float mid = (top + end) / 2;
                canvas.drawRect(center - dpf2(.8f), mid - dp(7), center + dpf2(.8f), mid + dp(7), cutStripePaint);
            }
        }
        canvas.restore();
    }

    private android.widget.PopupWindow cutMenu;

    private void hideCutMenu() {
        if (cutMenu != null) {
            cutMenu.dismiss();
            cutMenu = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        hideCutMenu();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(android.view.View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) hideCutMenu();
    }

    private void showCutMenu(float[] range) {
        hideCutMenu();
        if (!isShown() || getWindowToken() == null) return;
        android.widget.LinearLayout row = new android.widget.LinearLayout(getContext());
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xffffffff);
        bg.setCornerRadius(dp(9));
        row.setBackground(bg);
        row.setClipToOutline(true);
        for (int i = 0; i < 2; i++) {
            final boolean accept = i == 0;
            android.widget.TextView button = new android.widget.TextView(getContext());
            button.setText(accept ? "✓" : "×");
            button.setContentDescription(getContext().getString(accept ? android.R.string.ok : android.R.string.cancel));
            button.setTextColor(0xff111111);
            button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, accept ? 24 : 30);
            button.setGravity(android.view.Gravity.CENTER);
            button.setIncludeFontPadding(false);
            button.setBackgroundResource(android.R.drawable.list_selector_background);
            button.setOnClickListener(v -> {
                if(range!=draft)return;
                if(accept)acceptDraft();else cancelDraft();
            });
            row.addView(button, dp(48), dp(48));
            if (accept) {
                android.view.View divider = new android.view.View(getContext());
                divider.setBackgroundColor(0xffdddddd);
                row.addView(divider, 1, dp(48));
            }
        }
        android.widget.TextView more = new android.widget.TextView(getContext());
        more.setText("•••");
        more.setTextColor(0xff222222);
        more.setGravity(android.view.Gravity.CENTER);
        more.setContentDescription("Times, zoom, undo and preview");
        more.setOnClickListener(v -> tools());
        row.addView(more,dp(48),dp(48));
        int w = 3 * dp(48) + 1;
        int x = dp(22) + Math.round((getWidth() - dp(44)) * (range[0] + range[1]) / 2f);
        cutMenu = new android.widget.PopupWindow(row, w, dp(48), false);
        cutMenu.setBackgroundDrawable(bg);
        cutMenu.setElevation(dp(6));
        cutMenu.setOutsideTouchable(true);
        cutMenu.showAsDropDown(this, Math.max(0, Math.min(getWidth() - w, x - w / 2)),
                -getHeight() - dp(48), android.view.Gravity.LEFT);
    }

    private void drawProgress(Canvas canvas, float progress, float scale, Paint paint) {
        final float px = dpf2(12);
        final float width = getMeasuredWidth() - px * 2 - dp(2 * 10);
        float top = cutWorkspaceActive ? -dp(27) : dp(2);
        float end = dp(48);

        float h = end - top;
        top += h / 2f * (1f - scale);
        end -= h / 2f * (1f - scale);
        shadowPaint.setAlpha((int) (0x26 * scale));
        paint.setAlpha((int) (0xff * scale));

        float cx = px + dp(10) + width * progress;
        rect3.set(cx - dpf2(1.5f), top, cx + dpf2(1.5f), end);
        rect3.inset(-dpf2(0.66f), -dpf2(0.66f));
        canvas.drawRoundRect(rect3, dp(6), dp(6), shadowPaint);
        rect3.set(cx - dpf2(1.5f), top, cx + dpf2(1.5f), end);
        canvas.drawRoundRect(rect3, dp(6), dp(6), paint);
    }

    private static class BitmapFrame {
        Bitmap bitmap;
        float alpha;

        public BitmapFrame(Bitmap bitmap) {
            this.bitmap = bitmap;
        }
    }

    public void invalidateBlur() {
        if (customBlur() && hasBlur) {
            invalidate();
        }
    }

    protected boolean customBlur() {
        return false;
    }

    protected void drawBlur(Canvas canvas, RectF rect) {

    }
}
