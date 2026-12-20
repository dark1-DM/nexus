package dev.nexus.core.checklist;

/**
 * What one provider paid out for the claim button.
 *
 * @param claimed entries that were claimed
 * @param money   money paid in total (counts towards the streak bonus)
 */
public record ChecklistClaim(int claimed, double money) {

    public static final ChecklistClaim NOTHING = new ChecklistClaim(0, 0);

    public ChecklistClaim plus(ChecklistClaim other) {
        return new ChecklistClaim(claimed + other.claimed, money + other.money);
    }
}
