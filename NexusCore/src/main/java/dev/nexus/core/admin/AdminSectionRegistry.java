package dev.nexus.core.admin;

import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Sections plugins add to the NexusAdmin hub. Sections the viewer lacks permission for are hidden. @since API 10 */
public final class AdminSectionRegistry {

    private final Map<String, AdminSection> sections = new ConcurrentHashMap<>();

    /** Adds or replaces a section with the same id from the same owner; false if another plugin owns the id. */
    public boolean register(AdminSection section) {
        AdminSection prev = sections.putIfAbsent(section.id(), section);
        if (prev == null) {
            return true;
        }
        if (prev.owner().equals(section.owner())) {
            sections.put(section.id(), section);
            return true;
        }
        return false;
    }

    public void unregisterAll(String owner) {
        sections.values().removeIf(s -> s.owner().equals(owner));
    }

    /** Sections {@code viewer} may open, sorted by title. */
    public List<AdminSection> visibleTo(Player viewer) {
        List<AdminSection> out = new ArrayList<>();
        for (AdminSection s : sections.values()) {
            if (s.permission() == null || s.permission().isBlank() || viewer.hasPermission(s.permission())) {
                out.add(s);
            }
        }
        out.sort(Comparator.comparing(AdminSection::title, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    public List<AdminSection> all() {
        List<AdminSection> out = new ArrayList<>(sections.values());
        out.sort(Comparator.comparing(AdminSection::id));
        return out;
    }
}
