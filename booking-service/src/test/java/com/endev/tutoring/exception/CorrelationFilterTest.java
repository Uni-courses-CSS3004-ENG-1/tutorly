package com.endev.tutoring.exception;

import com.endev.tutoring.BookingServiceApplication;
import com.endev.tutoring.controller.LessonController;
import com.endev.tutoring.model.Lesson;
import com.endev.tutoring.model.LessonId;
import com.endev.tutoring.model.LessonStatus;
import com.endev.tutoring.security.SecurityConfig;
import com.endev.tutoring.service.LessonRegistrationService;
import com.endev.tutoring.service.LessonWorkflowService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static com.endev.tutoring.security.TestTokens.student;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

// One id per request, chosen by CorrelationFilter before Spring Security: the response header,
// the error body and the 401/403 bodies all carry that same value. The web slice picks the filter up
// (it is a servlet Filter); SecurityConfig is imported and the services are mocked.
@WebMvcTest(LessonController.class)
@ContextConfiguration(classes = BookingServiceApplication.class)
@Import(SecurityConfig.class)
class CorrelationFilterTest {

    private static final UUID ID = UUID.fromString("7d3f0a52-1c2b-4c55-9a51-2f9d0c1e4b6a");
    private static final String UUID_SHAPE = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @MockitoBean
    private LessonRegistrationService registration;

    @MockitoBean
    private LessonWorkflowService workflow;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private String bodyId(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString()).get("correlationId").asText();
    }

    @Nested
    @DisplayName("the response header and the error body")
    class HeaderAndBody {

        @Test
        void aCleanHeaderIsEchoedOnASuccess() throws Exception {
            when(registration.find(ID)).thenReturn(new Lesson(ID, new LessonId("LES-2026-0042"),
                    LessonStatus.REQUESTED, "Algebra"));

            MockHttpServletResponse response = mvc.perform(get("/api/v1/lessons/{id}", ID).with(student())
                    .header("X-Correlation-Id", "tutor-4421")).andReturn().getResponse();

            assertAll(
                    () -> assertEquals(200, response.getStatus()),
                    () -> assertEquals("tutor-4421", response.getHeader("X-Correlation-Id")));
        }

        @Test
        void noHeaderGetsOneUuidInTheHeaderAndTheBody() throws Exception {
            when(registration.find(ID)).thenThrow(new LessonNotFoundException(ID));

            MockHttpServletResponse response = mvc.perform(get("/api/v1/lessons/{id}", ID).with(student()))
                    .andReturn().getResponse();

            String header = response.getHeader("X-Correlation-Id");
            assertAll(
                    () -> assertEquals(404, response.getStatus()),
                    () -> assertTrue(header.matches(UUID_SHAPE), header + " is not a UUID"),
                    () -> assertEquals(header, bodyId(response)));
        }

        @Test
        void a65CharacterHeaderIsReplacedAndTheBodyMatchesTheHeader() throws Exception {
            when(registration.find(ID)).thenThrow(new LessonNotFoundException(ID));
            String tooLong = "t".repeat(65);

            MockHttpServletResponse response = mvc.perform(get("/api/v1/lessons/{id}", ID).with(student())
                    .header("X-Correlation-Id", tooLong)).andReturn().getResponse();

            String header = response.getHeader("X-Correlation-Id");
            assertAll(
                    () -> assertNotEquals(tooLong, header),
                    () -> assertTrue(header.matches(UUID_SHAPE)),
                    () -> assertEquals(header, bodyId(response)));
        }

        @Test
        void aHeaderWithASpaceIsReplaced() throws Exception {
            when(registration.find(ID)).thenThrow(new LessonNotFoundException(ID));

            MockHttpServletResponse response = mvc.perform(get("/api/v1/lessons/{id}", ID).with(student())
                    .header("X-Correlation-Id", "tutor 4421")).andReturn().getResponse();

            String header = response.getHeader("X-Correlation-Id");
            assertAll(
                    () -> assertTrue(header.matches(UUID_SHAPE)),
                    () -> assertEquals(header, bodyId(response)));
        }
    }

    // Written by SecurityErrors inside the security filters, after CorrelationFilter: no second id.
    @Nested
    @DisplayName("401 and 403 bodies")
    class SecurityBodies {

        @Test
        void a401CarriesTheCallersId() throws Exception {
            MockHttpServletResponse response = mvc.perform(get("/api/v1/lessons/{id}", ID)
                    .header("X-Correlation-Id", "tutor-401")).andReturn().getResponse();

            assertAll(
                    () -> assertEquals(401, response.getStatus()),
                    () -> assertEquals("tutor-401", response.getHeader("X-Correlation-Id")),
                    () -> assertEquals("tutor-401", bodyId(response)));
        }

        @Test
        void a401WithoutAHeaderUsesTheSameMintedId() throws Exception {
            MockHttpServletResponse response = mvc.perform(get("/api/v1/lessons/{id}", ID))
                    .andReturn().getResponse();

            String header = response.getHeader("X-Correlation-Id");
            assertAll(
                    () -> assertEquals(401, response.getStatus()),
                    () -> assertTrue(header.matches(UUID_SHAPE)),
                    () -> assertEquals(header, bodyId(response)));
        }

        @Test
        void a403CarriesTheCallersId() throws Exception {
            MockHttpServletResponse response = mvc.perform(post("/api/v1/lessons/{id}/confirm", ID)
                    .with(student()).header("X-Correlation-Id", "tutor-403")).andReturn().getResponse();

            assertAll(
                    () -> assertEquals(403, response.getStatus()),
                    () -> assertEquals("tutor-403", response.getHeader("X-Correlation-Id")),
                    () -> assertEquals("tutor-403", bodyId(response)));
        }
    }

    // Tomcat's /error dispatch after a rejected URL: the filter runs again and keeps the first id
    @Nested
    @DisplayName("the error dispatch")
    class ErrorDispatch {

        @Test
        void keepsTheIdTheFirstPassChose() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
            request.setDispatcherType(DispatcherType.ERROR);
            request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/api/v1/lessons//confirm");
            MockHttpServletResponse response = new MockHttpServletResponse();
            response.setHeader("X-Correlation-Id", "tutor-err");
            AtomicReference<String> seen = new AtomicReference<>();

            new CorrelationFilter().doFilter(request, response,
                    (req, res) -> seen.set(CorrelationId.current()));

            assertAll(
                    () -> assertEquals("tutor-err", seen.get(), "the 401 handler would read this"),
                    () -> assertEquals("tutor-err", response.getHeader("X-Correlation-Id")));
        }
    }

    @Nested
    @DisplayName("clean()")
    class Clean {

        @Test
        void keepsAUsableIdUpTo64Characters() {
            assertAll(
                    () -> assertEquals("tutor-4421", CorrelationFilter.clean("tutor-4421")),
                    () -> assertEquals("a".repeat(64), CorrelationFilter.clean("a".repeat(64))));
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "tutor 4421", "tutor-4421\nlogin: token issued for dana", "\t"})
        void replacesMissingBlankOrSpacedIdsWithAUuid(String raw) {
            assertTrue(CorrelationFilter.clean(raw).matches(UUID_SHAPE));
        }

        @Test
        void replacesAnIdLongerThan64() {
            assertTrue(CorrelationFilter.clean("a".repeat(65)).matches(UUID_SHAPE));
        }
    }
}
