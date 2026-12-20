package dev.nexus.fishing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;

/** Chooses a fish for a cast. Pure logic, no server needed. */
public final class FishPicker {

    private FishPicker() {
    }

    public static boolean allowed(FishDef f, Cast c) {
        if (!f.biomes().isEmpty()) {
            boolean hit = false;
            for (String b : f.biomes()) {
                if (c.biome().contains(b)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                return false;
            }
        }
        if (f.water().equals("salt") && !c.saltWater() || f.water().equals("fresh") && c.saltWater()) {
            return false;
        }
        if (f.time().equals("day") && c.night() || f.time().equals("night") && !c.night()) {
            return false;
        }
        if (f.weather().equals("rain") && !c.raining() || f.weather().equals("clear") && c.raining()) {
            return false;
        }
        if (!f.seasons().isEmpty() && c.season() != null && !f.seasons().contains(c.season())) {
            return false;
        }
        return c.depth() >= f.minDepth();
    }

    public static double weightOf(FishDef f, Cast c) {
        double w = f.weight();
        if (f.rarity().luckApplies()) {
            w *= 1.0 + Math.max(0, c.luck()) * 0.1;
            if (c.rareBoostApplies()) {
                w *= Math.max(0, c.rareBoost());
            }
        }
        if (c.bait() != null) {
            w *= f.baitBoost().getOrDefault(c.bait(), 1.0);
        }
        return w;
    }

    public static List<FishDef> eligible(Collection<FishDef> all, Cast c) {
        List<FishDef> out = new ArrayList<>();
        for (FishDef f : all) {
            if (f.weight() > 0 && allowed(f, c)) {
                out.add(f);
            }
        }
        return out;
    }

    public static FishDef pick(Collection<FishDef> all, Cast c, Random random) {
        List<FishDef> list = eligible(all, c);
        double total = 0;
        double[] w = new double[list.size()];
        for (int i = 0; i < w.length; i++) {
            w[i] = weightOf(list.get(i), c);
            total += w[i];
        }
        if (total <= 0) {
            return null;
        }
        double r = random.nextDouble() * total;
        for (int i = 0; i < w.length; i++) {
            r -= w[i];
            if (r < 0) {
                return list.get(i);
            }
        }
        return list.get(list.size() - 1);
    }

    /** Size in centimetres, leaning towards the middle of the range (two rolls averaged). */
    public static double rollSize(FishDef f, Random random) {
        double t = (random.nextDouble() + random.nextDouble()) / 2.0;
        return Math.round((f.minSize() + (f.maxSize() - f.minSize()) * t) * 10.0) / 10.0;
    }

    /** Weight in kilograms from the size: a fish twice as long is about eight times as heavy. */
    public static double weightKg(FishDef f, double size, double factor) {
        double rel = size / Math.max(1, f.maxSize());
        return Math.round(Math.max(0.01, factor * rel * rel * rel * f.maxSize() / 10.0) * 100.0) / 100.0;
    }
}
