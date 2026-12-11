package dev.nexus.chat;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Banned words, shouting, repeated messages and links. Pure logic; the listener tells the player what happened. */
public final class ChatFilter {

    public enum Verdict { OK, CHANGED, BLOCKED_WORD, BLOCKED_REPEAT, BLOCKED_LINK }

    public record Outcome(Verdict verdict, String text) {
    }

    private final LongSupplier clock;
    private final Map<UUID, String> lastText = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAt = new ConcurrentHashMap<>();

    public ChatFilter(LongSupplier clock) {
        this.clock = clock;
    }

    public Outcome check(UUID player, String text, ChatSettings s, boolean allowLinks, boolean bypass) {
        if (!s.filterEnabled() || bypass) {
            return new Outcome(Verdict.OK, text);
        }
        String out = text;
        if (s.blockLinks() && !allowLinks && ChatSettings.URL.matcher(out).find()) {
            return new Outcome(Verdict.BLOCKED_LINK, text);
        }
        if (s.repeatSeconds() > 0) {
            String norm = text.toLowerCase(Locale.ROOT).trim();
            String prev = lastText.get(player);
            long now = clock.getAsLong();
            Long at = lastAt.get(player);
            if (norm.equals(prev) && at != null && now - at < s.repeatSeconds() * 1000L) {
                return new Outcome(Verdict.BLOCKED_REPEAT, text);
            }
            lastText.put(player, norm);
            lastAt.put(player, now);
        }
        boolean changed = false;
        String lower = out.toLowerCase(Locale.ROOT);
        for (String word : s.bannedWords()) {
            if (word.isBlank()) {
                continue;
            }
            int i = lower.indexOf(word);
            if (i >= 0) {
                if (s.blockMessageOnWord()) {
                    return new Outcome(Verdict.BLOCKED_WORD, text);
                }
                StringBuilder sb = new StringBuilder(out);
                while (i >= 0) {
                    sb.replace(i, i + word.length(), s.censor().repeat(word.length()));
                    lower = sb.toString().toLowerCase(Locale.ROOT);
                    i = lower.indexOf(word);
                }
                out = sb.toString();
                changed = true;
            }
        }
        if (s.capsPercent() > 0) {
            int letters = 0;
            int upper = 0;
            for (char c : out.toCharArray()) {
                if (Character.isLetter(c)) {
                    letters++;
                    if (Character.isUpperCase(c)) {
                        upper++;
                    }
                }
            }
            if (letters >= s.capsMinLength() && upper * 100 / letters >= s.capsPercent()) {
                out = out.toLowerCase(Locale.ROOT);
                changed = true;
            }
        }
        return new Outcome(changed ? Verdict.CHANGED : Verdict.OK, out);
    }

    public void forget(UUID player) {
        lastText.remove(player);
        lastAt.remove(player);
    }
}
