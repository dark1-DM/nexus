package dev.nexus.pets.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.pets.NexusPets;
import dev.nexus.pets.PetData;
import dev.nexus.pets.PetService;
import dev.nexus.pets.PetSpecies;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** One pet: call it, rename it, change its look, evolve it, send it away for good. */
public final class PetMenu extends Menu {

    private final NexusPets plugin;
    private final MenuTemplate template;
    private final PetData pet;

    public PetMenu(NexusPets plugin, PetData pet) {
        this(plugin, pet, MenuTemplate.from(plugin.menus().getSection("pet")));
    }

    private PetMenu(NexusPets plugin, PetData pet, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("name", pet.name)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.pet = pet;
        template.configure(this);
    }

    @Override
    protected void render() {
        PetService s = plugin.service();
        PetSpecies sp = s.catalog().get(pet.species);
        if (sp == null) {
            return;
        }
        Placeholders ph = PetsMenu.describe(plugin, pet).parsed("ability", sp.ability() == null ? "<gray>none" : "<white>" + sp.ability().name() + " <dark_gray>(level "
                + sp.ability().minLevel() + ")").parsed("evolve", sp.evolution() == null ? "<gray>does not evolve" : s.canEvolve(pet) ? "<#5CE1A0>ready" : "<gray>at level " + sp.evolution().level())
                .add("cost", sp.evolution() == null ? 0 : (long) sp.evolution().cost());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("call", c -> {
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
        });
        actions.put("rename", c -> {
            Player p = c.player();
            p.closeInventory();
            plugin.nexus().chatInput().request(p, plugin.messages().text("rename.prompt", "Type the new name.", p)).thenAccept(input -> org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (input.isEmpty()) {
                    return;
                }
                plugin.messages().send(p, s.rename(p, pet, input.get()) ? "rename.ok" : "rename.bad", Placeholders.of("name", input.get()));
            }));
        });
        actions.put("skin", c -> {
            if (!s.nextSkin(c.player(), pet)) {
                plugin.messages().send(c.player(), "skin.none");
            }
            refresh();
        });
        actions.put("mode", c -> {
            s.setMode(c.player(), s.mode(c.player().getUniqueId()).next());
            refresh();
        });
        actions.put("ability", c -> {
            PetService.AbilityResult r = s.useAbility(c.player());
            plugin.messages().send(c.player(), "ability." + r.name().toLowerCase());
        });
        actions.put("evolve", c -> {
            PetService.EvolveResult r = s.evolve(c.player(), pet);
            plugin.messages().send(c.player(), "evolve." + r.name().toLowerCase());
            refresh();
        });
        actions.put("release", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.release", "Release <name> for good?", c.player()))
                .placeholders(Placeholders.of("name", pet.name)).parent(this).onConfirm(p -> s.release(p, pet.id).thenAccept(ok -> org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                    plugin.messages().send(p, "released", Placeholders.of("name", pet.name));
                    new PetsMenu(plugin).open(p);
                }))).open(c.player()));
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.retype(template.item("info-item", ph), sp.icon() == null ? Material.BONE : sp.icon()), null);
        }
    }
}
