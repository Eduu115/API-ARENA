package com.apiarena.authservice.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;

import com.apiarena.authservice.model.entities.TwoFactorMethodKind;
import com.apiarena.authservice.model.entities.UserTwoFactorMethod;

public interface UserTwoFactorMethodRepository extends JpaRepository<UserTwoFactorMethod, Long> {

    List<UserTwoFactorMethod> findByUserId(Long userId);

    Optional<UserTwoFactorMethod> findByUserIdAndMethod(Long userId, TwoFactorMethodKind method);

    boolean existsByUserIdAndEnabledTrue(Long userId);

    /** Account erasure: removes every row of this user. */
    @Modifying
    @Query("DELETE FROM UserTwoFactorMethod m WHERE m.userId = :userId")
    int deleteAllForUser(@Param("userId") Long userId);
}
