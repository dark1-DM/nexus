package dev.nexus.claims.hook;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimFlag;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.TrustLevel;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Imports GriefPrevention claims from its data files ({@code plugins/GriefPreventionData/ClaimData/<id>.yml}).
 * GriefPrevention claims are rectangles; each becomes a Nexus claim of every chunk the rectangle touches. Builders,
 * Containers, Accessors and Managers become trusted players at the same level; "public" entries turn on
 * public-access / public-containers. Claims without an owner become server claims. Subdivisions are not imported
 * (their parent claim is). Chunks that are already claimed are left alone, and every imported GriefPrevention claim
 * id is remembered so running the import again never duplicates a claim. The files are only read.
 */
public final class GriefPreventionImporter {

    public static final String SOURCE = "griefprevention";

    /** One GriefPrevention claim as read from its file. */
    public record GpClaim(String id, String world, int x1, int z1, int x2, int z2, UUID owner, long parentId,
                          Map<UUID, TrustLevel> trust, boolean publicAccess, boolean publicContainers) {

        Set<ChunkPos> chunks() {
            Set<ChunkPos> out = new LinkedHashSet<>();
            for (int cx = Math.floorDiv(Math.min(x1, x2), 16); cx <= Math.floorDiv(Math.max(x1, x2), 16); cx++) {
                for (int cz = Math.floorDiv(Math.min(z1, z2), 16); cz <= Math.floorDiv(Math.max(z1, z2), 16); cz++) {
                    out.add(new ChunkPos(world, cx, cz));
                }
            }
            return out;
        }

        long chunkCount() {
            long w = Math.floorDiv(Math.max(x1, x2), 16) - Math.floorDiv(Math.min(x1, x2), 16) + 1L;
            long h = Math.floorDiv(Math.max(z1, z2), 16) - Math.floorDiv(Math.min(z1, z2), 16) + 1L;
            return w * h;
        }
    }

    /** What an import did (or, for a dry run, would do). */
    public static final class Report {
        public int found;
        public int imported;
        public int chunks;
        public int alreadyImported;
        public int subdivisions;
        public int tooLarge;
        public int noFreeChunks;
        public int unreadable;
        public final Set<String> unknownWorlds = new LinkedHashSet<>();
    }

    private final NexusClaims plugin;

    public GriefPreventionImporter(NexusClaims plugin) {
        this.plugin = plugin;
    }

    public File dataFolder() {
        String path = plugin.settingsFile().getString("compatibility.griefprevention.claim-data-folder",
                "plugins/GriefPreventionData/ClaimData");
        File f = new File(path);
        return f.isAbsolute() ? f : new File(plugin.getServer().getWorldContainer(), path);
    }

    /** Reads every claim file off the main thread. */
    public CompletableFuture<List<GpClaim>> read(File folder, Report report) {
        return CompletableFuture.supplyAsync(() -> {
            List<GpClaim> out = new ArrayList<>();
            File[] files = folder.listFiles((dir, name) -> name.endsWith(".yml"));
            if (files == null) {
                return out;
            }
            for (File file : files) {
                try {
                    GpClaim c = parse(file.getName().substring(0, file.getName().length() - 4),
                            YamlConfiguration.loadConfiguration(file));
                    if (c == null) {
                        report.unreadable++;
                    } else {
                        out.add(c);
                    }
                } catch (RuntimeException e) {
                    report.unreadable++;
                    plugin.getLogger().warning("Could not read GriefPrevention claim " + file.getName() + ": " + e.getMessage());
                }
            }
            out.sort((a, b) -> compareIds(a.id(), b.id()));
            return out;
        });
    }

    private static int compareIds(String a, String b) {
        try {
            return Long.compare(Long.parseLong(a), Long.parseLong(b));
        } catch (NumberFormatException e) {
            return a.compareTo(b);
        }
    }

    static GpClaim parse(String id, YamlConfiguration y) {
        int[] lo = corner(y.getString("Lesser Boundary Corner"));
        int[] hi = corner(y.getString("Greater Boundary Corner"));
        String world = worldOf(y.getString("Lesser Boundary Corner"));
        if (lo == null || hi == null || world == null) {
            return null;
        }
        String ownerText = y.getString("Owner", "").trim();
        UUID owner = null;
        if (!ownerText.isEmpty()) {
            try {
                owner = UUID.fromString(ownerText);
            } catch (IllegalArgumentException e) {
                return null; // pre-UUID data
            }
        }
        Map<UUID, TrustLevel> trust = new LinkedHashMap<>();
        boolean[] pub = new boolean[2];
        // Lowest level first, so a player listed twice keeps the highest.
        read(y.getStringList("Accessors"), TrustLevel.ACCESS, trust, pub);
        read(y.getStringList("Containers"), TrustLevel.CONTAINER, trust, pub);
        read(y.getStringList("Builders"), TrustLevel.BUILD, trust, pub);
        read(y.getStringList("Managers"), TrustLevel.MANAGER, trust, pub);
        return new GpClaim(id, world, lo[0], lo[1], hi[0], hi[1], owner, y.getLong("Parent Claim ID", -1), trust, pub[0], pub[1]);
    }

    private static void read(List<String> entries, TrustLevel level, Map<UUID, TrustLevel> trust, boolean[] pub) {
        for (String e : entries) {
            String t = e.trim();
            if (t.equalsIgnoreCase("public")) {
                if (level == TrustLevel.ACCESS) {
                    pub[0] = true;
                } else if (level != TrustLevel.MANAGER) {
                    pub[1] = true; // containers or build for everyone: the closest Nexus flag is public containers
                }
                continue;
            }
            try {
                trust.put(UUID.fromString(t), level);
            } catch (IllegalArgumentException ignored) {
                // "[permission.node]" entries have no Nexus equivalent
            }
        }
    }

    private static String worldOf(String raw) {
        if (raw == null) {
            return null;
        }
        String[] p = raw.split(";");
        return p.length == 4 ? p[0].trim() : null;
    }

    private static int[] corner(String raw) {
        if (raw == null) {
            return null;
        }
        String[] p = raw.split(";");
        if (p.length != 4) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(p[1].trim()), Integer.parseInt(p[3].trim())};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Creates the Nexus claims (main thread). {@code alreadyImported} are GriefPrevention ids imported earlier. With
     * {@code dryRun} nothing is changed and the report says what would happen.
     */
    public Report apply(List<GpClaim> claims, Set<String> alreadyImported, boolean dryRun, Report report) {
        int maxChunks = Math.max(1, plugin.settingsFile().getInt("compatibility.griefprevention.max-chunks-per-claim", 1024));
        report.found = claims.size();
        Set<ChunkPos> takenInRun = new java.util.HashSet<>();
        for (GpClaim gp : claims) {
            if (gp.parentId() >= 0) {
                report.subdivisions++;
                continue;
            }
            if (alreadyImported.contains(gp.id())) {
                report.alreadyImported++;
                continue;
            }
            if (gp.chunkCount() > maxChunks) {
                report.tooLarge++;
                plugin.getLogger().warning("GriefPrevention claim " + gp.id() + " covers " + gp.chunkCount()
                        + " chunks (more than max-chunks-per-claim " + maxChunks + "); not imported.");
                continue;
            }
            if (plugin.getServer().getWorld(gp.world()) == null) {
                report.unknownWorlds.add(gp.world());
            }
            Set<ChunkPos> chunks = gp.chunks();
            if (dryRun) {
                chunks.removeIf(pos -> plugin.claims().claimAt(pos) != null || takenInRun.contains(pos));
                if (chunks.isEmpty()) {
                    report.noFreeChunks++;
                } else {
                    takenInRun.addAll(chunks);
                    report.imported++;
                    report.chunks += chunks.size();
                }
                continue;
            }
            Map<UUID, Claim.Member> members = new LinkedHashMap<>();
            gp.trust().forEach((uuid, level) -> members.put(uuid, new Claim.Member(uuid, name(uuid), level)));
            Map<ClaimFlag, Boolean> flags = new EnumMap<>(ClaimFlag.class);
            if (gp.publicAccess()) {
                flags.put(ClaimFlag.PUBLIC_ACCESS, true);
            }
            if (gp.publicContainers()) {
                flags.put(ClaimFlag.PUBLIC_CONTAINERS, true);
            }
            Claim c = plugin.claims().importClaim(gp.owner(), gp.owner() == null ? null : name(gp.owner()), null,
                    gp.world(), System.currentTimeMillis(), chunks, members, flags);
            if (c == null) {
                report.noFreeChunks++;
                continue;
            }
            report.imported++;
            report.chunks += c.chunks().size();
            plugin.claims().repository().markImported(SOURCE, gp.id(), c.id()).exceptionally(e -> {
                plugin.getLogger().warning("Could not remember imported GriefPrevention claim " + gp.id() + ": " + e.getMessage());
                return null;
            });
        }
        return report;
    }

    private String name(UUID uuid) {
        String n = plugin.getServer().getOfflinePlayer(uuid).getName();
        return n == null ? uuid.toString().substring(0, 8) : n;
    }
}
