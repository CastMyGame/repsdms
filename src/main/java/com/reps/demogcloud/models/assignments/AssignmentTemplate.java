package com.reps.demogcloud.models.assignments;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Document(collection = "assignment_templates")
public class AssignmentTemplate {
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String tenantSchoolId;
    @org.springframework.data.annotation.Version
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Long persistenceRevision;

    @Id
    private String id;               // will map from legacy assignmentId
    private String name;
    private String infractionName;
    private int level;

    private boolean createdBySystem = false;
    private String createdByUserId;
    private String schoolId;

    // How broad this template applies
    private Scope scope = Scope.SYSTEM_DEFAULT;

    // Optional: avoid “zombie” templates
    private boolean active = true;

    private Instant createdAt;
    private Instant updatedAt;

    private List<TemplateQuestion> questions;

    // Null preserves legacy inference from the pinned question types.
    private CompletionPolicy completionPolicy;
    private Integer guidedFormatVersion;
    private Integer guidedQuestionCount;
    private List<GuidedQuestionBank.Objective> learningObjectives;
    private Integer explanationSeconds;
    private Integer passingPercent;
    private Boolean randomizeGuidedAnswers;

    private Visibility visibility = Visibility.PRIVATE;

    public enum Visibility {
        PRIVATE,  // only owner sees it unless explicitly linked
        SCHOOL    // visible/shareable inside the same school
        // later: DISTRICT, PUBLIC, etc.
    }


    public enum Scope {
        SYSTEM_DEFAULT,   // REPS default
        SCHOOL_DEFAULT,   // default for a school
        TEACHER_DEFAULT   // default for a specific teacher
    }

    public enum QuestionType {
        READING_MC,
        EXPLORATORY_OPEN,
        EXPLORATORY_RADIO
    }

    public enum CompletionPolicy {
        AUTOMATIC,
        STAFF_REVIEW
    }

    public enum SelectionMode {
        SINGLE,
        MULTIPLE
    }

    public enum GradingMode {
        ALL_CORRECT,
        ANY_CORRECT
    }

    public enum RetryMode {
        TEXT // future: IMAGE, etc.
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class TemplateQuestion {
        private String id;                 // "q1", UUID, etc.
        private int order;                 // display order
        private QuestionType type;
        private boolean required = true;

        // Shared text fields
        private String prompt;             // what student answers
        private String title;              // optional header

        // Reading passage (for READING_MC)
        private String passageBody;
        private List<String> passageReferences;

        // Options (for READING_MC and EXPLORATORY_RADIO)
        private List<AnswerOption> options;
        private SelectionMode selectionMode;   // SINGLE / MULTIPLE
        private GradingMode gradingMode;       // ALL_CORRECT / ANY_CORRECT

        // Retry block (for READING_MC)
        private RetryConfig retry;

        // Open-ended config (for EXPLORATORY_OPEN)
        private Integer minLength;
        private Integer maxLength;
        private Boolean graded;               // optional: not used yet
        private CorrectiveScenario correctiveScenario;
        private List<String> correctiveScenarioIds;
    }

    @Data
    public static class CorrectiveScenario {
        private String id;
        private String prompt;
        private List<AnswerOption> options;
        private String explanation;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class AnswerOption {
        private String id;        // "1", "A", "agree", etc.
        private String label;
        private boolean correct;  // for READING_MC; ignored for EXPLORATORY_RADIO
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RetryConfig {
        private boolean enabled;
        private RetryMode mode;              // TEXT for now
        private String textToCopy;
        private Integer requiredAccuracyPercent; // null → default 80% on frontend
    }
}
