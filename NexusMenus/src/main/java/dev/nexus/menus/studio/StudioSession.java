package dev.nexus.menus.studio;

import dev.nexus.menus.MenuTemplate;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * One administrator's work on one menu: the saved state, the draft being edited and the undo and redo history.
 * Nothing reaches disk until {@link StudioEditor#save}.
 */
public final class StudioSession {

    /** Steps kept for undo. */
    public static final int HISTORY = 50;

    private final MenuRegistry.Entry entry;
    private MenuCustomization saved;
    private MenuCustomization draft;
    private final Deque<MenuCustomization> undo = new ArrayDeque<>();
    private final Deque<MenuCustomization> redo = new ArrayDeque<>();
    private int rowOffset;

    public StudioSession(MenuRegistry.Entry entry, MenuCustomization stored) {
        this.entry = entry;
        this.saved = stored == null ? MenuCustomization.EMPTY : stored;
        this.draft = this.saved;
    }

    public MenuRegistry.Entry entry() {
        return entry;
    }

    public MenuCustomization draft() {
        return draft;
    }

    /** Makes {@code next} the draft and remembers the previous one for undo. Equal drafts are not recorded. */
    public void change(MenuCustomization next) {
        if (next.equals(draft)) {
            return;
        }
        undo.push(draft);
        while (undo.size() > HISTORY) {
            undo.removeLast();
        }
        redo.clear();
        draft = next;
    }

    public boolean undo() {
        if (undo.isEmpty()) {
            return false;
        }
        redo.push(draft);
        draft = undo.pop();
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) {
            return false;
        }
        undo.push(draft);
        draft = redo.pop();
        return true;
    }

    public int undoSteps() {
        return undo.size();
    }

    public int redoSteps() {
        return redo.size();
    }

    public boolean dirty() {
        return !draft.equals(saved);
    }

    /** Marks the current draft as written to disk. */
    public void markSaved() {
        saved = draft;
    }

    public int rowOffset() {
        return rowOffset;
    }

    public void rowOffset(int offset) {
        this.rowOffset = Math.max(0, offset);
    }

    /** The menu as the draft would show it. */
    public MenuTemplate preview() {
        return MenuTemplate.preview(entry.section(), draft);
    }
}
