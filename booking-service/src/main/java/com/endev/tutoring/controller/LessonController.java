package com.endev.tutoring.controller;

import com.endev.tutoring.dto.ApiError;
import com.endev.tutoring.dto.CreateLessonRequest;
import com.endev.tutoring.dto.LessonResponse;
import com.endev.tutoring.service.LessonRegistrationService;
import com.endev.tutoring.service.LessonWorkflowService;

import com.endev.tutoring.model.Lesson;
import com.endev.tutoring.model.LessonId;
import com.endev.tutoring.security.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

// HTTP adapter for lessons. The entity remains behind the registration service.
@RestController
@RequestMapping(path = "/api/v1/lessons", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Lessons", description = "Create lessons, find them by UUID, and move their status")
public class LessonController {

    private final LessonRegistrationService registration;
    private final LessonWorkflowService workflow;

    public LessonController(LessonRegistrationService registration, LessonWorkflowService workflow) {
        this.registration = registration;
        this.workflow = workflow;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Create a lesson")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Lesson created",
                    headers = @Header(name = "Location", description = "URI of the created lesson",
                            schema = @Schema(type = "string", format = "uri")),
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = LessonResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid lesson request",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "tutorId or studentId does not exist",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Business key already exists",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<LessonResponse> create(@Valid @RequestBody CreateLessonRequest request) {
        Lesson lesson = registration.create(new LessonId(request.businessKey()), request.subject(),
                request.tutorId(), request.studentId());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(lesson.id())
                .toUri();
        return ResponseEntity.created(location).body(LessonResponse.from(lesson));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Find a lesson by its UUID")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Lesson found",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = LessonResponse.class))),
            @ApiResponse(responseCode = "400", description = "Identifier is not a UUID",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Lesson not found",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<LessonResponse> get(@PathVariable(name = "id") UUID id) {
        return ResponseEntity.ok(LessonResponse.from(registration.find(id)));
    }

    // The locked action. There is no request body: the actor is the checked token's subject,
    // so a JSON field named actor or role cannot change who confirmed it.
    @PostMapping("/{id}/confirm")
    @Operation(summary = "Confirm a requested lesson (TUTOR only)")
    @ApiResponses({
            @ApiResponse(responseCode = "200",
                    description = "Lesson confirmed and payment held; status is CONFIRMED. A repeat returns it unchanged",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = LessonResponse.class))),
            @ApiResponse(responseCode = "400", description = "Identifier is not a UUID",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "valid token required",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "not allowed for your role (a STUDENT)",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Lesson not found",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "The lesson rules refuse the move",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "422",
                    description = "DOWNSTREAM_REJECTED: the payment provider refused the hold (4xx); still REQUESTED",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "503",
                    description = "DOWNSTREAM: the payment provider timed out or answered 429/5xx; still REQUESTED",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<LessonResponse> confirm(@PathVariable(name = "id") UUID id,
                                                  Authentication authentication) {
        return ResponseEntity.ok(LessonResponse.from(workflow.confirm(id, Caller.from(authentication))));
    }

    // CONFIRMED -> COMPLETED: the lesson happened and the payment hold is released.
    @PostMapping("/{id}/complete")
    @Operation(summary = "Mark a confirmed lesson as completed (TUTOR only)")
    @ApiResponse(responseCode = "200", description = "Lesson completed; status is COMPLETED")
    @ApiResponse(responseCode = "401", description = "valid token required",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "A STUDENT, or another tutor's lesson",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Lesson not found",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The lesson rules refuse the move",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public LessonResponse complete(@PathVariable(name = "id") UUID id, Authentication authentication) {
        return LessonResponse.from(workflow.complete(id, Caller.from(authentication)));
    }

    // REQUESTED or CONFIRMED -> CANCELLED, by the lesson's tutor or its student. A held payment is refunded.
    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel a lesson (its tutor or its student)")
    @ApiResponse(responseCode = "200", description = "Lesson cancelled; status is CANCELLED")
    @ApiResponse(responseCode = "401", description = "valid token required",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "Not your lesson",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Lesson not found",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The lesson rules refuse the move",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public LessonResponse cancel(@PathVariable(name = "id") UUID id, Authentication authentication) {
        return LessonResponse.from(workflow.cancel(id, Caller.from(authentication)));
    }
}
