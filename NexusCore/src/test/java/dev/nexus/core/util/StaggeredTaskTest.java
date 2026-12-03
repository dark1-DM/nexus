package dev.nexus.core.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StaggeredTaskTest {

    @Test
    void everyKeyOncePerCycleSpreadEvenly() {
        List<Integer> keys = IntStream.range(0, 100).boxed().toList();
        List<Integer> done = new ArrayList<>();
        // period 300 s, one step per second: 300 steps for 100 keys.
        StaggeredTask<Integer> t = new StaggeredTask<>(6000, 20, () -> keys, done::add, e -> { throw e; });
        int maxPerStep = 0;
        for (int step = 0; step < 300; step++) {
            int before = done.size();
            t.step();
            maxPerStep = Math.max(maxPerStep, done.size() - before);
        }
        assertEquals(keys, done);
        assertEquals(1, maxPerStep);
        t.step(); // next cycle starts
        assertEquals(101, done.size());
    }

    @Test
    void moreKeysThanStepsAllFinishInTheCycle() {
        List<Integer> keys = IntStream.range(0, 50).boxed().toList();
        List<Integer> done = new ArrayList<>();
        StaggeredTask<Integer> t = new StaggeredTask<>(200, 20, () -> keys, done::add, e -> { throw e; });
        for (int step = 0; step < 10; step++) {
            t.step();
            assertTrue(done.size() <= (step + 1) * 5);
        }
        assertEquals(50, done.size());
        assertEquals(0, t.queued());
    }

    @Test
    void oneFailureDoesNotStopTheOthers() {
        List<Integer> done = new ArrayList<>();
        List<RuntimeException> errors = new ArrayList<>();
        StaggeredTask<Integer> t = new StaggeredTask<>(20, 20, () -> List.of(1, 2, 3), k -> {
            if (k == 2) {
                throw new IllegalStateException("boom");
            }
            done.add(k);
        }, errors::add);
        t.step();
        assertEquals(List.of(1, 3), done);
        assertEquals(1, errors.size());
    }

    @Test
    void drainRunsTheRestNow() {
        List<Integer> done = new ArrayList<>();
        StaggeredTask<Integer> t = new StaggeredTask<>(2000, 20, () -> List.of(1, 2, 3, 4), done::add, e -> { throw e; });
        t.step();
        assertEquals(1, done.size());
        t.drain();
        assertEquals(List.of(1, 2, 3, 4), done);
    }
}
