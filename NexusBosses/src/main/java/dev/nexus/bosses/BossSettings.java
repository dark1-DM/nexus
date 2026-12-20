package dev.nexus.bosses;

import dev.nexus.core.config.ConfigFile;

public record BossSettings(int tickTicks, int maxFights, int maxZones, int saveLedgerSeconds, int respawnCheckSeconds, int reconcileSeconds,
                           int lostRespawnSeconds, int keepKillsDays, int announceTop, boolean deliverOnJoin, boolean broadcastSpawn,
                           boolean broadcastKill, String notificationsCategory, String discordChannel) {

    public static BossSettings from(ConfigFile c) {
        return new BossSettings(Math.max(2, c.getInt("fight.tick-ticks", 10)), Math.max(1, c.getInt("fight.max-fights", 6)),
                Math.max(1, c.getInt("fight.max-zones-per-boss", 6)), Math.max(1, c.getInt("fight.save-ledger-seconds", 10)),
                Math.max(1, c.getInt("respawn.check-seconds", 5)), Math.max(5, c.getInt("respawn.reconcile-seconds", 30)),
                Math.max(1, c.getInt("respawn.lost-respawn-seconds", 20)), Math.max(1, c.getInt("respawn.keep-kills-days", 90)),
                Math.max(1, c.getInt("rewards.announce-top", 3)), c.getBoolean("rewards.deliver-on-join", true),
                c.getBoolean("announce.broadcast-spawn", true), c.getBoolean("announce.broadcast-kill", true),
                c.getString("announce.notifications-category", "bosses"), c.getString("announce.discord-channel", ""));
    }
}
