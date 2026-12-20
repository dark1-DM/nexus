package dev.nexus.scoreboard;

import java.util.List;

/** A named list of text frames. The frame shown depends on the board clock, so every player sees the same one. */
public record Animation(String name, int intervalTicks, List<String> frames) {

    public Animation {
        intervalTicks = Math.max(1, intervalTicks);
        frames = List.copyOf(frames);
    }

    public String frame(long clock) {
        if (frames.isEmpty()) {
            return "";
        }
        return frames.get((int) ((clock / intervalTicks) % frames.size()));
    }
}
