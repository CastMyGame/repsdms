package com.reps.demogcloud.services.punishment;

import com.reps.demogcloud.models.assignments.AssignmentWork;
import com.reps.demogcloud.models.punishment.Punishment;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DisciplineIncidentsTest {
    private final LocalDate today = LocalDate.of(2026, 3, 12);

    @Test void unresolvedCasesStayAtTheirOwnLevel() {
        for (String level : List.of("1", "2", "3")) {
            var p = new Punishment();
            p.setInfractionLevel(level);
            p.setStatus("PENDING");
            assertSame(p, DisciplineIncidents.classify(List.of(p), today, Instant.EPOCH).original());
            assertEquals("SUBMITTED", DisciplineIncidents.progress(p));
            p.setStatus("CLOSED");
            assertNull(DisciplineIncidents.classify(List.of(p), today, Instant.EPOCH).original());
        }
    }

    @Test void calendarBoundaryUsesLatestOfferNotLatestIncident() {
        var offered = new Punishment();
        offered.setStatus("CLOSED");
        offered.setInfractionLevel("4");
        offered.setTimeCreated(today.minusDays(14));
        offered.setReflectionWork(new AssignmentWork());
        var later = new Punishment();
        later.setStatus("CLOSED");
        later.setInfractionLevel("4");
        later.setTimeCreated(today.minusDays(1));
        var rows = List.of(offered, later);
        for (String state : List.of("OFFERED","ASSIGNED","IN_PROGRESS","SUBMITTED","REJECTED","UNAVAILABLE")) {
            offered.getReflectionWork().setState(state);
            assertFalse(DisciplineIncidents.classify(rows, today, Instant.EPOCH).eligible());
        }
        for (String state : List.of("COMPLETED","DECLINED","DISMISSED")) {
            offered.getReflectionWork().setState(state);
            assertFalse(DisciplineIncidents.classify(rows, today.minusDays(1), Instant.EPOCH).eligible());
            assertTrue(DisciplineIncidents.classify(rows, today, Instant.EPOCH).eligible());
        }
    }
}
