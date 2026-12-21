package com.reps.demogcloud.security.utils;

import com.reps.demogcloud.models.assignments.AssignmentTemplate.AnswerOption;
import com.reps.demogcloud.models.assignments.AssignmentWork;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;

class AssignmentAnswerSerializationTest {
    private final AnswerOption option = new AnswerOption("answer-id", "Readable choice", true);
    private final com.fasterxml.jackson.databind.ObjectMapper mapper = new JacksonConfig().objectMapper();

    @AfterEach void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test void studentJsonPreservesChoiceIdentityAndTextAndOmitsGradingKey() {
        authenticate("ROLE_STUDENT", "ROLE_TEACHER");
        var result = mapper.valueToTree(option);
        assertEquals("answer-id", result.get("id").asText());
        assertEquals("Readable choice", result.get("label").asText());
        assertFalse(result.has("correct"));
        assertTrue(AssignmentWork.copy(option, AnswerOption.class).isCorrect());
    }

    @Test void teacherJsonKeepsTheAnswerKeyForAuthoring() throws Exception {
        authenticate("ROLE_TEACHER");
        var result = mapper.readValue(mapper.writeValueAsBytes(option), AnswerOption.class);
        assertEquals(option, result);
    }

    private void authenticate(String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "synthetic@example.test", null, AuthorityUtils.createAuthorityList(roles)));
    }
}
