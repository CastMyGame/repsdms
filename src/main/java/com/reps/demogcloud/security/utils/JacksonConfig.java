package com.reps.demogcloud.security.utils;

import com.fasterxml.jackson.annotation.JsonFilter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.PropertyWriter;
import com.fasterxml.jackson.databind.ser.impl.SimpleBeanPropertyFilter;
import com.fasterxml.jackson.databind.ser.impl.SimpleFilterProvider;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import com.reps.demogcloud.models.assignments.AssignmentWork;
import com.reps.demogcloud.models.punishment.FieldOptionElement;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;

@Configuration
public class JacksonConfig {
    private static final String ASSIGNMENT_ANSWER_KEY = "assignmentAnswerKey";
    private static final String GUIDED_TEMPLATE = "guidedTemplate";

    @JsonFilter(ASSIGNMENT_ANSWER_KEY)
    private abstract static class AssignmentAnswerOptionResponse {}

    @JsonFilter(GUIDED_TEMPLATE)
    private abstract static class AssignmentTemplateResponse {}

    @JsonIgnoreProperties({"guidedAttempt", "previousGuidedAttempts"})
    @JsonFilter("assignmentWork")
    private abstract static class AssignmentWorkResponse {}

    private static boolean studentResponse() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_STUDENT".equalsIgnoreCase(authority.getAuthority()));
    }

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
        mapper.addMixIn(AssignmentTemplate.class, AssignmentTemplateResponse.class);
        mapper.addMixIn(AssignmentWork.class, AssignmentWorkResponse.class);
        var filters = new SimpleFilterProvider().addFilter(ASSIGNMENT_ANSWER_KEY, new SimpleBeanPropertyFilter() {
            @Override
            protected boolean include(PropertyWriter property) {
                return !"correct".equals(property.getName()) || !studentResponse();
            }
        });
        filters.addFilter(GUIDED_TEMPLATE, new SimpleBeanPropertyFilter() {
            @Override
            public void serializeAsField(Object bean, JsonGenerator generator, SerializerProvider provider, PropertyWriter property) throws Exception {
                if (studentResponse() && ("learningObjectives".equals(property.getName())
                        || ("questions".equals(property.getName()) && ((AssignmentTemplate) bean).getGuidedFormatVersion() != null))) return;
                super.serializeAsField(bean, generator, provider, property);
            }
        });
        filters.addFilter("assignmentWork", new SimpleBeanPropertyFilter() {
            @Override protected boolean include(PropertyWriter property) {
                return !"restorativeResolution".equals(property.getName()) || !studentResponse();
            }
        });
        mapper.setFilterProvider(filters);
        return mapper;
    }
}
