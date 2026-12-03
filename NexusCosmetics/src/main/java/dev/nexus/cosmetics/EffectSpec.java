package dev.nexus.cosmetics;

import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A particle effect from cosmetics.yml: which particle, the shape it is drawn in and, for one-shot effects, the sound,
 * firework and lightning that go with it. {@link #offsets} turns the shape into points relative to a player's feet.
 */
public record EffectSpec(Particle particle, Object data, Shape shape, int count, int points, double radius, double height,
                         double speed, double spread, int interval, int duration, String sound, float volume, float pitch,
                         FireworkEffect firework, boolean lightning) {

    /** How the points of an effect are laid out. */
    public enum Shape {
        POINT, RING, HALO, HELIX, SPHERE, WINGS, ORBIT, CLOUD, BURST, SPIRAL, FOUNTAIN;

        static Shape parse(String s, Shape fallback) {
            if (s == null) {
                return fallback;
            }
            try {
                return valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /**
     * Reads an effect section. Throws {@link IllegalArgumentException} with a readable reason for a wrong particle,
     * shape, colour or material.
     */
    public static EffectSpec parse(ConfigurationSection s, CosmeticType type) {
        if (s == null) {
            throw new IllegalArgumentException("missing 'effect' section");
        }
        String pName = s.getString("particle", "");
        Particle particle;
        try {
            particle = Particle.valueOf(pName.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown particle '" + pName + "'");
        }
        Shape fallback = switch (type) {
            case TRAIL -> Shape.POINT;
            case KILL -> Shape.BURST;
            case JOIN, VICTORY -> Shape.FOUNTAIN;
            default -> Shape.RING;
        };
        Shape shape = Shape.parse(s.getString("shape"), fallback);
        if (shape == null) {
            throw new IllegalArgumentException("unknown shape '" + s.getString("shape") + "'");
        }
        Object data = data(particle, s);
        String sound = null;
        float volume = 1f;
        float pitch = 1f;
        String rawSound = s.getString("sound", "");
        if (!rawSound.isBlank()) {
            String[] parts = rawSound.split("\\|");
            sound = parts[0].trim().toLowerCase(Locale.ROOT);
            try {
                if (parts.length > 1) {
                    volume = Float.parseFloat(parts[1].trim());
                }
                if (parts.length > 2) {
                    pitch = Float.parseFloat(parts[2].trim());
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("sound '" + rawSound + "' must be key|volume|pitch");
            }
        }
        FireworkEffect firework = s.isConfigurationSection("firework") ? firework(s.getConfigurationSection("firework")) : null;
        return new EffectSpec(particle, data, shape, Math.max(1, s.getInt("count", 1)), Math.max(1, s.getInt("points", 16)),
                Math.max(0, s.getDouble("radius", 0.8)), s.getDouble("height", 0), Math.max(0, s.getDouble("speed", 0)),
                Math.max(0, s.getDouble("spread", 0)), Math.max(1, s.getInt("interval", 1)), Math.max(1, s.getInt("duration", 30)),
                sound, volume, pitch, firework, s.getBoolean("lightning", false));
    }

    private static Object data(Particle particle, ConfigurationSection s) {
        Class<?> type = particle.getDataType();
        if (type == Void.class) {
            return null;
        }
        if (type == Particle.DustOptions.class) {
            return new Particle.DustOptions(color(s.getString("color", "#FFFFFF")), (float) s.getDouble("size", 1.0));
        }
        if (type == Particle.DustTransition.class) {
            return new Particle.DustTransition(color(s.getString("color", "#FFFFFF")),
                    color(s.getString("to-color", s.getString("color", "#FFFFFF"))), (float) s.getDouble("size", 1.0));
        }
        if (type == Color.class) {
            return color(s.getString("color", "#FFFFFF"));
        }
        if (type == BlockData.class) {
            Material m = material(s.getString("block", "STONE"));
            if (!m.isBlock()) {
                throw new IllegalArgumentException("'" + m + "' is not a block");
            }
            return m.createBlockData();
        }
        if (type == ItemStack.class) {
            Material m = material(s.getString("item", "STONE"));
            if (!m.isItem()) {
                throw new IllegalArgumentException("'" + m + "' is not an item");
            }
            return new ItemStack(m);
        }
        if (type == Float.class) {
            return 0f;
        }
        if (type == Integer.class) {
            return 0;
        }
        throw new IllegalArgumentException("particle " + particle + " needs data that cosmetics can't describe; pick another particle");
    }

    private static Material material(String name) {
        Material m = Material.matchMaterial(name == null ? "" : name);
        if (m == null) {
            throw new IllegalArgumentException("unknown material '" + name + "'");
        }
        return m;
    }

    static Color color(String hex) {
        String h = hex == null ? "" : hex.trim().replace("#", "");
        if (!h.matches("[0-9a-fA-F]{6}")) {
            throw new IllegalArgumentException("colour '" + hex + "' must look like #RRGGBB");
        }
        return Color.fromRGB(Integer.parseInt(h, 16));
    }

    private static FireworkEffect firework(ConfigurationSection s) {
        FireworkEffect.Builder b = FireworkEffect.builder();
        List<String> colors = s.getStringList("colors");
        if (colors.isEmpty()) {
            colors = List.of("#7F5AF0");
        }
        for (String c : colors) {
            b.withColor(color(c));
        }
        for (String c : s.getStringList("fade")) {
            b.withFade(color(c));
        }
        try {
            b.with(FireworkEffect.Type.valueOf(s.getString("type", "BALL").toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown firework type '" + s.getString("type") + "'");
        }
        return b.flicker(s.getBoolean("flicker", false)).trail(s.getBoolean("trail", false)).build();
    }

    /**
     * Points of the shape relative to the feet. {@code tick} drives the motion of looping shapes, {@code progress}
     * (0..1) the one-shot animations, {@code yaw} turns wings to the player's back.
     */
    public List<Vector> offsets(long tick, double progress, float yaw) {
        List<Vector> out = new ArrayList<>(points);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double step = Math.PI * 2 / points;
        switch (shape) {
            case POINT -> out.add(new Vector(0, height + 1, 0));
            case RING, HALO -> {
                double turn = tick * 0.05;
                for (int i = 0; i < points; i++) {
                    double a = turn + i * step;
                    out.add(new Vector(Math.cos(a) * radius, height, Math.sin(a) * radius));
                }
            }
            case HELIX -> {
                double y = height + 1 + Math.sin(tick * 0.08);
                for (int i = 0; i < points; i++) {
                    double a = tick * 0.35 + i * step;
                    out.add(new Vector(Math.cos(a) * radius, y, Math.sin(a) * radius));
                }
            }
            case ORBIT -> {
                for (int i = 0; i < points; i++) {
                    double a = tick * 0.25 + i * step;
                    out.add(new Vector(Math.cos(a) * radius, height + 1 + 0.3 * Math.sin(tick * 0.1 + i), Math.sin(a) * radius));
                }
            }
            case SPHERE -> {
                double golden = Math.PI * (3 - Math.sqrt(5));
                double spin = tick * 0.04;
                for (int i = 0; i < points; i++) {
                    double y = 1 - (i + 0.5) * 2.0 / points;
                    double r = Math.sqrt(1 - y * y);
                    double a = i * golden + spin;
                    out.add(new Vector(Math.cos(a) * r * radius, height + 1 + y * radius, Math.sin(a) * r * radius));
                }
            }
            case CLOUD -> {
                for (int i = 0; i < points; i++) {
                    out.add(new Vector((rnd.nextDouble() * 2 - 1) * radius, height + rnd.nextDouble() * 0.2,
                            (rnd.nextDouble() * 2 - 1) * radius));
                }
            }
            case BURST -> {
                for (int i = 0; i < points; i++) {
                    Vector v = new Vector(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian());
                    if (v.lengthSquared() < 1e-6) {
                        v = new Vector(0, 1, 0);
                    }
                    v.normalize().multiply(radius * (0.3 + 0.7 * rnd.nextDouble()));
                    out.add(v.setY(v.getY() + height + 1));
                }
            }
            case SPIRAL -> {
                double r = radius * (1 - progress);
                for (int i = 0; i < points; i++) {
                    double a = progress * 12 + i * step;
                    out.add(new Vector(Math.cos(a) * r, height + progress * 2, Math.sin(a) * r));
                }
            }
            case FOUNTAIN -> {
                double r = radius * Math.max(0.15, progress);
                for (int i = 0; i < points; i++) {
                    double a = i * step + progress * 3;
                    out.add(new Vector(Math.cos(a) * r, height + progress * 2.5, Math.sin(a) * r));
                }
            }
            case WINGS -> {
                // A wing outline on each side, behind the player, gently flapping.
                double rad = Math.toRadians(yaw);
                Vector forward = new Vector(-Math.sin(rad), 0, Math.cos(rad));
                Vector right = new Vector(-forward.getZ(), 0, forward.getX());
                int half = Math.max(2, points / 2);
                double flap = Math.sin(tick * 0.15) * 0.25;
                for (int i = 0; i < half; i++) {
                    double u = (double) i / (half - 1);
                    double side = 0.15 + u * radius;
                    double up = Math.sin(u * Math.PI) * 0.55 + u * 0.35;
                    double back = 0.3 + u * flap;
                    for (int dir = -1; dir <= 1; dir += 2) {
                        Vector p = right.clone().multiply(side * dir).add(forward.clone().multiply(-back));
                        out.add(p.setY(height + up));
                    }
                }
            }
        }
        return out;
    }

    /** Draws the points around {@code base} for one viewer. Returns how many particles were sent. */
    public int draw(Player viewer, Location base, List<Vector> offsets) {
        int sent = 0;
        for (Vector o : offsets) {
            viewer.spawnParticle(particle, base.getX() + o.getX(), base.getY() + o.getY(), base.getZ() + o.getZ(), count,
                    spread, spread, spread, speed, data);
            sent += count;
        }
        return sent;
    }
}
