package net.pixelos.usblogs;

/** The kinds of problem a tester can pick. The ids must match the scenarios in capture.sh. */
enum Problem {
    REBOOT("reboot", R.drawable.ic_reboot, R.string.problem_reboot,
            R.array.steps_reboot, R.string.note_reboot, R.string.prompt_reboot, false),
    CRASH("crash", R.drawable.ic_crash, R.string.problem_crash,
            R.array.steps_crash, 0, R.string.prompt_crash, false),
    USB("usb", R.drawable.ic_usb, R.string.problem_usb,
            R.array.steps_usb, 0, R.string.prompt_usb, false),
    CAMERA("camera", R.drawable.ic_camera, R.string.problem_camera,
            R.array.steps_camera, 0, R.string.prompt_camera, false),
    AUDIO("audio", R.drawable.ic_audio, R.string.problem_audio,
            R.array.steps_audio, 0, R.string.prompt_audio, false),
    NETWORK("network", R.drawable.ic_network, R.string.problem_network,
            R.array.steps_network, 0, R.string.prompt_network, false),
    BATTERY("battery", R.drawable.ic_battery, R.string.problem_battery,
            R.array.steps_battery, 0, R.string.prompt_battery, false),
    DISPLAY("display", R.drawable.ic_display, R.string.problem_display,
            R.array.steps_display, 0, R.string.prompt_display, false),
    WAKE("wake", R.drawable.ic_power, R.string.problem_wake,
            R.array.steps_wake, R.string.note_wake, R.string.prompt_wake, false),
    VIDEO("video", R.drawable.ic_video, R.string.problem_video,
            R.array.steps_video, 0, R.string.prompt_video, true),
    LAG("lag", R.drawable.ic_lag, R.string.problem_lag,
            R.array.steps_lag, 0, R.string.prompt_lag, true),
    CAPTIONS("captions", R.drawable.ic_captions, R.string.problem_captions,
            R.array.steps_captions, R.string.note_captions, R.string.prompt_captions, true),
    OTHER("other", R.drawable.ic_other, R.string.problem_other,
            R.array.steps_other, 0, R.string.prompt_other, false);

    final String id;
    final int icon;
    final int title;
    final int steps;
    /** Extra advice below the steps, or 0. */
    final int note;
    /** What the description should answer. */
    final int prompt;
    /** Whether the logs that matter need Root or Shizuku. */
    final boolean needsShell;

    Problem(String id, int icon, int title, int steps, int note, int prompt, boolean needsShell) {
        this.id = id;
        this.icon = icon;
        this.title = title;
        this.steps = steps;
        this.note = note;
        this.prompt = prompt;
        this.needsShell = needsShell;
    }

    static Problem of(String id) {
        for (Problem problem : values()) {
            if (problem.id.equals(id)) {
                return problem;
            }
        }
        throw new IllegalArgumentException("Unknown problem " + id);
    }
}
