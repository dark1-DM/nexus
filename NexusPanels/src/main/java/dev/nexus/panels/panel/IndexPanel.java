package dev.nexus.panels.panel;

import dev.nexus.core.message.Placeholders;
import dev.nexus.panels.NexusPanels;
import dev.nexus.panels.PanelMenu;

/** The list of panels (/panels). Each button only works for players who may open that panel; staff panels are hidden from everybody else. */
public final class IndexPanel extends PanelMenu {

    public IndexPanel(NexusPanels plugin) {
        super(plugin, "index", null);
    }

    @Override
    protected Placeholders values() {
        return Placeholders.create();
    }
}
