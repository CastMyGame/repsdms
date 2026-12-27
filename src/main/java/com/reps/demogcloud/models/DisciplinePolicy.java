package com.reps.demogcloud.models;

import com.reps.demogcloud.models.enums.InfractionType;

/** V1 policy. Stored school maxima and historical counters are never rewritten. */
public final class DisciplinePolicy {
    public static final int OFFICE_LEVEL = 4;

    private DisciplinePolicy() {}

    public static int nextLevel(int recordedNextLevel) {
        return Math.min(OFFICE_LEVEL, Math.max(1, recordedNextLevel));
    }

    public static boolean ordinary(String name, boolean direct) {
        return !direct && name != null && !InfractionType.isSpecialCase(name);
    }

    public static boolean escalation(String name, String level, boolean direct) {
        return ordinary(name, direct) && Integer.toString(OFFICE_LEVEL).equals(level);
    }
}
