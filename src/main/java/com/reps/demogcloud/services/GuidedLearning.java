package com.reps.demogcloud.services;

import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import com.reps.demogcloud.models.assignments.AssignmentWork;
import com.reps.demogcloud.models.assignments.GuidedAttempt;
import com.reps.demogcloud.models.assignments.GuidedQuestionBank;
import com.reps.demogcloud.models.assignments.GuidedAttempt.Step;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class GuidedLearning {
    static final int PASS_PERCENT = 80;
    private static final int DEFAULT_EXPLANATION_SECONDS = 60;
    private static final long OBSERVATION_WINDOW_MS = 2_000;

    public record Option(String id, String label) {}
    public record View(int attempt, int questionNumber, int questionCount, String questionId, Step step, String context,
                String prompt, List<Option> options, String selectedOptionId, Boolean correct, String explanation,
                String correctAnswer, long remainingMillis, Integer score, int passingScore) {}

    static View view(AssignmentWork work) {
        GuidedAttempt attempt = current(work);
        int questionCount = attempt.questionCount(work.getTemplate());
        var selectedQuestion = attempt.questionAt(work.getTemplate(), attempt.getIndex());
        var question = selectedQuestion.primary();
        var committed = attempt.getCommitted();
        var answer = committed.size() > attempt.getIndex() ? committed.get(attempt.getIndex()) : null;
        boolean explanation = attempt.getStep() == Step.EXPLANATION;
        boolean corrective = attempt.getStep() == Step.CORRECTIVE || explanation || (answer != null && answer.getCorrectiveOptionId() != null);
        boolean finished = attempt.getStep() == Step.PASSED || attempt.getStep() == Step.FAILED;
        var scenario = selectedQuestion.corrective();
        var options = corrective ? scenario.getOptions() : question.getOptions();
        String selected = answer == null ? null : corrective ? answer.getCorrectiveOptionId() : answer.getPrimaryOptionId();
        Boolean correct = answer == null ? null : corrective ? answer.getCorrectiveCorrect() : Boolean.valueOf(answer.isPrimaryCorrect());
        return new View(attempt.getNumber(), attempt.getIndex() + 1, questionCount, question.getId(), attempt.getStep(),
                corrective || finished ? null : question.getPassageBody(), finished ? null : corrective ? scenario.getPrompt() : question.getPrompt(),
                explanation || finished ? List.of() : displayOptions(attempt, question, options, corrective),
                selected, correct, explanation ? scenario.getExplanation() : null,
                explanation ? options.stream().filter(AssignmentTemplate.AnswerOption::isCorrect).findFirst().orElseThrow().getLabel() : null,
                explanation ? requiredMillis(work.getTemplate()) - attempt.getViewedMillis() : 0,
                finished ? score(attempt, questionCount) : null, passingPercent(work.getTemplate()));
    }

    private static List<Option> displayOptions(GuidedAttempt attempt, AssignmentTemplate.TemplateQuestion question,
                                                List<AssignmentTemplate.AnswerOption> options, boolean corrective) {
        var order = attempt.getOptionOrders().get(question.getId());
        if (order == null) return options.stream().map(option -> new Option(option.getId(), option.getLabel())).toList();
        var ids = corrective ? order.getCorrective() : order.getPrimary();
        return ids.stream().map(id -> options.stream().filter(option -> option.getId().equals(id)).findFirst().orElseThrow())
                .map(option -> new Option(option.getId(), option.getLabel())).toList();
    }

    static boolean apply(AssignmentWork work, AssignmentLifecycleService.Command command, Instant now) {
        GuidedAttempt attempt = current(work);
        int questionCount = attempt.questionCount(work.getTemplate());
        var question = attempt.questionAt(work.getTemplate(), attempt.getIndex());
        if (!Objects.equals(command.getAttempt(), attempt.getNumber()) || command.getGuidedStep() != attempt.getStep()
                || !question.primary().getId().equals(command.getCurrentQuestionId())) throw conflict();

        switch (command.getGuidedAction() == null ? "" : command.getGuidedAction()) {
            case "answer" -> {
                if (commitAnswer(attempt, question, command.getOptionId())) advance(attempt, questionCount, passingPercent(work.getTemplate()));
            }
            case "advance" -> {
                if (attempt.getStep() != Step.ADVANCE && (attempt.getStep() != Step.EXPLANATION
                        || attempt.getViewedMillis() < requiredMillis(work.getTemplate()))) throw conflict();
                advance(attempt, questionCount, passingPercent(work.getTemplate()));
            }
            case "observe", "pause" -> {
                if (attempt.getStep() != Step.EXPLANATION) throw conflict();
                if (!observe(attempt, command, now, requiredMillis(work.getTemplate()))) return false;
            }
            case "retry" -> {
                if (attempt.getStep() != Step.FAILED) throw conflict();
                work.getPreviousGuidedAttempts().add(attempt);
                attempt = GuidedAttempt.start(work.getTemplate(), attempt.getNumber() + 1, work.getPreviousGuidedAttempts());
            }
            default -> throw new IllegalArgumentException("Unknown guided learning action");
        }
        work.setGuidedAttempt(attempt);
        return true;
    }

    private static boolean commitAnswer(GuidedAttempt attempt, GuidedQuestionBank.Question question, String optionId) {
        if (attempt.getStep() == Step.PRIMARY) {
            var committed = new GuidedAttempt.CommittedQuestion();
            committed.setPrimaryCorrect(isCorrect(question.primary().getOptions(), optionId));
            committed.setPrimaryOptionId(optionId);
            attempt.getCommitted().add(committed);
            if (committed.isPrimaryCorrect()) return true;
            attempt.setStep(Step.CORRECTIVE);
        } else if (attempt.getStep() == Step.CORRECTIVE) {
            var committed = attempt.getCommitted().get(attempt.getIndex());
            committed.setCorrectiveCorrect(isCorrect(question.corrective().getOptions(), optionId));
            committed.setCorrectiveOptionId(optionId);
            if (committed.getCorrectiveCorrect()) return true;
            attempt.setStep(Step.EXPLANATION);
        } else throw conflict();
        return false;
    }

    private static void advance(GuidedAttempt attempt, int total, int passingPercent) {
        if (attempt.getIndex() + 1 == total) {
            attempt.setStep(score(attempt, total) >= passingPercent ? Step.PASSED : Step.FAILED);
        } else {
            attempt.setIndex(attempt.getIndex() + 1);
            attempt.setStep(Step.PRIMARY);
        }
        attempt.setViewedMillis(0);
        clearObservation(attempt);
    }

    private static boolean observe(GuidedAttempt attempt, AssignmentLifecycleService.Command command, Instant now, long target) {
        String viewer = command.getViewerId();
        if (viewer == null || !viewer.matches("[a-zA-Z0-9_-]{16,80}")) throw new IllegalArgumentException("Invalid explanation viewer");
        boolean owner = viewer.equals(attempt.getViewer());
        if ("pause".equals(command.getGuidedAction())) {
            if (!owner) return false;
            clearObservation(attempt);
            return true;
        }
        if (attempt.getViewedMillis() >= target) return false;
        long gap = attempt.getLastObservation() == null ? Long.MAX_VALUE : Duration.between(attempt.getLastObservation(), now).toMillis();
        if (gap < 0 || (!owner && gap <= OBSERVATION_WINDOW_MS)) return false;
        if (owner && gap <= OBSERVATION_WINDOW_MS) attempt.setViewedMillis(Math.min(target, attempt.getViewedMillis() + gap));
        attempt.setViewer(viewer);
        attempt.setLastObservation(now);
        return true;
    }

    private static void clearObservation(GuidedAttempt attempt) {
        attempt.setViewer(null);
        attempt.setLastObservation(null);
    }

    private static GuidedAttempt current(AssignmentWork work) {
        return work.getGuidedAttempt() == null ? new GuidedAttempt() : work.getGuidedAttempt();
    }

    private static int score(GuidedAttempt attempt, int total) {
        return (int) (100 * attempt.getCommitted().stream().filter(GuidedAttempt.CommittedQuestion::isPrimaryCorrect).count() / total);
    }

    private static int passingPercent(AssignmentTemplate template) {
        return template.getPassingPercent() == null ? PASS_PERCENT : template.getPassingPercent();
    }

    private static long requiredMillis(AssignmentTemplate template) {
        return 1_000L * (template.getExplanationSeconds() == null ? DEFAULT_EXPLANATION_SECONDS : template.getExplanationSeconds());
    }

    private static boolean isCorrect(List<AssignmentTemplate.AnswerOption> options, String optionId) {
        return options.stream().filter(option -> option.getId().equals(optionId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Choose an option for the current question")).isCorrect();
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Reload the current guided question before continuing");
    }

    private GuidedLearning() {}
}
