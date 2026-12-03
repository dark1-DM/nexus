package dev.nexus.discord;

/**
 * Where one configured channel goes: a DiscordSRV game channel name or channel id, and/or a webhook URL. The webhook
 * URL is a secret: {@link #toString()} never shows it.
 */
public record Target(String name, String discordsrv, String webhook) {

    public boolean hasDiscordSrv() {
        return discordsrv != null && !discordsrv.isBlank();
    }

    public boolean hasWebhook() {
        return webhook != null && !webhook.isBlank();
    }

    @Override
    public String toString() {
        return "Target[" + name + ", discordsrv=" + discordsrv + ", webhook=" + (hasWebhook() ? "(set)" : "(none)") + "]";
    }
}
