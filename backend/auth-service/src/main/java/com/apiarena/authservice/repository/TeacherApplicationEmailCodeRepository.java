package com.apiarena.authservice.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.apiarena.authservice.model.entities.TeacherApplicationEmailCode;

public interface TeacherApplicationEmailCodeRepository extends JpaRepository<TeacherApplicationEmailCode, Long> {

    Optional<TeacherApplicationEmailCode> findFirstByUserIdOrderByCreatedAtDescIdDesc(Long userId);
}
