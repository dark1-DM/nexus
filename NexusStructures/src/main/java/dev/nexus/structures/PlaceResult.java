package dev.nexus.structures;

/** What came of a placement request. {@code detail} names the blocking region, claim or limit where there is one. */
public record PlaceResult(Status status, long placementId, String detail) {

    public enum Status { OK, UNKNOWN_TEMPLATE, WORLD_MISSING, TOO_BIG, OUT_OF_WORLD, CLAIMED, REGION, OVERLAP, TILE_ENTITIES, QUEUE_FULL, DISABLED, ERROR }

    public boolean ok() {
        return status == Status.OK;
    }

    static PlaceResult of(Status status, String detail) {
        return new PlaceResult(status, 0, detail);
    }
}
