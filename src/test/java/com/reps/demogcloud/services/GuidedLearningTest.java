package com.reps.demogcloud.services;

import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import com.reps.demogcloud.models.assignments.AssignmentWork;
import com.reps.demogcloud.models.assignments.GuidedAttempt.Step;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class GuidedLearningTest {
    private static final Instant START = Instant.parse("2025-01-01T00:00:00Z");
    private static final String FIRST_TAB = "viewer-first-tab-1";
    private static final String SECOND_TAB = "viewer-second-tab-2";

    static AssignmentTemplate template() {
        var template = new AssignmentTemplate();
        template.setId("original");
        template.setLevel(1);
        template.setGuidedFormatVersion(1);
        template.setQuestions(IntStream.rangeClosed(1, 5).mapToObj(index -> {
            var question = new AssignmentTemplate.TemplateQuestion();
            question.setId("q" + index);
            question.setType(AssignmentTemplate.QuestionType.READING_MC);
            question.setPassageBody("Synthetic reading " + index);
            question.setPrompt("Primary " + index);
            question.setOptions(options());
            var scenario = new AssignmentTemplate.CorrectiveScenario();
            scenario.setPrompt("Corrective " + index);
            scenario.setOptions(options());
            scenario.setExplanation("Synthetic explanation " + index);
            question.setCorrectiveScenario(scenario);
            return question;
        }).toList());
        return template;
    }

    private static List<AssignmentTemplate.AnswerOption> options() {
        return List.of(new AssignmentTemplate.AnswerOption("right", "Correct choice", true),
                new AssignmentTemplate.AnswerOption("bad", "Wrong choice", false),
                new AssignmentTemplate.AnswerOption("other", "Other choice", false),
                new AssignmentTemplate.AnswerOption("last", "Last choice", false));
    }

    static AssignmentLifecycleService.Command command(AssignmentWork work, String action, String option, String viewer) {
        var view = GuidedLearning.view(work);
        var command = new AssignmentLifecycleService.Command();
        command.setActionId(UUID.randomUUID().toString());
        command.setVersion(work.getVersion());
        command.setAttempt(view.attempt());
        command.setCurrentQuestionId(view.questionId());
        command.setGuidedStep(view.step());
        command.setGuidedAction(action);
        command.setOptionId(option);
        command.setViewerId(viewer);
        return command;
    }

    private static void apply(AssignmentWork work, String action, String option) {
        assertTrue(GuidedLearning.apply(work, command(work, action, option, FIRST_TAB), START));
    }

    @Test void requiresForwardProgressAndCommitsOneAnswerPerStage() {
        var work = AssignmentWork.assigned(template());
        var wrongQuestion = command(work, "answer", "right", FIRST_TAB);
        wrongQuestion.setCurrentQuestionId("q2");
        assertThrows(ResponseStatusException.class, () -> GuidedLearning.apply(work, wrongQuestion, START));
        assertThrows(ResponseStatusException.class, () -> apply(work, "advance", null));
        assertNull(GuidedLearning.view(work).correctAnswer());
        apply(work, "answer", "bad");
        assertEquals(Step.CORRECTIVE, GuidedLearning.view(work).step());
        assertThrows(ResponseStatusException.class, () -> GuidedLearning.apply(work, wrongQuestion, START));
        assertNull(GuidedLearning.view(work).explanation());
        var corrective = command(work, "answer", "right", FIRST_TAB);
        apply(work, "answer", "right");
        assertThrows(ResponseStatusException.class, () -> GuidedLearning.apply(work, corrective, START));
        assertEquals(2, GuidedLearning.view(work).questionNumber());
        assertFalse(work.getGuidedAttempt().getCommitted().get(0).isPrimaryCorrect());
        apply(work, "answer", "right");
        assertEquals(3, GuidedLearning.view(work).questionNumber());
    }

    @Test void needsBoundedActiveObservationsAndPersistsEarnedTime() {
        var work = AssignmentWork.assigned(template());
        apply(work, "answer", "bad");
        apply(work, "answer", "bad");
        assertEquals(60_000, GuidedLearning.view(work).remainingMillis());
        assertEquals("Correct choice", GuidedLearning.view(work).correctAnswer());
        assertThrows(ResponseStatusException.class, () -> apply(work, "advance", null));
        apply(work, "observe", null);
        assertFalse(GuidedLearning.apply(work, command(work, "observe", null, SECOND_TAB), START.plusMillis(500)));
        assertTrue(GuidedLearning.apply(work, command(work, "observe", null, FIRST_TAB), START.plusSeconds(1)));
        apply(work, "pause", null);
        var restored = AssignmentWork.copy(work, AssignmentWork.class);
        assertEquals(59_000, GuidedLearning.view(restored).remainingMillis());
        var later = START.plusSeconds(120);
        assertTrue(GuidedLearning.apply(restored, command(restored, "observe", null, SECOND_TAB), later));
        assertEquals(59_000, GuidedLearning.view(restored).remainingMillis());
        // Lost connection between observations must not count time in the background.
        later = later.plusSeconds(90);
        assertTrue(GuidedLearning.apply(restored, command(restored, "observe", null, SECOND_TAB), later));
        assertEquals(59_000, GuidedLearning.view(restored).remainingMillis());
        for (int seconds = 1; seconds <= 59; seconds++) {
            assertTrue(GuidedLearning.apply(restored, command(restored, "observe", null, SECOND_TAB), later.plusSeconds(seconds)));
        }
        assertEquals(0, GuidedLearning.view(restored).remainingMillis());
        apply(restored, "advance", null);
        assertEquals(2, GuidedLearning.view(restored).questionNumber());
    }

    @Test void failedAttemptRequiresAllQuestionsAndRetryKeepsTheRecordedResult() {
        var work = AssignmentWork.assigned(template());
        assertThrows(ResponseStatusException.class, () -> apply(work, "retry", null));
        for (int question = 0; question < 5; question++) {
            apply(work, "answer", question < 2 ? "bad" : "right");
            if (question < 2) apply(work, "answer", "right");
            if (question < 4) assertNull(GuidedLearning.view(work).score());
        }
        assertEquals(Step.FAILED, GuidedLearning.view(work).step());
        assertEquals(60, GuidedLearning.view(work).score());
        apply(work, "retry", null);
        assertEquals(2, GuidedLearning.view(work).attempt());
        assertEquals(1, GuidedLearning.view(work).questionNumber());
        assertEquals(Step.FAILED, work.getPreviousGuidedAttempts().get(0).getStep());
        for (int question = 0; question < 5; question++) {
            apply(work, "answer", question == 0 ? "bad" : "right");
            if (question == 0) apply(work, "answer", "right");
        }
        assertEquals(Step.PASSED, GuidedLearning.view(work).step());
        assertEquals(80, GuidedLearning.view(work).score());
    }

    @Test void displaysPinnedPrimaryAndCorrectiveOrdersAndGradesStableIds() {
        var work = AssignmentWork.assigned(template());
        assertEquals(5, work.getGuidedAttempt().getOptionOrders().size());
        var order = work.getGuidedAttempt().getOptionOrders().get("q1");
        var ids = java.util.Set.of("right", "bad", "other", "last");
        assertEquals(ids, java.util.Set.copyOf(order.getPrimary()));
        assertEquals(ids, java.util.Set.copyOf(order.getCorrective()));
        order.setPrimary(List.of("other", "bad", "last", "right"));
        order.setCorrective(List.of("last", "right", "bad", "other"));
        var restored = AssignmentWork.copy(work, AssignmentWork.class);
        assertEquals(order.getPrimary(), GuidedLearning.view(restored).options().stream().map(GuidedLearning.Option::id).toList());
        apply(restored, "answer", "other");
        assertEquals(order.getCorrective(), GuidedLearning.view(restored).options().stream().map(GuidedLearning.Option::id).toList());
        apply(restored, "answer", "right");
        assertEquals(2, GuidedLearning.view(restored).questionNumber());
        assertTrue(restored.getGuidedAttempt().getCommitted().get(0).getCorrectiveCorrect());
        for (int question = 2; question <= 5; question++) {
            apply(restored, "answer", question == 2 ? "bad" : "right");
            if (question == 2) apply(restored, "answer", "right");
        }
        apply(restored, "retry", null);
        assertEquals(order, restored.getPreviousGuidedAttempts().get(0).getOptionOrders().get("q1"));
        assertEquals(ids, java.util.Set.copyOf(restored.getGuidedAttempt().getOptionOrders().get("q1").getPrimary()));
    }
}
