package net.pixelos.usblogs;

import java.util.Map;

/** What Capture.status() reported, or UNKNOWN when it could not be read. */
final class Status {
    enum State { UNKNOWN, IDLE, RUNNING, INTERRUPTED }

    static final Status UNKNOWN = new Status(State.UNKNOWN, null, 0, 0, 0);

    final State state;
    /** The captured problem, or null unless a capture is active. */
    final Problem problem;
    /** When the capture started, in milliseconds since the epoch. */
    final long started;
    final long bytes;
    final int marks;

    private Status(State state, Problem problem, long started, long bytes, int marks) {
        this.state = state;
        this.problem = problem;
        this.started = started;
        this.bytes = bytes;
        this.marks = marks;
    }

    static Status parse(Map<String, String> values) {
        String state = values.get("state");
        if ("idle".equals(state)) {
            return new Status(State.IDLE, null, 0, 0, 0);
        }
        if (!"running".equals(state) && !"interrupted".equals(state)) {
            return UNKNOWN;
        }
        return new Status("running".equals(state) ? State.RUNNING : State.INTERRUPTED,
                Problem.of(values.get("scenario")),
                Long.parseLong(values.get("started")) * 1000,
                Long.parseLong(values.get("size_kb")) * 1024,
                Integer.parseInt(values.get("marks")));
    }

    /** Whether a capture runs, or was cut off by a reboot and still has to be packed. */
    boolean active() {
        return state == State.RUNNING || state == State.INTERRUPTED;
    }
}
