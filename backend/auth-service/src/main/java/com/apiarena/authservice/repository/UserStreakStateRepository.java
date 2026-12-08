package com.apiarena.authservice.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;

import com.apiarena.authservice.model.entities.UserStreakState;

public interface UserStreakStateRepository extends JpaRepository<UserStreakState, Long> {
    Optional<UserStreakState> findByUserId(Long userId);

    /** Account erasure: removes every row of this user. */
    @Modifying
    @Query("DELETE FROM UserStreakState s WHERE s.userId = :userId")
    int deleteAllForUser(@Param("userId") Long userId);
}
