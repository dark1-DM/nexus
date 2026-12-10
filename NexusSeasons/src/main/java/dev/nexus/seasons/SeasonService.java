package dev.nexus.seasons;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import java.util.function.ToLongFunction;

/**
 * The calendar. In real-time mode all servers sharing the database agree because the start epoch is stored once;
 * the current season is computed from it, nothing runs per tick. In world-time mode each world counts its own days
 * (a server's world time is not shared, so servers can disagree).
 */
public final class SeasonService implements Listener {

    private static final long DAY_TICKS = 24_000L;

    private final Plugin plugin;
    private final SeasonRepository repository;
    private volatile SeasonSettings settings;
    private final Map<String, Long> origins = new ConcurrentHashMap<>();
    private final Map<String, String> lastSeen = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final ToLongFunction<String> worldFullTime;
    private final java.util.function.DoubleSupplier random;

    public SeasonService(Plugin plugin, SeasonRepository repository, SeasonSettings settings) {
        this(plugin, repository, settings, System::currentTimeMillis, name -> {
            World w = Bukkit.getWorld(name);
            return w == null ? 0 : w.getFullTime();
        }, () -> ThreadLocalRandom.current().nextDouble());
    }

    /** For tests: injectable clock, world time and random source. */
    public SeasonService(Plugin plugin, SeasonRepository repository, SeasonSettings settings, LongSupplier clock,
                         ToLongFunction<String> worldFullTime, java.util.function.DoubleSupplier random) {
        this.plugin = plugin;
        this.repository = repository;
        this.settings = settings;
        this.clock = clock;
        this.worldFullTime = worldFullTime;
        this.random = random;
    }

    public SeasonSettings settings() {
        return settings;
    }

    public void update(SeasonSettings settings) {
        this.settings = settings;
    }

    private String calendarKey(String world) {
        return settings.worldTime() ? "world:" + world : "global";
    }

    /** True when seasons apply to this world. */
    public boolean enabledIn(String world) {
        return settings.worlds().contains(world);
    }

    private long origin(String world) {
        String key = calendarKey(world);
        Long cached = origins.get(key);
        if (cached != null) {
            return cached;
        }
        long start = settings.worldTime() ? worldFullTime.applyAsLong(world) / DAY_TICKS : clock.getAsLong();
        try {
            start = repository.initIfMissing(key, start);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not read the season calendar: " + e.getMessage());
        }
        origins.put(key, start);
        return start;
    }

    /** Re-reads every cached origin from the database (changes made on other servers). */
    public void refreshFromDatabase() {
        for (String key : List.copyOf(origins.keySet())) {
            try {
                repository.load(key).ifPresent(v -> origins.put(key, v));
            } catch (SQLException e) {
                plugin.getLogger().warning("Could not refresh the season calendar: " + e.getMessage());
            }
        }
    }

    /** Days since the calendar origin, counting from 0. */
    public long dayIndex(String world) {
        long origin = origin(world);
        if (settings.worldTime()) {
            return Math.floorDiv(worldFullTime.applyAsLong(world), DAY_TICKS) - origin;
        }
        long dayMillis = settings.dayLengthMinutes() * 60_000L;
        return Math.floorDiv(clock.getAsLong() - origin, dayMillis);
    }

    public Optional<Season> current(String world) {
        if (!enabledIn(world)) {
            return Optional.empty();
        }
        return Optional.of(seasonOf(dayIndex(world)));
    }

    public Season seasonOf(long dayIndex) {
        int n = settings.seasons().size();
        long block = Math.floorDiv(dayIndex, (long) settings.seasonLengthDays());
        return settings.seasons().get((int) Math.floorMod(block, (long) n));
    }

    /** Day of the current season, 1-based. */
    public int dayOfSeason(String world) {
        return (int) Math.floorMod(dayIndex(world), (long) settings.seasonLengthDays()) + 1;
    }

    /** Days left in the current season including today. */
    public int daysLeft(String world) {
        return settings.seasonLengthDays() - dayOfSeason(world) + 1;
    }

    /** The next seasons in order, starting with the current one, with the day index each starts on. */
    public List<Map.Entry<Season, Long>> upcoming(String world, int count) {
        long day = dayIndex(world);
        long len = settings.seasonLengthDays();
        long blockStart = Math.floorDiv(day, len) * len;
        List<Map.Entry<Season, Long>> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            long start = blockStart + i * len;
            out.add(Map.entry(seasonOf(start), start - day));
        }
        return out;
    }

    /** The multiplier of a named modifier in the world's current season, 1.0 when none is set or seasons are off there. */
    public double modifier(String world, String key) {
        return current(world).map(s -> s.modifiers().getOrDefault(key, 1.0)).orElse(1.0);
    }

    // ------------------------------------------------------------------ admin

    /** Makes today the first day of the named season. Returns false for an unknown season. */
    public boolean set(String world, String seasonId) {
        List<Season> list = settings.seasons();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(seasonId)) {
                jumpTo(world, (long) i * settings.seasonLengthDays());
                return true;
            }
        }
        return false;
    }

    /** Moves to the first day of the next season. */
    public Season skip(String world) {
        long len = settings.seasonLengthDays();
        long target = (Math.floorDiv(dayIndex(world), len) + 1) * len;
        jumpTo(world, target);
        return seasonOf(target);
    }

    private void jumpTo(String world, long targetDayIndex) {
        String key = calendarKey(world);
        long origin;
        if (settings.worldTime()) {
            origin = Math.floorDiv(worldFullTime.applyAsLong(world), DAY_TICKS) - targetDayIndex;
        } else {
            origin = clock.getAsLong() - targetDayIndex * settings.dayLengthMinutes() * 60_000L;
        }
        origins.put(key, origin);
        try {
            repository.save(key, origin);
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not save the season calendar: " + e.getMessage());
        }
        check();
    }

    // ------------------------------------------------------------------ change detection and weather

    /** Compares every enabled world's season with the last one seen and fires {@link SeasonChangeEvent}. Main thread. */
    public void check() {
        for (String world : settings.worlds()) {
            Season now = seasonOf(dayIndex(world));
            String previous = lastSeen.put(world, now.id());
            if (previous != null && !previous.equals(now.id())) {
                Season from = settings.seasons().stream().filter(s -> s.id().equals(previous)).findFirst().orElse(null);
                Bukkit.getPluginManager().callEvent(new SeasonChangeEvent(world, from, now));
            } else if (previous == null) {
                Bukkit.getPluginManager().callEvent(new SeasonChangeEvent(world, null, now));
            }
        }
    }

    @EventHandler
    public void onWeather(WeatherChangeEvent event) {
        if (!event.toWeatherState()) {
            return;
        }
        double bias = current(event.getWorld().getName()).map(Season::rainBias).orElse(1.0);
        if (bias < 1.0 && random.getAsDouble() > bias) {
            event.setCancelled(true);
        }
    }

    /** Called every check: with a rain bias above 1 clear weather turns to rain with probability (bias - 1) / 100 per check (at most 20%). */
    public void weatherTick() {
        for (String name : settings.worlds()) {
            World w = Bukkit.getWorld(name);
            if (w == null || w.hasStorm()) {
                continue;
            }
            double bias = current(name).map(Season::rainBias).orElse(1.0);
            if (bias > 1.0 && random.getAsDouble() < Math.min(0.2, (bias - 1.0) * 0.01)) {
                w.setStorm(true);
            }
        }
    }
}
