package com.reps.demogcloud.security.utils;

import com.fasterxml.jackson.annotation.JsonFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.PropertyWriter;
import com.fasterxml.jackson.databind.ser.impl.SimpleBeanPropertyFilter;
import com.fasterxml.jackson.databind.ser.impl.SimpleFilterProvider;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import com.reps.demogcloud.models.punishment.FieldOptionElement;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;

@Configuration
public class JacksonConfig {
    private static final String ASSIGNMENT_ANSWER_KEY = "assignmentAnswerKey";

    @JsonFilter(ASSIGNMENT_ANSWER_KEY)
    private abstract static class AssignmentAnswerOptionResponse {}

    @Bean
    public ObjectMapper objectMapper() {
        ObjectMapper mapper = new ObjectMapper();

        // ✅ Add Java time support (Instant, LocalDateTime, etc.)
        mapper.registerModule(new JavaTimeModule());

        // ✅ Critical for java.time: serialize as ISO-8601 strings instead of timestamps
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        // Your custom serializer stays the same
        SimpleModule module = new SimpleModule();
        module.addSerializer(FieldOptionElement.class, new FieldOptionElementSerializer());
        mapper.registerModule(module);

        // Covers current and legacy responses, including embedded case and submission snapshots.
        // Internal snapshot copies and Mongo persistence retain the grading data.
        mapper.addMixIn(AssignmentTemplate.AnswerOption.class, AssignmentAnswerOptionResponse.class);
        mapper.setFilterProvider(new SimpleFilterProvider().addFilter(ASSIGNMENT_ANSWER_KEY, new SimpleBeanPropertyFilter() {
            @Override
            protected boolean include(PropertyWriter property) {
                if (!"correct".equals(property.getName())) return true;
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                return authentication == null || authentication.getAuthorities().stream()
                        .noneMatch(authority -> "ROLE_STUDENT".equalsIgnoreCase(authority.getAuthority()));
            }
        }));
        return mapper;
    }
}
