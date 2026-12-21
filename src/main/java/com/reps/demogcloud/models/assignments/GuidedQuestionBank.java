package com.reps.demogcloud.models.assignments;

import com.reps.demogcloud.models.assignments.AssignmentTemplate.CorrectiveScenario;
import com.reps.demogcloud.models.assignments.AssignmentTemplate.TemplateQuestion;
import lombok.Data;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Questions and corrective scenarios are selected only from the pinned case template. */
public final class GuidedQuestionBank {
    public static final int FORMAT_VERSION = 2;

    @Data
    public static class Objective {
        private String id;
        private String title;
        private List<TemplateQuestion> primaryVariants;
        private List<CorrectiveScenario> correctiveScenarios;
    }

    public record Selection(String objectiveId, String primaryVariantId, String correctiveScenarioId) {}
    public record Question(TemplateQuestion primary, CorrectiveScenario corrective) {}

    public static boolean usesBank(AssignmentTemplate template) {
        return Integer.valueOf(FORMAT_VERSION).equals(template.getGuidedFormatVersion());
    }

    static void validate(AssignmentTemplate template) {
        int count = template.getGuidedQuestionCount() == null ? 5 : template.getGuidedQuestionCount();
        var objectives = template.getLearningObjectives();
        if (count < 1 || count > 20 || objectives == null || objectives.size() != count
                || (template.getQuestions() != null && !template.getQuestions().isEmpty())) {
            throw new IllegalArgumentException("Guided banks require one learning objective per configured question");
        }
        var objectiveIds = new HashSet<String>();
        var primaryIds = new HashSet<String>();
        for (var objective : objectives) {
            if (objective == null || !validId(objective.getId()) || !objectiveIds.add(objective.getId()) || !GuidedAttempt.hasText(objective.getTitle())
                    || objective.getPrimaryVariants() == null || objective.getPrimaryVariants().isEmpty()
                    || objective.getCorrectiveScenarios() == null || objective.getCorrectiveScenarios().isEmpty()) {
                throw new IllegalArgumentException("Each learning objective needs a unique identifier, title, primary variants and corrective scenarios");
            }
            var scenarioIds = new HashSet<String>();
            for (var scenario : objective.getCorrectiveScenarios()) {
                GuidedAttempt.validateScenario(scenario);
                if (!validId(scenario.getId()) || !scenarioIds.add(scenario.getId()) || !validOptionIds(scenario.getOptions())) {
                    throw new IllegalArgumentException("A corrective scenario has an invalid or duplicate identifier");
                }
            }
            for (var primary : objective.getPrimaryVariants()) {
                GuidedAttempt.validatePrimary(primary);
                var links = primary.getCorrectiveScenarioIds();
                if (!validId(primary.getId()) || !primaryIds.add(primary.getId()) || !validOptionIds(primary.getOptions())
                        || primary.getCorrectiveScenario() != null || links == null || links.isEmpty()
                        || !scenarioIds.containsAll(links) || new HashSet<>(links).size() != links.size()) {
                    throw new IllegalArgumentException("Each primary variant needs a unique identifier and valid corrective links within its learning objective");
                }
            }
        }
    }

    static Selection select(Objective objective, List<GuidedAttempt> previousAttempts, int index) {
        var seenPrimary = new HashSet<String>();
        var seenCorrective = new HashSet<String>();
        Selection last = null;
        for (var attempt : previousAttempts) {
            last = attempt.getQuestionSelections().get(index);
            seenPrimary.add(last.primaryVariantId());
            if (!attempt.getCommitted().get(index).isPrimaryCorrect()) seenCorrective.add(last.correctiveScenarioId());
        }
        var candidates = objective.getPrimaryVariants().stream().map(TemplateQuestion::getId).toList();
        String primaryId = choose(candidates, seenPrimary, last == null ? null : last.primaryVariantId());
        var primary = primary(objective, primaryId);
        return new Selection(objective.getId(), primaryId,
                choose(primary.getCorrectiveScenarioIds(), seenCorrective, last == null ? null : last.correctiveScenarioId()));
    }

    private static String choose(List<String> candidates, Set<String> seen, String previous) {
        var unseen = candidates.stream().filter(id -> !seen.contains(id)).toList();
        var preferred = unseen.isEmpty() ? candidates : unseen;
        var different = preferred.stream().filter(id -> !id.equals(previous)).toList();
        var pool = different.isEmpty() ? preferred : different;
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    static Question resolve(Objective objective, Selection selection) {
        if (!objective.getId().equals(selection.objectiveId())) throw new IllegalStateException("Stored objective does not match its pinned definition");
        var primary = primary(objective, selection.primaryVariantId());
        if (!primary.getCorrectiveScenarioIds().contains(selection.correctiveScenarioId())) {
            throw new IllegalStateException("Stored corrective scenario does not match its primary variant");
        }
        var corrective = objective.getCorrectiveScenarios().stream().filter(item -> item.getId().equals(selection.correctiveScenarioId()))
                .findFirst().orElseThrow();
        return new Question(primary, corrective);
    }

    private static TemplateQuestion primary(Objective objective, String id) {
        return objective.getPrimaryVariants().stream().filter(question -> question.getId().equals(id)).findFirst().orElseThrow();
    }

    private static boolean validOptionIds(List<AssignmentTemplate.AnswerOption> options) {
        return options.stream().allMatch(option -> validId(option.getId()));
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,100}");
    }

    private GuidedQuestionBank() {}
}
