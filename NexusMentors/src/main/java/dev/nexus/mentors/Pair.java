package dev.nexus.mentors;

import java.util.UUID;

/** One mentoring: a mentor and a new player. {@code basePlaytime} is the mentee's playtime (seconds) when it started. */
public record Pair(String id, UUID mentor, String mentorName, UUID mentee, String menteeName, long started, long basePlaytime) {
}
