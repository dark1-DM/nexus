package dev.nexus.party;

import dev.nexus.core.config.ConfigFile;

import java.util.regex.Pattern;

/** Values from config.yml, read once per reload. */
public record PartySettings(int defaultMaxSize, int maxSizeCap, int inviteExpireSeconds, int offlineTimeoutSeconds,
                            Pattern namePattern, boolean defaultFriendlyFire, boolean allowFriendlyFireToggle,
                            boolean allowOpenParties, boolean teleportEnabled, int teleportDelay, int teleportCooldown,
                            boolean chatEnabled, boolean autoDisbandWhenAlone, boolean passLeaderWhenOffline,
                            int inviteRange) {

    public static PartySettings from(ConfigFile config) {
        Pattern pattern;
        try {
            pattern = Pattern.compile(config.getString("party.name-pattern", "[A-Za-z0-9_-]{1,16}"));
        } catch (java.util.regex.PatternSyntaxException e) {
            pattern = Pattern.compile("[A-Za-z0-9_-]{1,16}");
        }
        return new PartySettings(
                Math.max(2, config.getInt("party.default-max-size", 5)),
                Math.max(2, config.getInt("party.max-size-cap", 20)),
                Math.max(5, config.getInt("party.invite-expire-seconds", 60)),
                Math.max(10, config.getInt("party.offline-timeout-seconds", 300)),
                pattern,
                config.getBoolean("party.default-friendly-fire", false),
                config.getBoolean("party.allow-friendly-fire-toggle", true),
                config.getBoolean("party.allow-open-parties", true),
                config.getBoolean("teleport.enabled", true),
                config.getInt("teleport.delay-seconds", -1),
                Math.max(0, config.getInt("teleport.cooldown-seconds", 10)),
                config.getBoolean("chat.enabled", true),
                config.getBoolean("party.disband-when-alone", true),
                config.getBoolean("party.pass-leader-when-offline", true),
                config.getInt("party.invite-range", 0));
    }
}
