package dev.nexus.instances;

/** Outcome of asking for an instance. */
public record CreateResult(Status status, Instance instance, String detail) {

    public enum Status { OK, UNKNOWN_TEMPLATE, QUEUE_FULL, DISK_FULL, FAILED, TIMED_OUT, SHUTTING_DOWN }

    public boolean ok() {
        return status == Status.OK;
    }

    static CreateResult ok(Instance i) {
        return new CreateResult(Status.OK, i, "");
    }

    static CreateResult of(Status s, String detail) {
        return new CreateResult(s, null, detail);
    }
}
