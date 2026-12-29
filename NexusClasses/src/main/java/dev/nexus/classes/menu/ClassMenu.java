package dev.nexus.classes.menu;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.classes.ClassDef;
import dev.nexus.classes.ClassService;
import dev.nexus.classes.NexusClasses;
import dev.nexus.classes.PlayerClass;
import dev.nexus.classes.command.ClassCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The player's own class page: level, the loadout slots (left click casts, right click chooses the ability, shift click
 * selects the slot used by sneak plus swap hands) and the specialisations once the level allows them.
 */
public final class ClassMenu extends Menu {

    private static final char[] SLOT_CHARS = {'1', '2', '3', '4', '5'};
    private static final char[] SPEC_CHARS = {'p', 'q', 'r'};

    private final NexusClasses plugin;
    private final MenuTemplate template;

    public ClassMenu(NexusClasses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("class")));
    }

    private ClassMenu(NexusClasses plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        ClassService svc = plugin.service();
        ClassDef def = viewer == null ? null : svc.classOf(viewer.getUniqueId());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("choose", c -> new PickerMenu(plugin).parent(this).open(c.player()));
        if (def == null) {
            template.apply(this, svc.placeholders(viewer), actions);
            for (int slot : template.slots('I')) {
                set(slot, template.item("no-class", Placeholders.create()), null);
            }
            return;
        }
        PlayerClass.Progress p = svc.data(viewer.getUniqueId()).current();
        Placeholders base = svc.placeholders(viewer).parsed("description", def.description());
        actions.put("abilities", c -> new AbilityListMenu(plugin, -1).parent(this).open(c.player()));
        template.apply(this, base, actions);
        for (int slot : template.slots('I')) {
            set(slot, ItemBuilder.retype(template.item("info-item", base), def.icon()), null);
        }
        int selected = svc.selected(viewer.getUniqueId());
        for (int i = 0; i < svc.settings().loadoutSlots(); i++) {
            int index = i;
            ClassDef.AbilityDef a = svc.inSlot(viewer.getUniqueId(), i);
            long cd = a == null ? 0 : svc.cooldownLeft(viewer, def, a);
            Placeholders ph = Placeholders.create().add("slot", i + 1).parsed("ability", a == null ? template.text("slot-empty", "Empty") : a.name())
                    .parsed("description", a == null ? "" : a.description())
                    .parsed("state", cd > 0 ? plugin.nexus().time().formatMillis(cd) : template.text("slot-ready", "Ready"))
                    .parsed("marker", index == selected ? template.text("slot-selected", "<#5CE1A0>Selected for sneak + swap hands") : "");
            ItemStack stack = ItemBuilder.retype(template.item(a == null ? "slot-empty-item" : "slot-item", ph), a == null ? Material.LIGHT_GRAY_STAINED_GLASS_PANE : Material.NETHER_STAR);
            if (index == selected) {
                stack = ItemBuilder.from(stack).glow(true).build();
            }
            for (int target : template.slots(SLOT_CHARS[i])) {
                set(target, stack, MenuItem.clicks(c -> {
                    if (c.isShift()) {
                        svc.select(c.player(), index);
                        refresh();
                    } else if (c.isRight()) {
                        new AbilityListMenu(plugin, index).parent(this).open(c.player());
                    } else {
                        plugin.listener().report(c.player(), svc.cast(c.player(), index));
                        refresh();
                    }
                }, ClickType.RIGHT, ClickType.SHIFT_LEFT));
            }
        }
        int n = 0;
        for (ClassDef.SpecDef spec : def.specs().values()) {
            if (n >= SPEC_CHARS.length) {
                break;
            }
            boolean open = p.level >= def.specLevel();
            boolean chosen = spec.id().equals(p.spec);
            Placeholders ph = Placeholders.create().parsed("spec", spec.name()).parsed("description", spec.description()).add("spec_level", def.specLevel())
                    .parsed("state", chosen ? template.text("spec-chosen", "<#5CE1A0>Chosen") : open ? template.text("spec-open", "Click to choose") : template.text("spec-locked", "Unlocks at level <spec_level>").replace("<spec_level>", String.valueOf(def.specLevel())))
                    .add("cost", p.spec.isEmpty() ? "0" : plugin.nexus().economy().format(svc.settings().specChangeCost()));
            ItemStack stack = template.item("spec-item", ph);
            if (chosen) {
                stack = ItemBuilder.from(stack).glow(true).build();
            }
            for (int target : template.slots(SPEC_CHARS[n])) {
                set(target, stack, open && !chosen ? c -> ConfirmMenu.builder(plugin)
                        .question(plugin.messages().text("confirm.spec", "Take the <spec> specialisation?", c.player()))
                        .placeholders(Placeholders.create().parsed("spec", spec.name()).add("cost", p.spec.isEmpty() ? "0" : plugin.nexus().economy().format(svc.settings().specChangeCost())))
                        .parent(this).onConfirm(pl -> ClassCommands.report(plugin, pl, svc.chooseSpec(pl, spec.id(), false), spec.name())).open(c.player()) : null);
            }
            n++;
        }
    }
}
