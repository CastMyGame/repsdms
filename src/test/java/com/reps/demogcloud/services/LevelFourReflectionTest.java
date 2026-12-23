package com.reps.demogcloud.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reps.demogcloud.models.assignments.*;
import com.reps.demogcloud.models.punishment.Punishment;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LevelFourReflectionTest {
    private AssignmentTemplate template() {
        var t = new AssignmentTemplate();
        t.setId("reflection"); t.setCreatedBySystem(true); t.setLevel(4);
        t.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.STAFF_REVIEW);
        var q = new AssignmentTemplate.TemplateQuestion();
        q.setType(AssignmentTemplate.QuestionType.EXPLORATORY_OPEN);
        q.setPrompt("What could help next time?");
        t.setQuestions(List.of(q));
        return t;
    }

    @Test void requiresWrittenStaffReview() {
        var t = template();
        t.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.AUTOMATIC);
        assertThrows(IllegalArgumentException.class, () -> AssignmentWork.reflection(t));
        var other = template();
        other.setGuidedFormatVersion(1);
        assertThrows(IllegalArgumentException.class, () -> AssignmentWork.reflection(other));
    }

    @Test void privateSnapshotIsNotSerializedInDisciplineRecords() throws Exception {
        var t = template();
        var p = new Punishment();
        p.setReflectionWork(AssignmentWork.reflection(t));
        t.getQuestions().get(0).setPrompt("Changed");
        assertEquals("What could help next time?", p.getReflectionWork().getTemplate().getQuestions().get(0).getPrompt());
        p.getReflectionWork().setFeedback("private review");
        String result = new ObjectMapper().findAndRegisterModules().writeValueAsString(p);
        assertFalse(result.contains("reflectionWork"));
        assertFalse(result.contains("private review"));
    }
}
