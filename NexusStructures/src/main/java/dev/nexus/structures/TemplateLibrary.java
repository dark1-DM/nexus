package dev.nexus.structures;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** The template folder: {@code <id>.nxs} (blocks) with an optional {@code <id>.yml} (settings). */
public final class TemplateLibrary {

    public static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,47}");

    /** A template as read from disk. */
    public record Loaded(String id, Template template, TemplateMeta meta, String hash, File file) {
    }

    private final File folder;
    private final Logger log;
    private final Map<String, Loaded> loaded = new ConcurrentHashMap<>();

    public TemplateLibrary(File folder, Logger log) {
        this.folder = folder;
        this.log = log;
    }

    public File folder() {
        return folder;
    }

    /** Reads every template again. Files that are damaged or too big are skipped with a message and the rest still load. */
    public int reload(long maxVolume) {
        Map<String, Loaded> next = new ConcurrentHashMap<>();
        File[] files = folder.listFiles((d, n) -> n.endsWith(".nxs"));
        if (files != null) {
            for (File f : files) {
                String id = f.getName().substring(0, f.getName().length() - 4);
                if (!ID.matcher(id).matches()) {
                    log.warning("Skipping template file " + f.getName() + ": the name may only have lower-case letters, digits, - and _.");
                    continue;
                }
                try {
                    next.put(id, read(id, f, maxVolume));
                } catch (IOException | RuntimeException e) {
                    log.warning("Could not load template " + id + ": " + e.getMessage());
                }
            }
        }
        loaded.clear();
        loaded.putAll(next);
        return next.size();
    }

    private Loaded read(String id, File f, long maxVolume) throws IOException {
        byte[] bytes = Files.readAllBytes(f.toPath());
        Template t = Template.decode(bytes, maxVolume);
        TemplateMeta meta = TemplateMeta.load(id, new File(folder, id + ".yml"));
        return new Loaded(id, t, meta, sha256(bytes), f);
    }

    public Loaded get(String id) {
        return id == null ? null : loaded.get(id.toLowerCase(Locale.ROOT));
    }

    public List<Loaded> all() {
        List<Loaded> out = new ArrayList<>(loaded.values());
        out.sort(Comparator.comparing(Loaded::id));
        return out;
    }

    public int size() {
        return loaded.size();
    }

    /** Writes a template (and its settings) and makes it available. The data goes to a temporary file first, so a crash cannot leave half a template. */
    public Loaded save(String id, Template template, TemplateMeta meta) throws IOException {
        if (!ID.matcher(id).matches()) {
            throw new IOException("template ids may only have lower-case letters, digits, - and _ (up to 48 characters)");
        }
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("could not create " + folder);
        }
        byte[] bytes = template.encode();
        File tmp = new File(folder, id + ".nxs.tmp");
        Files.write(tmp.toPath(), bytes);
        File target = new File(folder, id + ".nxs");
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        File yml = new File(folder, id + ".yml");
        YamlConfiguration y = meta.toYaml();
        y.save(yml);
        Loaded l = new Loaded(id, template, meta, sha256(bytes), target);
        loaded.put(id, l);
        return l;
    }

    public boolean delete(String id) {
        Loaded l = loaded.remove(id);
        if (l == null) {
            return false;
        }
        boolean ok = l.file().delete();
        new File(folder, id + ".yml").delete();
        return ok;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

}
