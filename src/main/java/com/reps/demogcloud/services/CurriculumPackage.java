package com.reps.demogcloud.services;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.reps.demogcloud.models.assignments.*;
import com.reps.demogcloud.models.assignments.AssignmentTemplate.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

record CurriculumPackage(int schema, String version, List<Entry> entries) {
    record Entry(String catalogId, String category, int level, String title,
                 List<Objective> objectives, String reflection) {}
    record Objective(String title, List<Primary> variants, List<Correction> corrections) {}
    record Primary(String context, String prompt, List<String> choices, int correct) {}
    record Correction(String prompt, List<String> choices, int correct, String explanation) {}

    static final List<String> CATEGORIES = List.of("Tardy", "Unauthorized Device/Cell Phone",
            "Disruptive Behavior", "Horseplay", "Dress Code", "Inappropriate Language");
    static final String PREFIX = "reps:curriculum:";
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .withCoercionConfig(com.fasterxml.jackson.databind.type.LogicalType.Textual, config -> {
                for (var shape : List.of(com.fasterxml.jackson.databind.cfg.CoercionInputShape.Integer,
                        com.fasterxml.jackson.databind.cfg.CoercionInputShape.Float,
                        com.fasterxml.jackson.databind.cfg.CoercionInputShape.Boolean))
                    config.setCoercion(shape, com.fasterxml.jackson.databind.cfg.CoercionAction.Fail);
            })
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).build();

    static CurriculumPackage parse(String raw) {
        try {
            require(raw.getBytes(StandardCharsets.UTF_8).length <= 4_000_000, "Package exceeds 4 MB");
            var pack = JSON.readValue(raw, CurriculumPackage.class);
            require(pack.schema == 1 && !"legacy".equals(pack.version) && pack.version.matches("[a-z0-9][a-z0-9.-]{0,47}") &&
                    pack.entries.size() == 24, "Expected schema 1, stable version and 24 entries");
            var ids = new HashSet<String>();
            var keys = new HashSet<String>();
            for (var entry : pack.entries) {
                require(CATEGORIES.contains(entry.category) && entry.level >= 1 && entry.level <= 4
                        && keys.add(entry.category + entry.level) && entry.catalogId.matches("[A-Za-z0-9_-]{1,80}")
                        && ids.add(entry.catalogId.toLowerCase(Locale.ROOT)), "Invalid or duplicate catalog key");
                var template = pack.compile(entry);
                if (entry.level == 4) AssignmentWork.reflection(template);
                else AssignmentWork.assigned(template);
            }
            return pack;
        } catch (java.io.IOException | NullPointerException ex) {
            throw new IllegalArgumentException("Invalid curriculum JSON or missing field", ex);
        }
    }

    static String digest(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    private static String text(String value) {
        require(!value.isBlank() && value.length() <= 4000, "Blank or oversized content");
        return value;
    }

    private static List<AnswerOption> options(List<String> labels, int correct) {
        require(labels.size() == 4 && correct >= 0 && correct < 4 &&
                labels.stream().map(s -> s.strip().toLowerCase(Locale.ROOT)).distinct().count() == 4,
                "Four distinct answers and a valid zero-based answer index required");
        var result = new ArrayList<AnswerOption>();
        for (int i = 0; i < 4; i++) {
            var option = new AnswerOption();
            option.setId("a" + i);
            option.setLabel(text(labels.get(i)));
            option.setCorrect(i == correct);
            result.add(option);
        }
        return result;
    }

    AssignmentTemplate compile(Entry entry) {
        var t = new AssignmentTemplate();
        t.setId(PREFIX + version + ":" + entry.catalogId);
        t.setInfractionName(entry.category);
        t.setLevel(entry.level);
        t.setName(text(entry.title));
        t.setCreatedBySystem(true);
        t.setScope(Scope.SYSTEM_DEFAULT);
        t.setVisibility(Visibility.SCHOOL);
        t.setActive(true);
        if (entry.level == 4) {
            require(entry.objectives == null, "Reflection cannot have grading objectives");
            t.setCompletionPolicy(CompletionPolicy.STAFF_REVIEW);
            var q = new TemplateQuestion();
            q.setId("reflection");
            q.setOrder(1);
            q.setType(QuestionType.EXPLORATORY_OPEN);
            q.setPrompt(text(entry.reflection));
            q.setMaxLength(3000);
            t.setQuestions(List.of(q));
            return t;
        }
        require(entry.reflection == null && entry.objectives.size() == 5 &&
                entry.objectives.stream().map(Objective::title).distinct().count() == 5, "Five objectives required");
        t.setCompletionPolicy(CompletionPolicy.AUTOMATIC);
        t.setGuidedFormatVersion(2);
        t.setGuidedQuestionCount(5);
        t.setRandomizeGuidedAnswers(true);
        t.setPassingPercent(80);
        t.setExplanationSeconds(60);
        var bank = new ArrayList<GuidedQuestionBank.Objective>();
        for (var source : entry.objectives) {
            require(source.variants.size() == 3 && source.variants.stream().map(Primary::prompt).distinct().count() == 3
                    && source.corrections.size() >= 2 && source.corrections.stream().map(Correction::prompt)
                    .distinct().count() == source.corrections.size(), "Expected three variants and at least two corrections");
            var objective = new GuidedQuestionBank.Objective();
            objective.setId("o" + bank.size());
            objective.setTitle(text(source.title));
            var scenarios = new ArrayList<CorrectiveScenario>();
            for (var c : source.corrections) {
                var scenario = new CorrectiveScenario();
                scenario.setId(objective.getId() + "c" + scenarios.size());
                scenario.setPrompt(text(c.prompt));
                scenario.setOptions(options(c.choices, c.correct));
                scenario.setExplanation(text(c.explanation));
                scenarios.add(scenario);
            }
            objective.setCorrectiveScenarios(scenarios);
            var variants = new ArrayList<TemplateQuestion>();
            for (var v : source.variants) {
                var q = new TemplateQuestion();
                q.setId(objective.getId() + "v" + variants.size());
                q.setOrder(bank.size() + 1);
                q.setType(QuestionType.READING_MC);
                q.setSelectionMode(SelectionMode.SINGLE);
                q.setPassageBody(text(v.context));
                q.setPrompt(text(v.prompt));
                q.setOptions(options(v.choices, v.correct));
                q.setCorrectiveScenarioIds(scenarios.stream().map(CorrectiveScenario::getId).toList());
                variants.add(q);
            }
            objective.setPrimaryVariants(variants);
            bank.add(objective);
        }
        t.setLearningObjectives(bank);
        return t;
    }
}
