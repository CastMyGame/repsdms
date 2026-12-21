package com.reps.demogcloud.security.utils;

import com.reps.demogcloud.models.assignments.AssignmentTemplate.AnswerOption;
import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import com.reps.demogcloud.models.assignments.AssignmentWork;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;

class AssignmentAnswerSerializationTest {
    private final AnswerOption option = new AnswerOption("answer-id", "Readable choice", true);
    private final com.fasterxml.jackson.databind.ObjectMapper mapper = new JacksonConfig().objectMapper();

    @AfterEach void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test void studentJsonPreservesChoiceIdentityAndTextAndOmitsGradingKey() {
        authenticate("ROLE_STUDENT", "ROLE_TEACHER");
        var result = mapper.valueToTree(option);
        assertEquals("answer-id", result.get("id").asText());
        assertEquals("Readable choice", result.get("label").asText());
        assertFalse(result.has("correct"));
        assertTrue(AssignmentWork.copy(option, AnswerOption.class).isCorrect());
    }

    @Test void teacherJsonKeepsTheAnswerKeyForAuthoring() throws Exception {
        authenticate("ROLE_TEACHER");
        var result = mapper.readValue(mapper.writeValueAsBytes(option), AnswerOption.class);
        assertEquals(option, result);
    }

    @Test void guidedSnapshotsDoNotRevealFutureQuestionsOrExplanationsToStudents() {
        authenticate("ROLE_STUDENT");
        var template = new AssignmentTemplate();
        template.setGuidedFormatVersion(1);
        var question = new AssignmentTemplate.TemplateQuestion();
        question.setOptions(java.util.List.of(option));
        var scenario = new AssignmentTemplate.CorrectiveScenario();
        scenario.setExplanation("Hidden until the current corrective answer is committed");
        question.setCorrectiveScenario(scenario);
        template.setQuestions(java.util.List.of(question));
        var work = new AssignmentWork();
        work.setTemplate(template);
        var result = mapper.valueToTree(work);
        assertFalse(result.get("template").has("questions"));
        assertFalse(result.has("guidedAttempt"));
    }

    @Test void studentSerializationDoesNotExposeTheQuestionBank() {
        authenticate("ROLE_STUDENT");
        var template = new AssignmentTemplate();
        template.setGuidedFormatVersion(2);
        var objective = new com.reps.demogcloud.models.assignments.GuidedQuestionBank.Objective();
        objective.setTitle("Unselected objective bank content");
        template.setLearningObjectives(java.util.List.of(objective));
        var work = new AssignmentWork();
        work.setTemplate(template);
        var result = mapper.valueToTree(work);
        assertFalse(result.get("template").has("learningObjectives"));
        assertFalse(result.get("template").has("questions"));
    }

    @Test void restitutionNoteIsVisibleToStaffOnly() {
        var work = new AssignmentWork();
        work.setRestorativeResolution(new AssignmentWork.RestorativeResolution("teacher@example.test", java.time.Instant.EPOCH, "Staff note"));
        authenticate("ROLE_STUDENT");
        assertFalse(mapper.valueToTree(work).has("restorativeResolution"));
        authenticate("ROLE_TEACHER");
        assertEquals("Staff note", mapper.valueToTree(work).get("restorativeResolution").get("reason").asText());
    }

    private void authenticate(String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "synthetic@example.test", null, AuthorityUtils.createAuthorityList(roles)));
    }
}
