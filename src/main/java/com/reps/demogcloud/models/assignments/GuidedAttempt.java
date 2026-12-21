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
        var attempt = new GuidedAttempt();
        attempt.setNumber(number);
        if (!Boolean.FALSE.equals(template.getRandomizeGuidedAnswers())) {
            for (var question : template.getQuestions()) {
                var order = new OptionOrder();
                order.setPrimary(shuffle(question.getOptions()));
                order.setCorrective(shuffle(question.getCorrectiveScenario().getOptions()));
                attempt.getOptionOrders().put(question.getId(), order);
            }
        }
        return attempt;
    }

    private static List<String> shuffle(List<AssignmentTemplate.AnswerOption> options) {
        var ids = new ArrayList<>(options.stream().map(AssignmentTemplate.AnswerOption::getId).toList());
        Collections.shuffle(ids);
        return ids;
    }

    public static void validateTemplate(AssignmentTemplate template) {
        if (!Integer.valueOf(1).equals(template.getGuidedFormatVersion()) || template.getLevel() < 1 || template.getLevel() > 3
                || template.getCompletionPolicy() == AssignmentTemplate.CompletionPolicy.STAFF_REVIEW
                || template.getQuestions() == null || template.getQuestions().size() != 5
                || (template.getExplanationSeconds() != null && (template.getExplanationSeconds() < 1 || template.getExplanationSeconds() > 600))) {
            throw new IllegalArgumentException("Invalid guided learning template");
        }
        for (var question : template.getQuestions()) {
            if (question == null || !question.isRequired() || question.getType() != AssignmentTemplate.QuestionType.READING_MC
                    || question.getSelectionMode() == AssignmentTemplate.SelectionMode.MULTIPLE || !hasText(question.getPrompt())
                    || !hasText(question.getPassageBody()) || !validChoices(question.getOptions()) || question.getRetry() != null) {
                throw new IllegalArgumentException("Guided questions require context and four single-choice answers");
            }
            var scenario = question.getCorrectiveScenario();
            if (scenario == null || !hasText(scenario.getPrompt()) || !hasText(scenario.getExplanation()) || !validChoices(scenario.getOptions())) {
                throw new IllegalArgumentException("Each guided question requires a corrective scenario and explanation");
            }
        }
    }

    private static boolean validChoices(List<AssignmentTemplate.AnswerOption> options) {
        return options != null && options.size() == 4
                && options.stream().allMatch(option -> option != null && hasText(option.getId()) && hasText(option.getLabel()))
                && options.stream().map(AssignmentTemplate.AnswerOption::getId).distinct().count() == 4
                && options.stream().filter(AssignmentTemplate.AnswerOption::isCorrect).count() == 1;
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }
}
