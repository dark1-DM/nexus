package dev.nexus.pets.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.pets.NexusPets;
import dev.nexus.pets.PetData;
import dev.nexus.pets.PetService;
import dev.nexus.pets.PetSpecies;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The stable: every pet the player owns. Left click calls or sends home, right click opens the pet. */
public final class PetsMenu extends PaginatedMenu {

    private final NexusPets plugin;
    private final MenuTemplate template;

    public PetsMenu(NexusPets plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("stable")));
    }

    private PetsMenu(NexusPets plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    public static Placeholders describe(NexusPets plugin, PetData pet) {
        PetService s = plugin.service();
        PetSpecies sp = s.catalog().get(pet.species);
        long need = s.settings().xpFor(pet.level);
        boolean max = pet.level >= s.settings().maxLevel();
        String state = pet.downedUntil > System.currentTimeMillis() ? "<#FF6B6B>Recovering" : s.active(pet.owner).filter(p -> p.id == pet.id).isPresent() ? "<#5CE1A0>Out" : "<gray>At home";
        return Placeholders.create().add("name", pet.name).add("species", sp == null ? pet.species : sp.name().replaceAll("<[^>]*>", "")).add("level", pet.level)
                .add("xp", max ? "max" : pet.xp + "/" + need).add("happiness", pet.happiness).parsed("state", state).add("rarity", sp == null ? "" : sp.rarity());
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        PetService s = plugin.service();
        for (PetData pet : s.sortedByLevel(viewer.getUniqueId())) {
            PetSpecies sp = s.catalog().get(pet.species);
            var stack = ItemBuilder.retype(template.item("pet-item", describe(plugin, pet)), sp == null ? org.bukkit.Material.BONE : sp.icon());
            out.add(MenuItem.of(stack, MenuItem.clicks(c -> {
                if (c.type() == ClickType.RIGHT) {
                    new PetMenu(plugin, pet).parent(this).open(c.player());
                    return;
                }
                boolean isOut = s.active(c.player().getUniqueId()).filter(p -> p.id == pet.id).isPresent();
                if (isOut) {
                    s.dismiss(c.player().getUniqueId(), true);
                } else {
                    PetService.Result r = s.summon(c.player(), pet);
                    if (r != PetService.Result.OK) {
                        plugin.messages().send(c.player(), "summon." + r.name().toLowerCase());
                    }
                }
                refresh();
            }, ClickType.RIGHT)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Player viewer = viewer();
        PetService s = plugin.service();
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("slot", c -> {
            s.buySlot(c.player()).thenAccept(ok -> org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                plugin.messages().send(c.player(), ok ? "slot.bought" : "slot.failed");
                refresh();
            }));
        });
        actions.put("mode", c -> {
            s.setMode(c.player(), s.mode(c.player().getUniqueId()).next());
            refresh();
        });
        actions.put("home", c -> {
            s.dismiss(c.player().getUniqueId(), true);
            refresh();
        });
        Placeholders ph = Placeholders.create();
        if (viewer != null) {
            ph.add("used", s.owned(viewer.getUniqueId()).size()).add("limit", s.stableLimit(viewer)).add("mode", s.mode(viewer.getUniqueId()).key())
                    .add("cost", (long) s.slotCost(viewer.getUniqueId()));
        }
        template.apply(this, ph, actions);
    }
}
