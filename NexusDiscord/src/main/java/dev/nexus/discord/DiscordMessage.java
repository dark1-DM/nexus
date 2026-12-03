package dev.nexus.discord;

import java.time.Instant;
import java.util.List;

/**
 * A message for Discord: text and/or one embed, plus (webhooks only) the sender name and avatar to show.
 * Already cut to Discord's length limits.
 */
public record DiscordMessage(String content, Embed embed, String username, String avatarUrl) {

    /** One field of an embed. */
    public record Field(String name, String value, boolean inline) {
    }

    /** An embed. Empty strings mean "not set"; color is 0xRRGGBB or -1. */
    public record Embed(String title, String description, String url, int color, String authorName, String authorIcon,
                        String authorUrl, String thumbnail, String image, List<Field> fields, String footer,
                        String footerIcon, Instant timestamp) {

        public boolean isEmpty() {
            return title.isEmpty() && description.isEmpty() && authorName.isEmpty() && fields.isEmpty()
                    && image.isEmpty() && thumbnail.isEmpty() && footer.isEmpty();
        }
    }

    public boolean isEmpty() {
        return (content == null || content.isBlank()) && (embed == null || embed.isEmpty());
    }

    public DiscordMessage withSender(String name, String avatar) {
        return new DiscordMessage(content, embed, name, avatar);
    }
}
