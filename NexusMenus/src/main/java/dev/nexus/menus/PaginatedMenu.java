package dev.nexus.menus;

import net.kyori.adventure.text.Component;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/**
 * A menu that spreads a list of entries over pages. Subclasses supply the entries and the slots
 * used for them; navigation is usually wired through {@link MenuTemplate} actions
 * {@code previous-page} and {@code next-page}.
 */
public abstract class PaginatedMenu extends Menu {

    private int page;
    private String search;

    protected PaginatedMenu(Plugin owner, Component title, int rows) {
        super(owner, title, rows);
    }

    /** Slots that hold entries, in display order. */
    protected abstract List<Integer> contentSlots();

    /** All entries across all pages. */
    protected abstract List<MenuItem> entries();

    /** Draws everything except the entries (borders, buttons). Called before entries are placed. */
    protected abstract void renderFrame();

    /** Item to show when there are no entries at all (may return null). */
    protected MenuItem emptyItem() {
        return null;
    }

    /**
     * Entries of the frame being drawn. {@link #entries()} can be expensive (items with parsed lore) and the frame asks for
     * the page count more than once, so it is built once per render.
     */
    private List<MenuItem> frameEntries;

    private List<MenuItem> currentEntries() {
        List<MenuItem> held = frameEntries;
        return held != null ? held : entries();
    }

    @Override
    protected final void render() {
        List<MenuItem> all = entries();
        frameEntries = all;
        try {
            draw(all);
        } finally {
            frameEntries = null;
        }
    }

    private void draw(List<MenuItem> all) {
        List<Integer> slots = contentSlots();
        int perPage = Math.max(1, slots.size());
        int maxPage = Math.max(0, (all.size() - 1) / perPage);
        if (page > maxPage) {
            page = maxPage;
        }
        renderFrame();
        int start = page * perPage;
        for (int i = 0; i < slots.size(); i++) {
            int index = start + i;
            set(slots.get(i), index < all.size() ? all.get(index) : null);
        }
        if (all.isEmpty() && !slots.isEmpty()) {
            MenuItem empty = emptyItem();
            if (empty != null) {
                set(slots.get(Math.min(slots.size() - 1, slots.size() / 2)), empty);
            }
        }
    }

    public int page() {
        return page;
    }

    public int pageCount() {
        int perPage = Math.max(1, contentSlots().size());
        return Math.max(1, (currentEntries().size() + perPage - 1) / perPage);
    }

    public boolean hasPrevious() {
        return page > 0;
    }

    public boolean hasNext() {
        return page + 1 < pageCount();
    }

    public void previousPage() {
        if (hasPrevious()) {
            page--;
            refresh();
        }
    }

    public void nextPage() {
        if (hasNext()) {
            page++;
            refresh();
        }
    }

    public void setPage(int page) {
        this.page = Math.max(0, page);
    }

    // ------------------------------------------------------------------ search widget (Stage 5)

    /** Menus that filter their entries by {@link #search()} return true; the {@code search} button then shows. */
    public boolean searchable() {
        return false;
    }

    /** The current search text, or null. */
    public String search() {
        return search;
    }

    /** Sets (or with null/blank clears) the search and goes back to the first page. */
    public void search(String query) {
        this.search = query == null || query.isBlank() ? null : query.trim();
        this.page = 0;
    }

    /**
     * True when there is no search, or when every word of it appears in one of the fields (case and colour codes
     * ignored). Menus call this while building {@link #entries()}.
     */
    protected boolean matches(String... fields) {
        if (search == null) {
            return true;
        }
        StringBuilder all = new StringBuilder();
        for (String f : fields) {
            if (f != null) {
                all.append(' ').append(f.toLowerCase(java.util.Locale.ROOT));
            }
        }
        String haystack = all.toString().replaceAll("<[^>]*>|[&\u00a7][0-9a-fk-or]", "");
        for (String word : search.toLowerCase(java.util.Locale.ROOT).split("\\s+")) {
            if (!word.isEmpty() && !haystack.contains(word)) {
                return false;
            }
        }
        return true;
    }

    protected static List<Integer> range(int fromInclusive, int toInclusive) {
        List<Integer> out = new ArrayList<>();
        for (int i = fromInclusive; i <= toInclusive; i++) {
            out.add(i);
        }
        return out;
    }
}
