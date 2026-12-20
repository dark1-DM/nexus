package dev.nexus.bosses;

import java.util.List;

/** Where boss news goes besides the chat of the players nearby: the NexusNotifications category and a NexusDiscord channel, when installed. */
public interface Announcer {

    void spawned(BossDefinition def, String where);

    void killed(BossDefinition def, List<Ranking.Entry> top, long durationMs);

    Announcer NONE = new Announcer() {
        @Override
        public void spawned(BossDefinition def, String where) {
        }

        @Override
        public void killed(BossDefinition def, List<Ranking.Entry> top, long durationMs) {
        }
    };
}
