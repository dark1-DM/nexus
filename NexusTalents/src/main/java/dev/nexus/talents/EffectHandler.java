package dev.nexus.talents;

import org.bukkit.entity.Player;

/**
 * An effect type another plugin adds ({@link TalentService#registerEffect}). Both calls must be safe to repeat: {@code apply} is called with
 * the full current rank every time the effect is (re)applied, {@code remove} when the rank drops to zero or the tree is reset.
 */
public interface EffectHandler {

    /** @param fresh true when the player just spent a point, false when the effect is only restored (join, respawn, reload) */
    void apply(Player player, Tree tree, Tree.Node node, Tree.Effect effect, int rank, boolean fresh);

    void remove(Player player, Tree tree, Tree.Node node, Tree.Effect effect);
}
