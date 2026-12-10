package dev.nexus.mobs;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;

import java.lang.reflect.Method;
import java.util.Optional;

/**
 * Read-only look at MythicMobs: which Mythic mob type an entity is. Uses reflection so NexusMobs needs no MythicMobs jar and keeps
 * working when it is absent. Nothing here spawns, changes or removes a Mythic mob.
 */
public final class MythicBridge {

    private Object manager;
    private Method getActiveMob;
    private Method getTypeName;
    private boolean checked;

    public boolean available() {
        resolve();
        return manager != null;
    }

    /** The Mythic mob type id of an entity, or empty when it is not a Mythic mob or MythicMobs is not installed. */
    public Optional<String> typeOf(Entity entity) {
        resolve();
        if (manager == null) {
            return Optional.empty();
        }
        try {
            Object result = getActiveMob.invoke(manager, entity.getUniqueId());
            if (result instanceof Optional<?> opt && opt.isPresent()) {
                Object active = opt.get();
                if (getTypeName == null) {
                    getTypeName = active.getClass().getMethod("getMobType");
                }
                return Optional.ofNullable(String.valueOf(getTypeName.invoke(active)));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private void resolve() {
        if (checked) {
            return;
        }
        checked = true;
        var plugin = Bukkit.getPluginManager().getPlugin("MythicMobs");
        if (plugin == null || !plugin.isEnabled()) {
            return;
        }
        try {
            Class<?> main = Class.forName("io.lumine.mythic.bukkit.MythicBukkit", true, plugin.getClass().getClassLoader());
            Object inst = main.getMethod("inst").invoke(null);
            manager = main.getMethod("getMobManager").invoke(inst);
            getActiveMob = manager.getClass().getMethod("getActiveMob", java.util.UUID.class);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            manager = null;
        }
    }

    /** Forget what was found, for a reload. */
    public void reset() {
        checked = false;
        manager = null;
        getActiveMob = null;
        getTypeName = null;
    }
}
