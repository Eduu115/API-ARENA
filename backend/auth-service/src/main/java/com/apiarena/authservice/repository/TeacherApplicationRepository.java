package com.apiarena.authservice.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.apiarena.authservice.model.entities.TeacherApplication;
import com.apiarena.authservice.model.entities.TeacherApplicationStatus;

public interface TeacherApplicationRepository extends JpaRepository<TeacherApplication, Long> {

    Optional<TeacherApplication> findFirstByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    List<TeacherApplication> findByUserIdOrderByCreatedAtDesc(Long userId);

    boolean existsByUserIdAndStatus(Long userId, TeacherApplicationStatus status);

    Page<TeacherApplication> findByStatus(TeacherApplicationStatus status, Pageable pageable);
}
