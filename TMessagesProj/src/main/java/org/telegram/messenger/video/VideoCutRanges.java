/*
 * This is the source code of Telegram for Android.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 */

package org.telegram.messenger.video;

/**
 * Helpers for removing arbitrary parts ("cuts") from the middle of a video.
 * <p>
 * Ranges are stored as a flat array {@code [start0, end0, start1, end1, ...]} in microseconds
 * on the source video's timeline. The array is always sorted and non-overlapping.
 */
public final class VideoCutRanges {

    private VideoCutRanges() {
    }

    public static boolean isEmpty(long[] ranges) {
        return ranges == null || ranges.length < 2;
    }

    /** Whether the source timestamp {@code timeUs} falls inside one of the removed ranges. */
    public static boolean isCut(long[] ranges, long timeUs) {
        if (isEmpty(ranges)) {
            return false;
        }
        for (int i = 0; i + 1 < ranges.length; i += 2) {
            if (timeUs >= ranges[i] && timeUs < ranges[i + 1]) {
                return true;
            }
        }
        return false;
    }

    /** Total duration removed before the source timestamp {@code timeUs}. */
    public static long removedBefore(long[] ranges, long timeUs) {
        if (isEmpty(ranges)) {
            return 0;
        }
        long removed = 0;
        for (int i = 0; i + 1 < ranges.length; i += 2) {
            long start = ranges[i];
            if (start >= timeUs) {
                break;
            }
            removed += Math.min(ranges[i + 1], timeUs) - start;
        }
        return removed;
    }

    /** Total duration removed inside the window {@code [fromUs, toUs)}. */
    public static long removedBetween(long[] ranges, long fromUs, long toUs) {
        if (isEmpty(ranges) || toUs <= fromUs) {
            return 0;
        }
        long removed = 0;
        for (int i = 0; i + 1 < ranges.length; i += 2) {
            long start = Math.max(ranges[i], fromUs);
            long end = Math.min(ranges[i + 1], toUs);
            if (end > start) {
                removed += end - start;
            }
        }
        return removed;
    }

    /** Maps a source timestamp to the timestamp it will have in the output, or -1 if it is cut out. */
    public static long map(long[] ranges, long timeUs) {
        if (isCut(ranges, timeUs)) {
            return -1;
        }
        return timeUs - removedBefore(ranges, timeUs);
    }

    // Keep complete interleaved PCM frames, even when both boundaries fall inside a decoder buffer.
    public static java.nio.ShortBuffer keepPcm(java.nio.ShortBuffer pcm, long pts, int rate, int channels, long[] ranges) {
        int frames = pcm.remaining() / channels;
        long limit = pts + (frames * 1000000L + rate - 1) / rate;
        if (removedBetween(ranges, pts, limit) == 0) return pcm;
        java.nio.ShortBuffer out = java.nio.ByteBuffer.allocateDirect(frames * channels * 2)
                .order(java.nio.ByteOrder.nativeOrder()).asShortBuffer();
        int cursor = 0;
        for (int i = 0; i + 1 < ranges.length && ranges[i] < limit; i += 2) {
            if (ranges[i+1] <= pts) continue;
            int from = (int)((Math.max(0L, ranges[i] - pts) * rate + 999999L) / 1000000L);
            int to = (int)(((Math.min(limit, ranges[i+1]) - pts) * rate + 999999L) / 1000000L);
            while (cursor < from && cursor < frames) {
                for (int c = 0; c < channels; c++) out.put(pcm.get(pcm.position() + cursor * channels + c));
                cursor++;
            }
            cursor = Math.max(cursor, to);
        }
        if (cursor < frames) {
            java.nio.ShortBuffer tail = pcm.duplicate();
            tail.position(pcm.position() + cursor * channels);
            out.put(tail);
        }
        out.flip();
        return out;
    }
}
