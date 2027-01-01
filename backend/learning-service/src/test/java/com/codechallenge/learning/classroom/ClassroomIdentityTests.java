package com.codechallenge.learning.classroom;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ClassroomIdentityTests {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void distinguishesUserSessionsFromDelegatedIntrospectionResults() throws Exception {
        var session = json.readValue(
                """
                {"active":true,"sub":"11111111-1111-4111-8111-111111111111","roles":["INSTRUCTOR"]}
                """,
                ClassroomIdentity.Actor.class);
        var admission = json.readValue(
                """
                {"active":true,"sub":"11111111-1111-4111-8111-111111111111","roles":["INSTRUCTOR"],
                 "act":{"sub":"submission-service"},"aud":["learning-service"],
                 "scope":"submission:admission","sid":"22222222-2222-4222-8222-222222222222","exp":1893456000}
                """,
                ClassroomIdentity.Actor.class);

        assertThat(session.userSession()).isTrue();
        assertThat(admission.userSession()).isFalse();
    }
}
