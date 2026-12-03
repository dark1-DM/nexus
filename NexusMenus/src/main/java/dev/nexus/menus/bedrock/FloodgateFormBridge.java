package dev.nexus.menus.bedrock;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * {@link FormBridge} backed by the Floodgate API. Only loaded when Floodgate is installed, so servers without it never
 * touch the Floodgate or Cumulus classes. Floodgate answers forms on a network thread; results are moved to the main
 * thread before any menu code runs.
 */
final class FloodgateFormBridge implements FormBridge {

    private final Plugin plugin;

    FloodgateFormBridge(Plugin plugin) {
        this.plugin = plugin;
    }

    private void sync(Runnable task) {
        if (plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }

    @Override
    public boolean isBedrock(Player player) {
        return FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId());
    }

    @Override
    public boolean sendButtons(Player player, String title, String content, List<String> buttons, IntConsumer onClick, Runnable onClosed) {
        SimpleForm.Builder form = SimpleForm.builder().title(title).content(content);
        buttons.forEach(form::button);
        form.validResultHandler(response -> {
            int id = response.clickedButtonId();
            sync(() -> onClick.accept(id));
        });
        form.closedOrInvalidResultHandler(() -> sync(onClosed));
        return FloodgateApi.getInstance().sendForm(player.getUniqueId(), form);
    }

    @Override
    public boolean sendModal(Player player, String title, String content, String yes, String no, Consumer<Boolean> onAnswer, Runnable onClosed) {
        ModalForm.Builder form = ModalForm.builder().title(title).content(content).button1(yes).button2(no);
        form.validResultHandler(response -> {
            boolean first = response.clickedFirst();
            sync(() -> onAnswer.accept(first));
        });
        form.closedOrInvalidResultHandler(() -> sync(onClosed));
        return FloodgateApi.getInstance().sendForm(player.getUniqueId(), form);
    }

    @Override
    public boolean sendInput(Player player, String title, String label, String placeholder, Consumer<String> onInput, Runnable onClosed) {
        CustomForm.Builder form = CustomForm.builder().title(title).input(label, placeholder);
        form.validResultHandler(response -> {
            String text = response.asInput(0);
            sync(() -> onInput.accept(text == null ? "" : text));
        });
        form.closedOrInvalidResultHandler(() -> sync(onClosed));
        return FloodgateApi.getInstance().sendForm(player.getUniqueId(), form);
    }
}
