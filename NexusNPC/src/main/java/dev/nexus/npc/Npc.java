package dev.nexus.npc;

import dev.nexus.core.util.StoredLocation;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.List;

/** An NPC definition. The entity that shows it is created by {@link NpcService}. Main thread only. */
public final class Npc {

    public enum Kind { PLAYER, MOB }

    public enum Animation { NONE, SWING, SWING_OFFHAND, SNEAK }

    private final String id;
    private Kind kind = Kind.PLAYER;
    private EntityType mobType = EntityType.VILLAGER;
    private StoredLocation location;
    private String displayName;
    /** For player NPCs: a player name, or {@code texture:<value>:<signature>}; empty keeps the default skin. */
    private String skin = "";
    private String permission = "";
    private boolean lookAtPlayers = true;
    private Animation animation = Animation.NONE;
    private int animationSeconds = 5;
    private boolean enabled = true;
    private String citizensId = "";
    private final String[] gear = new String[]{"", "", "", "", ""};
    private final List<String> actions = new ArrayList<>();

    public static final int HAND = 0, HEAD = 1, CHEST = 2, LEGS = 3, FEET = 4;

    public Npc(String id, StoredLocation location, String displayName) {
        this.id = id;
        this.location = location;
        this.displayName = displayName;
    }

    public String id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    public void kind(Kind kind) {
        this.kind = kind;
    }

    public EntityType mobType() {
        return mobType;
    }

    public void mobType(EntityType type) {
        this.mobType = type;
    }

    public StoredLocation location() {
        return location;
    }

    public void location(StoredLocation location) {
        this.location = location;
    }

    public String displayName() {
        return displayName;
    }

    public void displayName(String name) {
        this.displayName = name;
    }

    public String skin() {
        return skin;
    }

    public void skin(String skin) {
        this.skin = skin == null ? "" : skin;
    }

    public String permission() {
        return permission;
    }

    public void permission(String permission) {
        this.permission = permission == null ? "" : permission;
    }

    public boolean lookAtPlayers() {
        return lookAtPlayers;
    }

    public void lookAtPlayers(boolean look) {
        this.lookAtPlayers = look;
    }

    public Animation animation() {
        return animation;
    }

    public void animation(Animation animation) {
        this.animation = animation;
    }

    public int animationSeconds() {
        return animationSeconds;
    }

    public void animationSeconds(int seconds) {
        this.animationSeconds = Math.max(1, Math.min(3600, seconds));
    }

    public boolean enabled() {
        return enabled;
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** Id of a Citizens NPC whose clicks run this NPC's actions too; empty for none. */
    public String citizensId() {
        return citizensId;
    }

    public void citizensId(String id) {
        this.citizensId = id == null ? "" : id;
    }

    /** Material names for hand, head, chest, legs, feet; empty means nothing. */
    public String[] gear() {
        return gear;
    }

    public List<String> actions() {
        return actions;
    }
}
