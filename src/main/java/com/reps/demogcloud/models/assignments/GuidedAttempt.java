package com.reps.demogcloud.models.assignments;

import lombok.Data;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
public class GuidedAttempt {
    public enum Step { PRIMARY, CORRECTIVE, EXPLANATION, ADVANCE, FAILED, PASSED }

    private int number = 1;
    private int index;
    private Step step = Step.PRIMARY;
    private List<CommittedQuestion> committed = new ArrayList<>();
    private Map<String, OptionOrder> optionOrders = new LinkedHashMap<>();
    private List<GuidedQuestionBank.Selection> questionSelections = new ArrayList<>();
    private long viewedMillis;
    private String viewer;
    private Instant lastObservation;

    @Data
    public static class CommittedQuestion {
        private String primaryOptionId;
        private boolean primaryCorrect;
        private String correctiveOptionId;
        private Boolean correctiveCorrect;
    }

    @Data
    public static class OptionOrder {
        private List<String> primary;
        private List<String> corrective;
    }

    public static GuidedAttempt start(AssignmentTemplate template, int number) {
        return start(template, number, List.of());
    }

    public static GuidedAttempt start(AssignmentTemplate template, int number, List<GuidedAttempt> previousAttempts) {
        var attempt = new GuidedAttempt();
        attempt.setNumber(number);
        if (GuidedQuestionBank.usesBank(template)) {
            for (var objective : template.getLearningObjectives()) {
                attempt.questionSelections.add(GuidedQuestionBank.select(objective, previousAttempts, attempt.questionSelections.size()));
            }
        }
        if (!Boolean.FALSE.equals(template.getRandomizeGuidedAnswers())) {
            for (int index = 0; index < attempt.questionCount(template); index++) {
                var question = attempt.questionAt(template, index);
                var order = new OptionOrder();
                order.setPrimary(shuffle(question.primary().getOptions()));
                order.setCorrective(shuffle(question.corrective().getOptions()));
                attempt.getOptionOrders().put(question.primary().getId(), order);
            }
        }
        return attempt;
    }

    public int questionCount(AssignmentTemplate template) {
        return GuidedQuestionBank.usesBank(template) ? questionSelections.size() : template.getQuestions().size();
    }

    public GuidedQuestionBank.Question questionAt(AssignmentTemplate template, int position) {
        if (GuidedQuestionBank.usesBank(template)) {
            return GuidedQuestionBank.resolve(template.getLearningObjectives().get(position), questionSelections.get(position));
        }
        var primary = template.getQuestions().get(position);
        return new GuidedQuestionBank.Question(primary, primary.getCorrectiveScenario());
    }

    private static List<String> shuffle(List<AssignmentTemplate.AnswerOption> options) {
        var ids = new ArrayList<>(options.stream().map(AssignmentTemplate.AnswerOption::getId).toList());
        Collections.shuffle(ids);
        return ids;
    }

    public static void validateTemplate(AssignmentTemplate template) {
        if (template.getLevel() < 1 || template.getLevel() > 3
                || template.getCompletionPolicy() == AssignmentTemplate.CompletionPolicy.STAFF_REVIEW
                || (template.getExplanationSeconds() != null && (template.getExplanationSeconds() < 1 || template.getExplanationSeconds() > 600))
                || (template.getPassingPercent() != null && (template.getPassingPercent() < 1 || template.getPassingPercent() > 100))) {
            throw new IllegalArgumentException("Invalid guided learning template");
        }
        if (GuidedQuestionBank.usesBank(template)) {
            GuidedQuestionBank.validate(template);
            return;
        }
        if (!Integer.valueOf(1).equals(template.getGuidedFormatVersion()) || template.getQuestions() == null || template.getQuestions().size() != 5) {
            throw new IllegalArgumentException("Invalid guided learning template");
        }
        for (var question : template.getQuestions()) {
            validatePrimary(question);
            validateScenario(question.getCorrectiveScenario());
        }
    }

    static void validatePrimary(AssignmentTemplate.TemplateQuestion question) {
        if (question == null || !question.isRequired() || question.getType() != AssignmentTemplate.QuestionType.READING_MC
                || question.getSelectionMode() == AssignmentTemplate.SelectionMode.MULTIPLE || !hasText(question.getPrompt())
                || !hasText(question.getPassageBody()) || !validChoices(question.getOptions()) || question.getRetry() != null) {
            throw new IllegalArgumentException("Guided questions require context and four single-choice answers");
        }
    }

    static void validateScenario(AssignmentTemplate.CorrectiveScenario scenario) {
        if (scenario == null || !hasText(scenario.getPrompt()) || !hasText(scenario.getExplanation()) || !validChoices(scenario.getOptions())) {
            throw new IllegalArgumentException("Each guided question requires a corrective scenario and explanation");
        }
    }

    private static boolean validChoices(List<AssignmentTemplate.AnswerOption> options) {
        return options != null && options.size() == 4
                && options.stream().allMatch(option -> option != null && hasText(option.getId()) && hasText(option.getLabel()))
                && options.stream().map(AssignmentTemplate.AnswerOption::getId).distinct().count() == 4
                && options.stream().filter(AssignmentTemplate.AnswerOption::isCorrect).count() == 1;
    }

    static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }
}
