package com.reps.demogcloud.models.assignments;

import lombok.Data;
import java.time.Instant;
import java.util.*;

/** Additive case-local work; never reuses the behavior description as answer storage. */
@Data
public class AssignmentWork {
    private long version;
    private String state = "ASSIGNED";
    private String unavailableReason;
    private AssignmentTemplate template;
    private Map<String, Answer> answers = new LinkedHashMap<>();
    private String currentQuestionId;
    private List<Submission> submissions = new ArrayList<>();
    private String feedback;
    private String lastActionId;
    private String lastActionDigest;
    private Instant savedAt;
    private String offerDecisionBy;
    private Instant offerDecisionAt;
    private GuidedAttempt guidedAttempt;
    private List<GuidedAttempt> previousGuidedAttempts = new ArrayList<>();
    private RestorativeResolution restorativeResolution;

    public record RestorativeResolution(String teacherEmail, Instant resolvedAt, String reason) {}

    @Data public static class Answer {
        private String text;
        private List<String> optionIds = new ArrayList<>();
        private String retryText;
    }
    @Data public static class Submission {
        private String id;
        private Instant submittedAt;
        private Map<String, Answer> answers;
        private AssignmentTemplate template;
        private String outcome = "SUBMITTED";
        private String reviewer;
        private String feedback;
        private Instant reviewedAt;
    }
    public static AssignmentWork unavailable(String reason) {
        var work = new AssignmentWork(); work.state = "UNAVAILABLE"; work.unavailableReason = reason; return work;
    }
    public static AssignmentWork reflection(AssignmentTemplate template) {
        if (template == null || template.getLevel() != 4 || !template.isActive()
                || !template.isCreatedBySystem() || template.getScope() != AssignmentTemplate.Scope.SYSTEM_DEFAULT
                || template.getId() == null || template.getId().isBlank()
                || template.getCompletionPolicy() != AssignmentTemplate.CompletionPolicy.STAFF_REVIEW
                || template.getGuidedFormatVersion() != null || template.getQuestions() == null
                || template.getQuestions().stream().anyMatch(q -> q == null
                    || q.getType() != AssignmentTemplate.QuestionType.EXPLORATORY_OPEN
                    || q.getPrompt() == null || q.getPrompt().isBlank())
                || template.getQuestions().stream().noneMatch(q -> q.isRequired()))
            throw new IllegalArgumentException("An approved written reflection is required");
        return assigned(template);
    }

    public static AssignmentWork assigned(AssignmentTemplate template) {
        var work = new AssignmentWork();
        work.template = copy(template, AssignmentTemplate.class);
        if (template.getGuidedFormatVersion() != null) GuidedAttempt.validateTemplate(work.template);
        validateTemplateSize(work.template);
        if (GuidedQuestionBank.usesBank(work.template)) {
            work.guidedAttempt = GuidedAttempt.start(work.template, 1);
            work.currentQuestionId = work.guidedAttempt.questionAt(work.template, 0).primary().getId();
            return work;
        }
        if (work.template.getQuestions() == null || work.template.getQuestions().isEmpty())
            throw new IllegalArgumentException("Assignment template has no supported questions");
        if(work.template.getQuestions().size()>200) throw new IllegalArgumentException("Assignment template has too many questions");
        var ids = new HashSet<String>();
        for (int i=0;i<work.template.getQuestions().size();i++) {
            var q = work.template.getQuestions().get(i);
            if (q == null || q.getType() == null) throw new IllegalArgumentException("Unsupported assignment question");
            if (q.getId()==null || q.getId().isBlank()) q.setId("q"+(i+1));
            if(q.getId().length()>100 || q.getId().contains(".") || q.getId().contains("$") || q.getId().indexOf(0)>=0)
                throw new IllegalArgumentException("Unsupported assignment question identifier");
            if (!ids.add(q.getId())) throw new IllegalArgumentException("Duplicate question identifier");
            if(q.getMinLength()!=null && q.getMinLength()<0 || q.getMaxLength()!=null && q.getMaxLength()<0
                    || q.getMinLength()!=null && q.getMaxLength()!=null && q.getMinLength()>q.getMaxLength())
                throw new IllegalArgumentException("Invalid assignment answer length limits");
            if(q.isRequired() && q.getType()==AssignmentTemplate.QuestionType.EXPLORATORY_OPEN && Integer.valueOf(0).equals(q.getMaxLength()))
                throw new IllegalArgumentException("Required answer cannot have a zero maximum length");
            var optionIds=new HashSet<String>();
            if(q.getOptions()!=null) for(var option:q.getOptions())
                if(option==null || option.getId()==null || option.getId().isBlank() || !optionIds.add(option.getId()))
                    throw new IllegalArgumentException("Invalid assignment option identifiers");
            if(q.isRequired() && q.getType()!=AssignmentTemplate.QuestionType.EXPLORATORY_OPEN) {
                if(q.getOptions()==null || q.getOptions().isEmpty()) throw new IllegalArgumentException("Required selection has no options");
                if(q.getType()==AssignmentTemplate.QuestionType.READING_MC && q.getOptions().stream().noneMatch(AssignmentTemplate.AnswerOption::isCorrect)
                        && (q.getRetry()==null || !q.getRetry().isEnabled() || q.getRetry().getTextToCopy()==null || q.getRetry().getTextToCopy().isBlank()))
                    throw new IllegalArgumentException("Required reading has neither a correct answer nor a retry");
            }
        }
        work.currentQuestionId = work.template.getQuestions().get(0).getId();
        if (work.template.getGuidedFormatVersion() != null) work.guidedAttempt = GuidedAttempt.start(work.template, 1);
        return work;
    }
    public static void validateTemplateSize(AssignmentTemplate template) {
        try {
            if (new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsBytes(template).length > 262144)
                throw new IllegalArgumentException("Assignment template is too large to attach safely");
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalArgumentException("Invalid assignment template");
        }
    }
    public static <T> T copy(T value, Class<T> type) {
        T copied=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().convertValue(value,type);
        // HTTP-ignored ownership is copied only from trusted server-side snapshots, never input JSON.
        if(value instanceof AssignmentTemplate source && copied instanceof AssignmentTemplate target) owner(source,target);
        if(value instanceof AssignmentWork source && copied instanceof AssignmentWork target) {
            owner(source.getTemplate(),target.getTemplate());
            if(source.getSubmissions()!=null && target.getSubmissions()!=null)
                for(int i=0;i<source.getSubmissions().size();i++)if(source.getSubmissions().get(i)!=null && target.getSubmissions().get(i)!=null)
                    owner(source.getSubmissions().get(i).getTemplate(),target.getSubmissions().get(i).getTemplate());
        }
        if(value instanceof Submission source && copied instanceof Submission target)owner(source.getTemplate(),target.getTemplate());
        return copied;
    }
    private static void owner(AssignmentTemplate source,AssignmentTemplate target){if(source!=null && target!=null){target.setTenantSchoolId(source.getTenantSchoolId());target.setPersistenceRevision(source.getPersistenceRevision());}}
}
