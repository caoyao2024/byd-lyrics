package com.carlyrics.app.lyrics;

/**
 * Single timestamped lyric line.
 */
public final class LyricsLine {
    public final long timeMs;
    public final String text;

    public LyricsLine(long timeMs, String text) {
        this.timeMs = timeMs;
        this.text = text == null ? "" : text;
    }
}
