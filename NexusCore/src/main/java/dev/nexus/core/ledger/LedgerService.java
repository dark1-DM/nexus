package dev.nexus.core.ledger;

import java.util.List;
import java.util.UUID;

/**
 * All-or-nothing money movement between several accounts. {@code apply} either performs every leg or none.
 * A positive leg deposits, a negative leg withdraws. Calls with the same non-null {@code key} are applied once
 * only; repeating a key returns the first outcome with {@link Result#replayed()} true.
 * <p>
 * NexusEconomy provides an {@link #atomic() atomic} implementation. Without it Core falls back to withdrawing
 * first and compensating on failure, which is NOT crash-safe: check {@link #atomic()} before moving large sums.
 *
 * @since API 10
 */
public interface LedgerService {

    /** @param account account owner (player uuid or a system account uuid), @param amount signed, not zero */
    record Leg(UUID account, double amount) {
        public Leg {
            if (account == null) {
                throw new IllegalArgumentException("account");
            }
            if (!Double.isFinite(amount) || amount == 0) {
                throw new IllegalArgumentException("amount must be finite and not zero");
            }
        }
    }

    record Result(boolean ok, String error, boolean replayed) {
        public static Result success() {
            return new Result(true, null, false);
        }

        public static Result failure(String error) {
            return new Result(false, error, false);
        }
    }

    /** Moves money. {@code reason} is stored with the transaction rows. Blocking: call off the main thread when possible. */
    Result apply(String key, String reason, List<Leg> legs);

    /**
     * Blocks until every move this provider accepted so far is stored for good (a crash after this call returns cannot lose
     * them). Providers that save at once may leave it empty. Call it off the main thread.
     *
     * @throws IllegalStateException when the moves could not be stored yet
     * @since API 10
     */
    default void sync() {
    }

    /**
     * Whether a move with this idempotency key has been stored: TRUE yes, FALSE no, null when this provider cannot tell
     * (including while it has changes it could not store).
     * Used to finish or cancel a journal entry after a crash. @since API 10
     */
    default Boolean applied(String key) {
        return null;
    }

    /** True when a failure or crash can never leave only some legs applied. */
    boolean atomic();

    /** Provider name for diagnostics. */
    String name();
}
