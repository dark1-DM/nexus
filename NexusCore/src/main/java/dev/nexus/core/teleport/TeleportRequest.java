package dev.nexus.core.teleport;

/**
 * Options for one teleport.
 *
 * @param delaySeconds     warm-up before teleporting (0 = instant)
 * @param cancelOnMove     cancel if the player changes block during the warm-up
 * @param cancelOnDamage   cancel if the player takes damage during the warm-up
 * @param checkSafe        refuse destinations where the player would suffocate or fall into the void/lava
 * @param bypassPermission players with this permission skip the warm-up (may be null)
 * @param reason           short identifier passed to blockers and events, e.g. {@code "home"}
 */
public record TeleportRequest(int delaySeconds, boolean cancelOnMove, boolean cancelOnDamage, boolean checkSafe,
                              String bypassPermission, String reason) {

    public static TeleportRequest instant(String reason) {
        return new TeleportRequest(0, false, false, false, null, reason);
    }

    public TeleportRequest withDelay(int seconds) {
        return new TeleportRequest(seconds, cancelOnMove, cancelOnDamage, checkSafe, bypassPermission, reason);
    }

    public TeleportRequest withReason(String newReason) {
        return new TeleportRequest(delaySeconds, cancelOnMove, cancelOnDamage, checkSafe, bypassPermission, newReason);
    }
}
