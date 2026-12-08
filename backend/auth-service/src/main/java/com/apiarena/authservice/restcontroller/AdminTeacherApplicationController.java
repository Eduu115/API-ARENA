package com.apiarena.authservice.restcontroller;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.apiarena.authservice.model.dto.TeacherApplicationDTO;
import com.apiarena.authservice.model.dto.TeacherApplicationRejectRequest;
import com.apiarena.authservice.model.entities.TeacherApplicationStatus;
import com.apiarena.authservice.model.services.TeacherApplicationService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Teacher request review queue. Reads are ADMIN-wide; decisions need MODERATION, like the other moderation actions. */
@RestController
@RequestMapping("/api/auth/admin/teacher-applications")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
public class AdminTeacherApplicationController {

    static final String MODERATION = "hasRole('ADMIN') and hasAuthority('CAP_MODERATION')";

    private final TeacherApplicationService teacherApplicationService;

    @GetMapping
    @Operation(summary = "List teacher requests", description = "Optional status filter: PENDING (oldest first), APPROVED, REJECTED")
    public ResponseEntity<Page<TeacherApplicationDTO>> list(
            @RequestParam(required = false) TeacherApplicationStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ResponseEntity.ok(teacherApplicationService.list(status, page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Teacher request detail")
    public ResponseEntity<TeacherApplicationDTO> get(@PathVariable Long id) {
        return ResponseEntity.ok(teacherApplicationService.get(id));
    }

    @PreAuthorize(MODERATION)
    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve", description = "Sets the applicant's role to TEACHER, emails and notifies them")
    public ResponseEntity<TeacherApplicationDTO> approve(@PathVariable Long id, Authentication auth) {
        return ResponseEntity.ok(teacherApplicationService.approve(id, auth.getName()));
    }

    @PreAuthorize(MODERATION)
    @PostMapping("/{id}/reject")
    @Operation(summary = "Reject", description = "Stores the reason, emails and notifies the applicant. They may apply again")
    public ResponseEntity<TeacherApplicationDTO> reject(
            @PathVariable Long id, @Valid @RequestBody TeacherApplicationRejectRequest request, Authentication auth) {
        return ResponseEntity.ok(teacherApplicationService.reject(id, request.reason(), auth.getName()));
    }
}
