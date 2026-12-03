package dev.nexus.core.integration;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MapMarkerServiceTest {

    @Test
    void coloursFromConfig() {
        assertArrayEquals(new float[]{127, 90, 240, 1f}, MapMarkerService.color("#7F5AF0"), 0.001f);
        assertArrayEquals(new float[]{255, 0, 0, 1f}, MapMarkerService.color("#f00"), 0.001f);
        assertArrayEquals(new float[]{127, 90, 240, 0.2f}, MapMarkerService.color("#7F5AF033"), 0.001f);
        assertArrayEquals(new float[]{79, 140, 255, 0.2f}, MapMarkerService.color("rgba(79, 140, 255, 0.2)"), 0.001f);
        assertArrayEquals(new float[]{255, 0, 10, 1f}, MapMarkerService.color("rgb(300,0,10)"), 0.001f);
        // typos fall back to the Nexus purple instead of breaking the map
        assertArrayEquals(new float[]{127, 90, 240, 1f}, MapMarkerService.color("purple-ish"), 0.001f);
        assertArrayEquals(new float[]{127, 90, 240, 1f}, MapMarkerService.color(null), 0.001f);
    }

    @Test
    void detailsAreEscaped() {
        assertEquals("&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp;", MapMarkerService.html("<script>alert(\"x\")</script> &"));
    }
}
