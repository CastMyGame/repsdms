package com.reps.demogcloud.services;

import com.reps.demogcloud.models.punishment.Punishment;
import org.springframework.util.StringUtils;

final class ReflectionPolicy {
    private ReflectionPolicy() {}

    // ACCEPTED is written only by the authorized, revision-checked review transition.
    // The terminal decision must remain valid even if the reviewer later changes roles.
    static boolean approved(Punishment p) {
        var work = p.getReflectionWork();
        if (work == null || !"COMPLETED".equals(work.getState())
                || work.getSubmissions() == null || work.getSubmissions().isEmpty()) return false;
        var latest = work.getSubmissions().get(work.getSubmissions().size() - 1);
        return latest != null && "ACCEPTED".equals(latest.getOutcome())
                && StringUtils.hasText(latest.getReviewer()) && latest.getReviewedAt() != null;
    }
}
