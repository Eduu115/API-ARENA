package com.apiarena.authservice.restcontroller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.apiarena.authservice.model.dto.TeacherApplicationCodeRequest;
import com.apiarena.authservice.model.dto.TeacherApplicationDTO;
import com.apiarena.authservice.model.dto.TeacherApplicationRequest;
import com.apiarena.authservice.model.dto.TeacherApplicationStatusDTO;
import com.apiarena.authservice.model.services.TeacherApplicationService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** The signed-in user's own teacher access application (/:locale/teacher/apply). */
@RestController
@RequestMapping("/api/auth/me/teacher-application")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Teacher application")
@RequiredArgsConstructor
public class TeacherApplicationController {

    private final TeacherApplicationService teacherApplicationService;

    @GetMapping
    @Operation(summary = "My teacher request", description = "Prerequisites (verified email, 2FA, student) and the latest request")
    public ResponseEntity<TeacherApplicationStatusDTO> status(Authentication auth) {
        return ResponseEntity.ok(teacherApplicationService.status(auth.getName()));
    }

    @PostMapping("/email-code")
    @Operation(summary = "Send institutional email code", description = "6-digit code, 10 minutes, single use. 1 per minute, 5 per hour")
    public ResponseEntity<Void> sendCode(
            @Valid @RequestBody TeacherApplicationCodeRequest request, Authentication auth) {
        teacherApplicationService.sendInstitutionalCode(auth.getName(), request.institutionalEmail());
        return ResponseEntity.noContent().build();
    }

    @PostMapping
    @Operation(summary = "Submit teacher request", description = "Needs the code sent to the institutional email")
    public ResponseEntity<TeacherApplicationDTO> submit(
            @Valid @RequestBody TeacherApplicationRequest request, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(teacherApplicationService.submit(auth.getName(), request));
    }
}
