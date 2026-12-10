package dev.nexus.notifications;

import java.util.Locale;
import java.util.Optional;

/** Where a notification is shown. TOAST (advancement pop-up) is not offered: it needs unsafe APIs and is unverified on Bedrock. */
public enum Channel {
    CHAT, ACTION_BAR, TITLE, BOSS_BAR, SOUND;

    public static Optional<Channel> parse(String name) {
        try {
            return Optional.of(valueOf(name.trim().toUpperCase(Locale.ROOT).replace('-', '_')));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
