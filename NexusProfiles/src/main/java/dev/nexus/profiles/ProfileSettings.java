package dev.nexus.profiles;

import dev.nexus.core.config.ConfigFile;

/** Values from config.yml. */
public record ProfileSettings(int bioMax, Privacy defaultPrivacy, int showcaseSlots) {

    public static ProfileSettings from(ConfigFile f) {
        return new ProfileSettings(Math.max(10, Math.min(250, f.getInt("bio-max-length", 100))),
                Privacy.parse(f.getString("default-privacy", "public"), Privacy.PUBLIC), Math.max(0, Math.min(5, f.getInt("showcase-slots", 3))));
    }
}
